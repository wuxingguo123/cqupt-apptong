package cn.cqupt.apptong

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

const val minuteMs=60_000L
const val dayMs=24*60*minuteMs
fun fresh(saved:Long,ttl:Long,now:Long=System.currentTimeMillis())=saved>0&&now-saved in 0 until ttl
fun localKey(vararg parts:String)="cached-"+MessageDigest.getInstance("SHA-256")
    .digest(parts.joinToString("\u0000").toByteArray()).joinToString(""){"%02x".format(it)}

/** Only public map images and whitelisted building/seat layout fields belong here. */
class PlanCache(private val dir:File){
    private fun file(key:String)=File(dir,localKey("plan-v2",key))
    fun read(key:String,ttl:Long):ByteArray?=runCatching{
        val cached=file(key)
        if(fresh(cached.lastModified(),ttl)&&cached.length() in 1..10_485_760L)cached.readBytes() else null
    }.getOrNull()
    @Synchronized fun write(key:String,bytes:ByteArray){
        runCatching{
            if(bytes.isEmpty()||bytes.size>10_485_760)return
            dir.mkdirs()
            val tmp=File.createTempFile("plan",null,dir)
            try{
                tmp.writeBytes(bytes)
                Files.move(tmp.toPath(),file(key).toPath(),StandardCopyOption.REPLACE_EXISTING)
            }finally{tmp.delete()}
            val files=dir.listFiles()?.filter{it.name.startsWith("cached-")}?.sortedByDescending{it.lastModified()}.orEmpty()
            var total=0L
            for(f in files){total+=f.length();if(total>48L*1024*1024)f.delete()}
        }
    }
    fun rows(key:String,ttl:Long)=runCatching{read(key,ttl)?.let{A(String(it,Charsets.UTF_8)).objects()}}.getOrNull()
    fun store(key:String,rows:List<J>){
        write(key,A(rows).toString().toByteArray())
    }
}
fun J.keepFields(vararg fields:String)=J().also{out->
    for(key in fields)if(!isNull(key)&&opt(key) !is J&&opt(key) !is A)out.put(key,get(key))
}
fun seatLayout(seats:List<J>)=seats.map{
    it.keepFields("id","seat_number","position_x","position_y","width","height","rotation","device_type","type")
        .put("cached",true)
}
fun venueLayout(venue:J)=venue.keepFields("id","name","open_time","close_time","opening_hours")
    .put("floor_maps",A(venue.rows("floor_maps").map{it.keepFields("image","floor")}))
fun regionLayout(region:J)=region.keepFields("id","name","floor","background_image","layout_width","layout_height")

// Only display fields go to the encrypted store. No activity URL, session or active check-in.
fun Work.summary()=j("title" to title,"course" to course,"due" to due,"status" to status)
fun J.workSummary(platform:String)=Work(platform,s("title"),s("course"),s("due").toLongOrNull(),status=s("status"))
fun CheckIn.historyRow():J{
    require(!live)
    return j("id" to id,"course" to course,"method" to method,"time" to time,"state" to state,
        "teacher" to teacher,"room" to room,"courseId" to courseId,"endsAt" to endsAt)
}
fun J.historyItem(platform:String)=CheckIn(platform,s("id"),s("course"),s("method"),s("time").toLongOrNull(),
    s("state"),false,endsAt=s("endsAt").toLongOrNull(),teacher=s("teacher"),room=s("room"),courseId=s("courseId"))

// The activity list has no reliable server-side "since" filter. Reuse only a matching
// ended activity. Recheck recent changes and periodically reconcile late corrections.
fun reusableHistory(item:J,prior:CheckIn?,syncedAt:Long,checkedAt:Long,now:Long):Boolean{
    if(prior==null||prior.live||prior.state=="待核对"||prior.id!=item.s("id"))return false
    val start=stamp(item.s("startTime"))?:return false
    val end=stamp(item.s("endTime"))
    return item.s("status")=="2"&&prior.time==start&&prior.endsAt==end&&
        (end?:start)<syncedAt-5*minuteMs&&fresh(checkedAt,dayMs,now)
}

private const val courseCacheKey="school-assignments-v1"
private fun J.assignmentFields()=keepFields("id","course_id","title","submitted","is_locked","end_time","due_at","deadline")

// Todos are a change signal, not a complete list. Reconcile each course periodically
// even when the platform has not announced a new assignment.
internal class CourseIndex(private val owner:String,saved:J){
    private val entries=if(saved.s("owner")==owner)saved.obj("courses") else J()
    private val next=J()
    fun snapshot()=j("owner" to owner,"courses" to next)
    fun read(id:String,todos:List<J>?,force:Boolean,now:Long,fetch:()->List<J>):List<J>{
        val signal=todos?.let{rows->
            localKey(*rows.map{it.assignmentFields().put("type",it.s("type"))
                .put("updated_at",it.s("updated_at")).toString()}.sorted().toTypedArray())
        }
        val old=entries.obj(id)
        if(!force&&signal!=null&&signal==old.s("signal")&&old.optJSONArray("items")!=null&&
            fresh(old.optLong("checked"),15*minuteMs,now)){
            next.put(id,old)
            return old.rows("items")
        }
        val rows=fetch().map{it.assignmentFields()}
        if(signal!=null)next.put(id,j("checked" to now,"signal" to signal,"items" to A(rows)))
        return rows
    }
}

class WorkCache(private val vault:Vault){
    private data class Snapshot(val owner:String,val saved:Long,val items:List<Work>)
    private val memory=java.util.concurrent.ConcurrentHashMap<String,Snapshot>()
    private val locks=listOf(schoolName,rainName,cxName).associateWith{Any()}
    private val revisions=locks.keys.associateWith{java.util.concurrent.atomic.AtomicLong()}
    fun clear(platform:String){
        revisions.getValue(platform).incrementAndGet()
        memory.remove(platform)
        vault.save("work-summary-$platform",null)
        if(platform==schoolName)vault.save(courseCacheKey,null)
    }
    internal fun <T> withCourseIndex(owner:String,fetch:(CourseIndex)->T):T{
        val revision=revisions.getValue(schoolName)
        val rev=revision.get()
        val index=CourseIndex(owner,runCatching{vault.get(courseCacheKey)}.getOrElse{J()})
        val result=fetch(index)
        if(revision.get()==rev)runCatching{
            vault.save(courseCacheKey,index.snapshot())
            if(revision.get()!=rev)vault.save(courseCacheKey,null)
        }
        return result
    }
    fun preview(platform:String,owner:String):List<Work>?{
        val cached=memory[platform]
        if(cached!=null&&cached.owner==owner&&fresh(cached.saved,dayMs)){
            if(fresh(cached.saved,2*minuteMs))return cached.items
            return cached.items.map{it.summary().workSummary(platform)}
        }
        return runCatching{
            val data=vault.get("work-summary-$platform")
            if(data.s("owner")!=owner||!fresh(data.optLong("saved"),dayMs))null
            else data.rows("items").map{it.workSummary(platform)}
        }.getOrNull()
    }
    fun job(platform:String,owner:String,force:Boolean,home:Boolean,
            fetch:((String)->Unit)->List<Work>):((String)->Unit)->List<Work>{
        val revision=revisions.getValue(platform)
        val rev=revision.get()
        return {warn->synchronized(locks.getValue(platform)){
            ensure(rev==revision.get(),"账号状态已变化，请刷新。")
            val key="work-summary-$platform"
            val last=memory[platform]
            if(!force&&last?.owner==owner&&fresh(last.saved,2*minuteMs))return@synchronized last.items
            if(home&&!force){
                val saved=runCatching{vault.get(key)}.getOrNull()
                if(saved!=null&&saved.s("owner")==owner&&fresh(saved.optLong("saved"),2*minuteMs))
                    return@synchronized saved.rows("items").map{it.workSummary(platform)}
            }
            var partial=false
            val result=fetch{partial=true;warn(it)}
            if(!partial&&revision.get()==rev){
                val time=System.currentTimeMillis()
                memory[platform]=Snapshot(owner,time,result)
                runCatching{vault.save(key,j("owner" to owner,"saved" to time,"items" to A(result.map{it.summary()})))}
                if(revision.get()!=rev){memory.remove(platform);vault.save(key,null)}
            }
            result
        }}
    }
}

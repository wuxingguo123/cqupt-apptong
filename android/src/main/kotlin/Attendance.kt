package cn.cqupt.apptong

import android.app.AlertDialog
import android.view.Gravity
import java.util.concurrent.atomic.AtomicBoolean

data class AttendanceFeed(val items:List<CheckIn>,val partial:Boolean=false,val liveIssue:CheckProblem?=null)

fun combinedLessonState(states:List<String>):String{
    val uncertain=setOf("课程未匹配","未发布签到","考勤未同步")
    return states.firstOrNull{it=="待签到"}?:states.firstOrNull{it=="签到进行中"}
        ?:states.firstOrNull{it !in uncertain}
        ?:states.firstOrNull{it=="考勤未同步"}?:states.firstOrNull{it=="未发布签到"}?:"课程未匹配"
}

// A number can identify different activities on different platforms.
fun orderedChecks(items:List<CheckIn>,live:Boolean):List<CheckIn>{
    val unique=items.distinctBy{it.platform to it.id}
    return unique.filter{it.live==live&&(live||it.state=="缺勤")}
        .sortedWith(compareBy<CheckIn>{when(it.state){"待签到"->0;"签到进行中","待核对"->1;else->2}}
            .thenByDescending{it.time}.thenBy{it.course})
}

fun remainingCheckTime(deadline:Long,now:Long):String{
    if(deadline<=now)return "签到已结束"
    val seconds=(deadline-now-1)/1000+1
    return if(seconds>3600)display(deadline)+" 截止"
        else "剩余 ${seconds/60} 分 ${seconds%60} 秒"
}

fun CheckIn.withLesson(events:List<J>):CheckIn{
    if(room.isNotBlank()||time==null)return this
    val title=course.courseName()
    val match=events.filter{it.s("type")!="考试"&&it.s("title").courseName()==title}.filter{
        val start=stamp(it.s("day")+" "+it.s("start"))?:return@filter false
        val end=stamp(it.s("day")+" "+it.s("end"))?:return@filter false
        time in (start-300_000) until end
    }.map{it.s("place")}.distinct().singleOrNull()
    return if(match.isNullOrBlank())this else copy(room="课表 · $match")
}

fun checkHistory(items:List<CheckIn>,platform:String="",course:String="",filter:String="全部"):List<CheckIn>{
    val active=items.filter{it.live}.map{it.platform to it.id}.toSet()
    return items.filter{!it.live&&(it.platform to it.id) !in active&&
        (platform.isBlank()||it.platform==platform)&&(course.isBlank()||it.course==course)&&
        when(filter){
            "全部"->true
            "其他"->it.state !in setOf("缺勤","已签到")
            else->it.state==filter
        }
    }.distinctBy{it.platform to it.id}.sortedByDescending{it.time}
}

private fun methodLabel(value:String):String?=when(value.lowercase()){
    "qr","qr_rollcall","qrcode","qr_code","二维码","二维码签到","扫码签到"->"二维码"
    "number","number_rollcall","signcode","code","数字","数字签到","签到码","签到码签到"->"数字"
    "radar","radar_rollcall","location","gps","雷达","雷达签到","位置签到","定位签到"->"雷达"
    else->null
}

fun schoolMethod(row:J):String{
    val explicit=listOf("type","source","rollcall_type").firstNotNullOfOrNull{methodLabel(row.s(it))}
    return when{
        explicit!=null->explicit
        row.optBoolean("is_number")||row.s("is_number")=="1"->"数字"
        row.optBoolean("is_radar")||row.s("is_radar")=="1"->"雷达"
        else->methodLabel(row.s("title")).orEmpty()
    }
}

fun cxMethod(item:J,detail:J):String{
    for(obj in listOf(detail,item))for(key in listOf("signTypeName","signType","nameTwo","nameOne")){
        methodLabel(obj.s(key))?.let{return it}
    }
    return when(item.s("otherId").ifBlank{detail.s("otherId")}){
        "2"->"二维码"
        "4"->"雷达"
        "5"->"数字"
        else->""
    }
}

fun schoolCheck(row:J,course:String="",live:Boolean=true):CheckIn?{
    val phase=row.s("rollcall_status")
    if(phase=="waiting")return null
    if(live&&(phase=="finished"||row.optBoolean("is_expired")))return null
    if(!live&&(phase=="in_progress"||row.s("status") in setOf("in_progress","waiting")))return null
    val name=course.ifBlank{row.s("course_title","course_name").ifBlank{"课堂签到"}}
    val time=stamp(row.s("rollcall_time","published_at","created_at"))
    val id=row.s("rollcall_id","id","student_rollcall_id").ifBlank{"$name:$time:"+row.s("title")}
    val entry=if(live)attendanceLink(schoolName,id,row) else null
    val state=checkLabel(row,live)
    if(!live&&state in setOf("未发布签到","签到已结束 · 待核对"))return null
    return CheckIn(schoolName,id,name,schoolMethod(row),time,state,live,
        entry,stamp(row.s("end_time")),teacher=row.s("created_by_name","teacher"),room=row.s("classroom"),
        courseId=row.s("course_id").ifBlank{row.obj("course").s("id")})
}

fun cxActivityLive(item:J,term:Term,now:Long):Boolean?{
    if(item.s("activeType") !in listOf("2","54","74"))return null
    val start=stamp(item.s("startTime"))?:return null
    if(!term.contains(start)||start>now)return null
    val end=stamp(item.s("endTime"))
    return when(item.s("status")){
        "1"->if(end==null||end>now)true else null
        "2"->if(end==null||end<=now)false else null
        else->null
    }
}

fun cxCheck(item:J,detail:J,course:String,live:Boolean):CheckIn{
    val state=when(detail.s("status")){
        "0"->if(live)"待签到" else "缺勤"
        "1"->"已签到"
        else->detail.s("statusName","statusText").takeIf{it in setOf("已签到","迟到","早退","已请假")}?:"待核对"
    }
    val entry=if(live)attendanceLink(cxName,item.id(),detail,item) else null
    return CheckIn(cxName,item.id(),course,cxMethod(item,detail),stamp(item.s("startTime")),state,live,
        entry,stamp(item.s("endTime")),teacher=item.s("teacherName"),room=item.s("classroom"))
}

private fun AttendanceSession.attendanceFeed(vault:Vault,force:Boolean,active:()->Boolean,publish:(List<CheckIn>)->Unit):AttendanceFeed{
    val login=login()
    val result=runCatching{live(login)}
    val issue=result.exceptionOrNull()?.checkProblem()
    if(issue==CheckProblem.LOGIN)throw CheckError(issue)
    val live=result.getOrDefault(emptyList())
    var partial=issue!=null
    val key="school-history-v1"
    val owner=localKey(login.uid,vault.get("school").s("account"))
    val saved=runCatching{vault.get(key)}.getOrNull()?.takeIf{it.s("owner")==owner}?:J()
    val cached=saved.rows("items").map{it.historyItem(schoolName)}
    publish(live+cached)
    val latest=live.map{it.id}.sorted().joinToString()
    if(!force&&fresh(saved.optLong("at"),10*minuteMs)&&latest==saved.s("live")){
        return AttendanceFeed(live+cached,issue!=null,issue)
    }
    val rows=live.toMutableList()
    val courses=runCatching{login.school.courses()}.getOrElse{return AttendanceFeed(live+cached,true,issue)}
    for(course in courses){
        if(!active())break
        runCatching{
            val history=login.school.lms("course/${course.id()}/student/${login.uid}/rollcalls").json().getJSONArray("rollcalls").objects()
            rows.addAll(history.mapNotNull{schoolCheck(it,course.s("display_name","name"),false)})
        }.onFailure{
            partial=true
            rows.addAll(cached.filter{it.course==course.s("display_name","name")})
        }
    }
    if(active()&&!partial)runCatching{
        login.school.requireCurrent()
        vault.save(key,j("owner" to owner,"at" to System.currentTimeMillis(),"live" to latest,
            "items" to A(rows.filterNot{it.live}.map{it.historyRow()})))
    }
    return AttendanceFeed(rows,partial,issue)
}

private typealias AttendanceJob = (()->Boolean,(List<CheckIn>)->Unit)->AttendanceFeed

private fun MainActivity.attendanceJobs():Map<String,AttendanceJob>{
    val jobs=linkedMapOf<String,AttendanceJob>()
    val force=manualRefresh
    if(vault.get("school").has("secret"))jobs[schoolName]={active,publish->attendanceSession.attendanceFeed(vault,force,active,publish)}
    if(cxUser().isNotEmpty())jobs[cxName]={active,publish->Chaoxing().attendanceFeed(vault,force,active,publish)}
    return jobs
}

fun MainActivity.attendance(){
    page("课程考勤",true)
    val jobs=attendanceJobs()
    val events=vault.events()
    val running=AtomicBoolean(true)
    dispose={running.set(false);attendanceWatch.onChecks=null}
    val loading=jobs.keys.toMutableSet()
    val feeds=mutableMapOf<String,AttendanceFeed>()
    val errors=mutableMapOf<String,String>()
    var selectedPlatform=""
    var selectedCourse=""
    var filter="缺勤"
    var limit=12
    fun inspect(item:CheckIn){
        val row=item.withLesson(events)
        val lines=listOf(row.platform,row.method,row.state,row.teacher,row.room,
            row.time?.let{"发起  "+display(it)}.orEmpty(),row.endsAt?.let{"截止  "+display(it)}.orEmpty())
        AlertDialog.Builder(this).setTitle(row.course).setMessage(lines.filter{it.isNotBlank()}.joinToString("\n"))
            .setPositiveButton("关闭",null).show()
    }
    fun render(){
        body.removeAllViews()
        val items=feeds.values.flatMap{it.items}
        val live=orderedChecks(items,true)
        body.box(true,6).apply{
            val seconds=attendanceWatch.interval
            label(if(seconds==0)"上课提醒 · 关闭  ›" else "上课提醒 · ${seconds} 秒  ›",14,purple,true,weight=1).apply{
                pad(0,10)
                action{attendanceWatch.settings{render()}}
            }
            label("诊断记录",14,muted,true).apply{pad(0,10);action{showCheckLog()}}
        }
        if(jobs.isNotEmpty()){
            section("当前签到")
            checkRows(live,::inspect){openCheckIn(it.withLesson(events))}
            if(live.isEmpty())note(when{
                loading.isNotEmpty()->"正在查询签到…"
                errors.isNotEmpty()||feeds.values.any{it.partial}->"签到信息未同步完整"
                else->"暂无进行中的签到"
            })
            val history=checkHistory(items,selectedPlatform,selectedCourse)
            val visible=if(filter=="全部")history else checkHistory(items,selectedPlatform,selectedCourse,filter)
            section("本学期考勤")
            val courses=items.filter{!it.live&&(selectedPlatform.isBlank()||it.platform==selectedPlatform)}
                .map{it.course}.distinct().sorted()
            body.box(true,6).apply{
                label(selectedPlatform.ifBlank{"全部平台"}+"  ▾",14,purple,true).apply{
                    pad(0,9)
                    action{
                        val platforms=listOf("")+jobs.keys
                        choose("考勤平台",platforms.map{it.ifBlank{"全部平台"}}){
                            selectedPlatform=platforms[it];selectedCourse="";limit=12;render()
                        }
                    }
                }
                label(selectedCourse.ifBlank{"全部课程"}+"  ▾",14,purple,true,12,1).apply{
                    gravity=Gravity.END;pad(0,9)
                    action{
                        choose("选择课程",listOf("全部课程")+courses){
                            selectedCourse=if(it==0)"" else courses[it-1];limit=12;render()
                        }
                    }
                }
            }
            val missed=history.count{it.state=="缺勤"}
            val signed=history.count{it.state=="已签到"}
            body.box(true,5,fill=white,padding=4,r=14).apply{
                for((name,n) in listOf("缺勤" to missed,"已签到" to signed,
                    "其他" to history.size-missed-signed,"全部" to history.size)){
                    val chosen=filter==name
                    label("$n\n$name",14,if(chosen)white else muted,true,weight=1).apply{
                        gravity=Gravity.CENTER;pad(2,8)
                        if(chosen)background=rect(purple,11)
                        action{filter=name;limit=12;render()}
                    }
                }
            }
            checkRows(visible.take(limit),::inspect,::openCheckIn)
            if(visible.size>limit)body.btn("更多记录（${visible.size-limit}）"){limit+=12;render()}
            if(loading.isNotEmpty())note("正在同步"+loading.joinToString("、")+"…")
            else if(visible.isEmpty()&&errors.isEmpty()&&feeds.values.none{it.partial})
                note(if(filter=="缺勤")"当前范围暂无缺勤" else "当前范围暂无记录")
        }else note("登录后可查看当前签到和本学期缺勤。")
        for(platform in listOf(schoolName,cxName)){
            if(platform !in jobs||platform in errors){
                card(if(platform in errors)platform else "连接$platform",errors[platform].orEmpty(),purple){
                    if(platform==schoolName)go{editAccount("school","重邮统一身份认证")}
                    else go{editAccount("cx",cxName)}
                }
            }else if(feeds[platform]?.partial==true)note("$platform · 部分记录未同步，请刷新",coral)
        }
    }
    attendanceWatch.onChecks={platform,lesson,checks->
        if(running.get()&&platform !in loading&&platform in jobs){
            val old=feeds[platform]
            val retained=old?.items.orEmpty().filterNot{it.live&&
                (platform==schoolName||it.course.courseName()==lesson.courseName()||checks.any{new->new.id==it.id})}
            errors.remove(platform)
            feeds[platform]=AttendanceFeed(checks+retained,old?.partial?:true)
            if(attendanceDialog==null)render()
        }
    }
    render()
    for((name,job) in jobs)io.execute{
        val result=runCatching{
            job(running::get){live->runOnUiThread{
                if(running.get()){feeds[name]=AttendanceFeed(live);render()}
            }}
        }
        runOnUiThread{
            if(!running.get())return@runOnUiThread
            loading.remove(name)
            val step=if(name==schoolName)CheckStep.SCHOOL else CheckStep.CX
            result.onSuccess{
                feeds[name]=it
                attendanceWatch.synced(name)
                if(it.partial)recordCheckProblem(step,it.liveIssue?:CheckProblem.PARTIAL)
            }.onFailure{
                val issue=it.checkProblem()
                errors[name]=if(it is Notice)it.hint() else issue.hint
                recordCheckProblem(step,issue)
            }
            render()
        }
    }
}

package cn.cqupt.apptong

import android.webkit.CookieManager
import okhttp3.HttpUrl
import org.jsoup.Jsoup

const val CX_LOGIN="https://passport2.chaoxing.com/login?newversion=true&fid=0&refer=https%3A%2F%2Fi.chaoxing.com%2Fbase"
private const val api="https://mooc1-api.chaoxing.com"
private const val mobile="https://mobilelearn.chaoxing.com/v2/apis"
fun cxUser()=Regex("""(?:^|;\s*)_uid=([1-9]\d*)""").find(CookieManager.getInstance().getCookie("$api/mycourse/backclazzdata").orEmpty())?.groupValues?.get(1).orEmpty()
fun pending(input:String)=Regex("""(?:已?(?:逾期|过期)[，,:：]?)?(?:[未待](?:提交|上交|交|完成|作答|答题|开始)|待(?:补交|重交|重做|重新提交)|补交|重做|已退回|退回重做)""").matches(input.replace(Regex("\\s"),""))
private fun valid(url:HttpUrl)=url.isHttps()&&url.port()==443&&url.host().substringBefore('.') in listOf("mooc1-api","mooc1","mooc1-2","mooc2-ans","mobilelearn")&&url.host().substringAfter('.')=="chaoxing.com"
class Chaoxing{
    private val user=cxUser()
    private val term=calendar()
    private val error="请在个人页重新登录学习通"
    private val courses=mutableMapOf<String,J>()
    private val activity=mutableMapOf<String,List<J>>()
    private fun read(raw:String,ref:String=""):String{
        var url=HttpUrl.get(raw)
        var refer=ref
        repeat(6){
            ensure(valid(url)&&user.isNotBlank()&&cxUser()==user,error)
            val headers=mutableMapOf("Cookie" to CookieManager.getInstance().getCookie(url.toString()).orEmpty())
            if(refer.isNotBlank())headers["Referer"]=refer
            val r=http(url.toString(),headers=headers)
            ensure(cxUser()==user&&r.code!=401&&!Regex("<title[^>]*>\\s*(用户登录|超星登录|登录)").containsMatchIn(r.text),error)
            if(r.code==200)return r.text
            ensure(r.location.isNotEmpty(),error)
            refer=url.toString();url=url.resolve(r.location)!!
        }
        throw Notice(error)
    }
    init{
        val catalog=J(read("$api/mycourse/backclazzdata?view=json"))
        for(ch in catalog.getJSONArray("channelList").objects()){
            if(ch.s("cataid") !in listOf("","100000002"))continue
            val c=ch.obj("content")
            val cid=c.s("id").ifBlank{ch.s("key")}
            for(course in c.obj("course").rows("data")){
                if(!cid.matches(Regex("\\d+"))||!course.s("id").matches(Regex("\\d+")))continue
                courses[course.id()+":"+cid]=j("name" to course.s("name").ifBlank{c.s("name")},"begin" to c.s("beginDate","begindate"),"end" to c.s("endDate","enddate"))
            }
        }
    }
    private fun overlaps(c:J)= (stamp(c.s("begin"))?:0)<term.last.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()&&
        (stamp(c.s("end"))?:Long.MAX_VALUE)>=term.first.atStartOfDay(zone).toInstant().toEpochMilli()
    private fun activities(key:String)=activity.getOrPut(key){
        val(id,cid)=key.split(':')
        val result=J(read("$mobile/active/student/activelist?courseId=$id&classId=$cid&fid=0&showNotStartedActive=0"))
        ensure(result.s("result")=="1","学习通未返回课程活动")
        result.getJSONObject("data").getJSONArray("activeList").objects()
    }
    private fun checkDetail(item:J):J{
        val id=item.id()
        return J(read("$mobile/sign/getAttendInfo?activeId=$id&moreClassAttendEnc=")).getJSONObject("data")
    }
    fun lessonChecks(lesson:J,liveOnly:Boolean=false):List<CheckIn>?{
        val matches=courses.filterValues{overlaps(it)&&it.s("name").courseName()==lesson.s("title").courseName()}
        val key=matches.keys.singleOrNull()?:return null
        val start=stamp(lesson.s("day")+" "+lesson.s("start"))!!-if(liveOnly)300_000 else 0
        val end=stamp(lesson.s("day")+" "+lesson.s("end"))!!
        val now=System.currentTimeMillis()
        return activities(key).mapNotNull{item->
            val live=cxActivityLive(item,term,now)?:return@mapNotNull null
            if(liveOnly&&!live)return@mapNotNull null
            val time=stamp(item.s("startTime"))?:return@mapNotNull null
            if(time !in start until end)return@mapNotNull null
            cxCheck(item,checkDetail(item),lesson.s("title"),live)
        }
    }
    fun lessonState(lesson:J):String{
        val checks=lessonChecks(lesson)?:return "课程未匹配"
        return orderedChecks(checks,true).firstOrNull()?.state
            ?:checks.maxByOrNull{it.time?:0L}?.state?:"未发布签到"
    }
    fun attendanceFeed(vault:Vault,force:Boolean,active:()->Boolean,publish:(List<CheckIn>)->Unit):AttendanceFeed{
        val results=mutableListOf<CheckIn>()
        val history=linkedMapOf<String,Pair<J,String>>()
        val seen=mutableSetOf<String>()
        var partial=false
        val now=System.currentTimeMillis()
        val key="cx-ended-checks-v1"
        val owner=localKey(user,term.code)
        val saved=runCatching{vault.get(key)}.getOrNull()?.takeIf{it.s("owner")==owner}?:J()
        val synced=saved.optLong("synced")
        val prior=saved.rows("items").associateBy{it.s("id")}
        val previous=prior.values.map{it.historyItem(cxName)}
        if(previous.isNotEmpty())publish(previous)
        for((key,c) in courses){
            if(!active())break
            if(!overlaps(c))continue
            val items=runCatching{activities(key)}.getOrElse{partial=true;emptyList()}
            for(item in items){
                val live=cxActivityLive(item,term,now)?:continue
                val id=runCatching{item.id()}.getOrNull()
                if(id==null){partial=true;continue}
                if(!seen.add(id))continue
                val name=c.s("name").ifBlank{"课堂签到"}
                if(!live){history[id]=item to name;continue}
                val detail=runCatching{checkDetail(item)}.getOrElse{partial=true;J()}
                results.add(cxCheck(item,detail,name,true))
                publish(results+previous)
            }
        }
        // Live cards are available while the slower semester history is loading.
        publish(results+previous)
        val updates=mutableListOf<J>()
        fun checkpoint(complete:Boolean){
            if(user!=cxUser())return
            val entries=if(complete)updates else (updates+prior.values).distinctBy{it.s("id")}
            runCatching{vault.save(key,j("owner" to owner,"synced" to now,"items" to A(entries)))}
        }
        var queried=0
        for((item,name) in history.values.sortedByDescending{stamp(it.first.s("startTime"))}){
            if(!active())break
            val old=prior[item.id()]
            if(!force&&old!=null&&reusableHistory(item,old.historyItem(cxName),synced,old.optLong("checked"),now)){
                results.add(old.historyItem(cxName))
                updates.add(old)
                continue
            }
            runCatching{
                val detail=checkDetail(item)
                ensure((detail.s("status").toIntOrNull()?:-1)>=0)
                val check=cxCheck(item,detail,name,false)
                results.add(check)
                updates.add(check.historyRow().put("checked",now))
                queried++
                if(queried%20==0){
                    checkpoint(false)
                    publish(results+previous)
                }
            }.onFailure{
                partial=true
                if(it is Notice&&it.message==error)throw it
                if(old!=null)results.add(old.historyItem(cxName))
            }
        }
        ensure(cxUser()==user,error)
        if(active())checkpoint(!partial)
        return AttendanceFeed(results,partial)
    }
    fun homework():List<Work>{
        val source="$api/work/stu-work"
        val page=Jsoup.parse(read(source))
        ensure(page.select("ul.nav").isNotEmpty()||Regex("暂无|没有").containsMatchIn(page.text()),error)
        val result=linkedMapOf<String,Work>()
        for(li in page.select("ul.nav > li[data]")){
            val op=li.selectFirst("[role=option]")?:continue
            val state=op.selectFirst("span")?.text().orEmpty()
            if(!pending(state))continue
            val url=HttpUrl.get("$api/").resolve(li.attr("data").replaceFirst("http:","https:"))?:continue
            if(!valid(url))continue
            fun q(k:String)=url.queryParameter(k)
            val work=q("taskrefId")?:q("workId")?:continue
            val key=q("courseId")+":"+(q("clazzId")?:q("classId"))
            val c=courses[key]?:J()
            if(!overlaps(c))continue
            var start=stamp(li.attr("data-publishtime").ifBlank{li.attr("data-starttime")})
            var due=stamp(li.attr("data-endtime"))
            val begin=stamp(c.s("begin"))
            val current=begin!=null&&term.contains(begin)&&begin<=System.currentTimeMillis()
            if(start==null&&!current&&key in courses){
                val event=runCatching{activities(key).find{it.s("activeType")=="47"&&it.s("workId","otherId")==work}}.getOrNull()
                start=stamp(event?.s("startTime").orEmpty())
                due=due?:stamp(event?.s("endTime").orEmpty())
            }
            if(start!=null&&!term.contains(start))continue
            if(start==null||due==null){
                val details=runCatching{Jsoup.parse(read(url.toString(),source)).text()}.getOrDefault("")
                val date="""((?:\d{4}[-/年])?\d{1,2}[-/月]\d{1,2}日?(?:\s+\d{1,2}:\d\d(?::\d\d)?)?)"""
                fun find(tag:String)=Regex("(?:$tag)\\s*[:：]?\\s*$date").find(details)?.groupValues?.get(1).orEmpty()
                fun parse(raw:String):Long?{
                    val value=raw.replace(Regex("[年月/]"),"-").replace("日","")
                    return stamp(value)?: (term.first.year..term.last.year).mapNotNull{stamp("$it-$value")}.filter{term.contains(it)}.singleOrNull()
                }
                val release=find("发布时间|开始时间|开放时间|作答时间")
                start=start?:parse(release)
                if(start==null&&release.isNotEmpty())continue
                due=due?:parse(find("截止时间|结束时间|至|到|~|～|—"))
            }
            if(start?.let{!term.contains(it)}?:!current)continue
            var status=state
            if(due==null){
                val time=op.selectFirst(".fr")?.text().orEmpty()
                fun n(unit:String)=Regex("(\\d+)\\s*$unit").find(time)?.groupValues?.get(1)?.toLong()?:0L
                val mins=n("天")*1440+n("(?:小?时|小?時)")*60+n("分")
                if(time.startsWith("剩")&&mins in 1..527040){due=System.currentTimeMillis()+mins*60000;status+=" · 预计"}
            }
            result["$key:$work"]=Work(cxName,op.selectFirst("p")?.text()?:"作业",c.s("name").ifBlank{op.select("span").getOrNull(1)?.text().orEmpty()},due,url.toString(),status=status)
        }
        return result.values.toList()
    }
}

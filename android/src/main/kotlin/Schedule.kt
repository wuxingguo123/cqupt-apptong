package cn.cqupt.apptong

import android.widget.LinearLayout
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import java.security.MessageDigest
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import java.time.*
import java.util.UUID

val periods="08:00 08:55 10:15 11:10 14:00 14:55 16:15 17:10 19:00 19:55 20:50 21:45".split(" ")
fun Element.cells()=children().filter{it.tagName()=="td"||it.tagName()=="th"}.map{it.text().trim()}
fun lesson(day:LocalDate,start:String,end:String,title:String,place:String,type:String="课程")=
    j("day" to day.toString(),"start" to start,"end" to end,"title" to title,"place" to place,"type" to type)
fun parseCourses(html:String,monday:LocalDate):List<J>{
    val doc=Jsoup.parse(html)
    val area=doc.selectFirst("#kbStuTabs-table")
    if(area==null&&Regex("暂无课程|暂无课表|没有查到选课记录").containsMatchIn(doc.text()))return emptyList()
    val table=area?.selectFirst(".printTable table,table.printTable")?:area?.selectFirst("table")?:throw Notice("未识别到教务课表")
    val items=mutableListOf<J>()
    var row=0
    var recognized=false
    for(tr in table.select("tr")){
        val cells=tr.children()
        if(cells.size!=8||Regex("间歇|课间|午休").containsMatchIn(cells[0].text()))continue
        if(Regex("^(星期|周)[一二三四五六日天]").containsMatchIn(cells[1].text())){recognized=true;continue}
        val slot=Regex("""(\d{1,2})\s*(?:[-－—~～至、,，]\s*(\d{1,2}))?\s*节""").find(cells[0].text())?.groupValues
        val first=slot?.get(1)?.toInt()?:row*2+1
        row++
        for(i in 1..7)for(node in cells[i].select(".kbTd")){
            recognized=true
            val parts=node.getAllElements().flatMap{it.textNodes()}.map{it.text().trim()}.filter{it.isNotEmpty()}
            val raw=node.text()
            fun field(pattern:Regex)=(parts+raw).firstNotNullOfOrNull{pattern.find(it)?.groupValues?.get(1)?.trim()}
            val title=field(Regex("""[a-zA-Z0-9_.]{5,}\s*[-－]\s*(.+?)(?=\s*(?:(?:地点|教室)\s*[:：]|第?\d[\d\s,，\-－—~～至]*周)|$)"""))?:throw Notice("未识别课程名称")
            val place=field(Regex("""(?:地点|教室)\s*[:：]\s*(.+?)(?=\s*(?:第?\d[\d\s,，\-－—~～至]*周)|$)""")).orEmpty()
            val count=Regex("""连续\s*(\d+)\s*节|(\d+)\s*节\s*连上""").find(raw)?.groupValues?.drop(1)?.joinToString("")?.toInt()
            val last=if(count!=null)first+count-1 else if(slot==null)first+1 else slot[2].toIntOrNull()?:first
            val mask=node.attr("zc").trim()
            val weeks=mutableSetOf<Int>()
            if(mask.matches(Regex("[01]{4,40}")))mask.forEachIndexed{k,c->if(c=='1')weeks.add(k+1)}
            else for(m in Regex("""(\d{1,2})\s*(?:[-－—~～至]\s*(\d{1,2}))?\s*周\s*(?:[（(]?\s*([单双])\s*周)?""").findAll(raw)){
                val(a,b,p)=m.destructured
                for(w in a.toInt()..(b.toIntOrNull()?:a.toInt()))if(w in 1..40&&(p.isEmpty()||w%2==if(p=="单")1 else 0))weeks.add(w)
            }
            ensure(weeks.isNotEmpty()&&first in 1..12&&last in first..12,"课程周次或时间异常")
            weeks.forEach{w->items.add(lesson(monday.plusDays((w-1)*7L+i-1),periods[first-1],LocalTime.parse(periods[last-1]).plusMinutes(45).toString(),title,place))}
        }
    }
    ensure(recognized,"未识别到上课节次")
    return items.distinctBy{it.toString()}
}
fun parseExams(html:String,monday:LocalDate):List<J>{
    val doc=Jsoup.parse(html)
    for(table in doc.select("table")){
        val rows=table.select("tr").map{it.cells()}
        val index=rows.indexOfFirst{r->r.any{Regex("课程名|科目").containsMatchIn(it)}&&r.any{Regex("时间|日期|周次").containsMatchIn(it)}}
        if(index<0)continue
        return rows.drop(index+1).mapNotNull{r->
            fun cell(pattern:String)=r.getOrNull(rows[index].indexOfFirst{Regex(pattern).containsMatchIn(it)}).orEmpty()
            val text=cell("考试时间|^时间$").ifBlank{listOf(cell("开始时间"),cell("结束时间")).filter{it.isNotBlank()}.joinToString("-")}
            val title=cell("课程名|科目").replace(Regex("""^[A-Za-z0-9_.]{5,}\s*[-－]\s*"""),"")
            val fields=listOf(text,cell("考试日期|^日期$"),cell("周次|考试周|^周$"))
            if(r.all{it.isBlank()}||r.size==1&&Regex("暂无.*(数据|记录|考试)").containsMatchIn(r.first()))return@mapNotNull null
            if(fields.any{it.matches(Regex("[-—]+|暂无|待定|未安排|取消|待安排|未发布|不安排"))})return@mapNotNull null
            ensure(title.isNotBlank(),"考试科目缺失")
            if(fields.all{it.isBlank()})return@mapNotNull null
            val times=Regex("""\d{1,2}:\d\d""").findAll(text).map{it.value.padStart(5,'0')}.toList()
            ensure(times.size==2&&times.all{runCatching{LocalTime.parse(it)}.isSuccess}&&times.first()<times.last(),"考试时间格式异常")
            val date=Regex("""(\d{4})[-/.年](\d{1,2})[-/.月](\d{1,2})""").find(fields.joinToString())?.let{
                val(y,m,d)=it.destructured;LocalDate.of(y.toInt(),m.toInt(),d.toInt())
            }?:run{
                val week=Regex("\\d+").find(cell("周次|考试周|^周$"))!!.value.toLong()
                val day=cell("星期|周几").last()
                val weekday=day.digitToIntOrNull()?:("一二三四五六日".indexOf(if(day=='天')'日' else day)+1)
                ensure(week in 1..40&&weekday in 1..7)
                monday.plusDays((week-1)*7+weekday-1)
            }
            lesson(date,times[0],times[1],title,(cell("考场|教室|地点")+"  "+cell("座位|座号")).trim(),"考试")
        }.distinctBy{it.toString()}
    }
    ensure(Regex("(?:暂无|未发布|没有|未查询到|未查到|无)(?:任何|相关|个人|本学期|学生|您的?)?考试(?:安排|信息|记录|数据)").containsMatchIn(doc.text()),"考试安排格式异常")
    return emptyList()
}
fun academicKey(account:String):String{
    val hash=MessageDigest.getInstance("SHA-256").digest(account.trim().toByteArray())
    return "schedule-"+hash.joinToString(""){"%02x".format(it)}
}
private fun Vault.academic():String=academicKey(get("school").s("account"))
fun Vault.migrateSchedule(){
    val old=get("schedule")
    if(old.length()==0)return
    if(old.has("自定义"))save("manual",j("自定义" to old.remove("自定义")))
    if(old.length()>0&&get("school").s("account").isNotBlank())save(academic(),old)
    save("schedule",null)
}
fun Vault.events():List<J>{
    val cache=get(academic())
    val now=System.currentTimeMillis()
    return (cache.rows("课程")+cache.rows("考试")+get("manual").rows("自定义"))
        .filter{it.s("type")!="考试"||(stamp(it.s("day")+" "+it.s("end"))?:0)>now}
        .sortedBy{it.s("day")+it.s("start")}
}
fun MainActivity.showToday(hero:LinearLayout,today:LocalDate){
    val data=vault.events()
    val next=data.firstOrNull{it.s("day")==today.toString()&&it.s("end")>LocalTime.now(zone).toString()}
    hero.label(next?.s("title")?:if(data.isEmpty())"导入我的课表" else "今天没有更多安排",23,white,true,20)
    hero.label(if(next!=null)"${next.s("start")} – ${next.s("end")}    ${next.s("place")}" else if(data.isEmpty())"同步课程与考试，或手动添加" else "轻点查看本周课程与考试",14,white,gap=7)
}
fun MainActivity.schedule(week:LocalDate=LocalDate.now(zone).with(DayOfWeek.MONDAY),auto:Boolean=true){
    page("我的课表")
    fun move(day:LocalDate)=reload{schedule(day,false)}
    buttons("上一周" to {move(week.minusWeeks(1))},"本周" to {move(LocalDate.now(zone).with(DayOfWeek.MONDAY))},"下一周" to {move(week.plusWeeks(1))})
    val entries=vault.events()
    section("${week.toString().drop(5)}  —  ${week.plusDays(6).toString().drop(5)}")
    val current=entries.filter{it.s("day") in week.toString()..week.plusDays(6).toString()}
    if(current.isEmpty())note("本周暂无安排")
    for((day,list) in current.groupBy{it.s("day")}){
        val d=LocalDate.parse(day)
        note("周${"一二三四五六日"[d.dayOfWeek.value-1]}   ${day.drop(5)}",purple)
        for(event in list){
            val edit:(()->Unit)?=if(event.has("uid"))({go{editLesson(d,event)}})else null
            card(event.s("title"),"${event.s("start")} – ${event.s("end")}    ${event.s("place")}",if(event.s("type")=="考试")coral else ink,edit)
        }
    }
    section("课表管理")
    body.btn("添加单节课",true){go{editLesson(if(LocalDate.now(zone) in week..week.plusDays(6))LocalDate.now(zone) else week)}}
    val key=vault.academic()
    val signedIn=vault.get("school").has("secret")
    var syncing=false
    fun sync(kinds:List<String>,initial:Boolean=false){
        if(syncing)return toast("正在同步课表，请稍候")
        syncing=true
        load("正在从教务在线导入…",task={runCatching{
            val school=attendanceSession.school()
            val term=calendar()
            kinds.associateWith{kind->runCatching{
                val exams=kind=="考试"
                val html=school.read("$JW/tysfrz/navication.php?id="+if(exams)"stuKsap" else "stuKb")
                if(exams)parseExams(html,term.monday)else parseCourses(html,term.monday)
            }}
        }}){response->
            syncing=false
            val results=response.getOrThrow()
            ensure(key==vault.academic(),"校园账号已更改，请重新同步。")
            val cache=vault.get(key)
            val messages=mutableListOf<String>()
            var needsConfirmation=false
            for((kind,result) in results){
                result.onSuccess{items->
                    if(items.isEmpty()&&cache.rows(kind).isNotEmpty())needsConfirmation=true
                    cache.put(kind,A(items))
                    messages.add("$kind ${items.size} 条")
                }.onFailure{messages.add("$kind · ${it.hint()}")}
            }
            fun replace(){
                if(vault.academic()!=key)return
                vault.save(key,cache)
                if(!initial||results.values.any{it.isFailure})toast(messages.joinToString("\n"))
                move(week)
            }
            if(needsConfirmation)
                confirm("教务返回空列表，清除之前导入的${kinds.single()}？手动添加的课程会保留。","清除"){replace()}
            else replace()
        }
    }
    if(signedIn){
        buttons("同步课程" to {sync(listOf("课程"))},"导入考试" to {sync(listOf("考试"))})
        val saved=vault.get(key)
        val missing=listOf("课程","考试").filterNot{saved.has(it)}
        if(auto&&missing.isNotEmpty())sync(missing,true)
    }else card("连接教务在线","设置校园账号后，自动导入课程和考试",purple){go{editAccount("school","重邮统一身份认证")}}
    val exams=entries.filter{it.s("type")=="考试"&&it !in current}
    if(exams.isNotEmpty())section("其他待考科目")
    exams.forEach{card(it.s("title"),it.s("day")+"  "+it.s("start")+"  "+it.s("place"),coral)}
}
private fun MainActivity.pickerRow(hint:String,value:String,show:(android.widget.TextView)->Unit):android.widget.TextView{
    val row=body.box(true,10,fill=white,padding=14,r=14)
    row.label(hint,15,ink,weight=1)
    val result=row.label(value,16,purple,true)
    row.label("›",19,muted,gap=10)
    row.action{show(result)}
    return result
}
fun MainActivity.dateField(hint:String,day:LocalDate)=pickerRow(hint,day.toString()){result->
        val d=LocalDate.parse(result.text)
        DatePickerDialog(this,{_,y,m,n->result.text=LocalDate.of(y,m+1,n).toString()},
            d.year,d.monthValue-1,d.dayOfMonth).show()
}
fun MainActivity.timeField(hint:String,time:String)=pickerRow(hint,LocalTime.parse(time).toString()){result->
    val t=LocalTime.parse(result.text)
    TimePickerDialog(this,{_,h,m->result.text=LocalTime.of(h,m).toString()},t.hour,t.minute,true).show()
}
fun MainActivity.editLesson(day:LocalDate,event:J=J()){
    page("单节课")
    val name=field("课程名称",event.s("title"))
    val room=field("地点",event.s("place"))
    val date=dateField("上课日期",day)
    val start=timeField("开始时间",event.s("start").ifBlank{"08:00"})
    val end=timeField("结束时间",event.s("end").ifBlank{"09:40"})
    fun update(item:J?){
        val cache=vault.get("manual")
        val entries=cache.rows("自定义").filter{it.s("uid")!=event.s("uid")}+listOfNotNull(item)
        vault.save("manual",cache.put("自定义",A(entries)));onBackPressed()
    }
    body.btn("保存",true){
        runCatching{
            val d=LocalDate.parse(date.text)
            val a=LocalTime.parse(start.text);val b=LocalTime.parse(end.text)
            require(name.text.isNotBlank()&&a<b)
            update(lesson(d,a.toString(),b.toString(),name.text.toString(),room.text.toString(),"自定义").put("uid",UUID.randomUUID().toString()))
        }.onFailure{toast("请核对课程名称、日期和起止时间")}
    }
    if(event.has("uid"))body.btn("删除"){confirm("删除这节课？"){update(null)}}
}

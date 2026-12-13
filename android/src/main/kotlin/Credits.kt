package cn.cqupt.apptong

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode
import java.security.MessageDigest

data class Course(val code:String,val name:String,val points:Double,var earned:Double,var term:String,
    val elective:Boolean=false,val source:String="方案",val offered:String="",val cross:Boolean=false,var projected:Boolean=false,var applied:Double=0.0,
    val requiredByPlan:Boolean=!elective)
data class Module(val name:String,val section:String,val note:String,val required:Double,val optional:Double,val courses:MutableList<Course>){
    val total get()=required+optional
    val earned get()=courses.sumOf{it.applied}
    val complete get()=gap(false)<0.000001&&gap(true)<0.000001
    fun gap(elective:Boolean)=(if(elective)optional else required)-courses.filter{it.elective==elective}.sumOf{it.applied}
}
fun List<Module>.unfinishedFirst()=sortedBy{it.complete}
private fun String.clean()=replace(Regex("\\s+"),"").replace('（','(').replace('）',')')
private fun String.credit()=toDouble().also{ensure(it.isFinite()&&it>=0,"学分格式异常")}
private fun String.failed()=Regex("不及格|未通过|不合格|缺考|旷考|作弊|取消资格|^F$",RegexOption.IGNORE_CASE).containsMatchIn(this)||(toDoubleOrNull()?:60.0)<60
private fun String.term()=Regex("""(20\d\d)\s*[-—]\s*20\d\d\s*学年\s*第?\s*([123])\s*学期""").find(this)?.groupValues?.drop(1)?.joinToString("").orEmpty()
private val codePattern=Regex("[A-Za-z]\\w{5,}")
private fun Element.rows()=select("tr").map{it.cells()}
private fun List<String>.cell(h:List<String>,key:String)=getOrNull(h.indexOf(key)).orEmpty()
fun grades(html:String,failed:MutableSet<String>):MutableMap<String,Course>{
    val doc=Jsoup.parse(html)
    ensure(doc.select("#bzyTable").text().contains("课程编号"),"未识别主修成绩总表")
    val passed=linkedMapOf<String,Course>()
    for(table in doc.select("#bzyTable,#mxTable")){
        val h=table.selectFirst("tr")!!.cells()
        for(row in table.select("tr")){
            val cells=row.cells()
            val term=cells.find{it.matches(Regex("20\\d{3}"))}.orEmpty()
            val pick=row.selectFirst(".choose")
            if(pick==null){ensure(term.isEmpty(),"成绩统计标记缺失");continue}
            val index=cells.indexOfFirst{codePattern.matches(it)}
            ensure(index>=0)
            val code=cells[index]
            if(table.id()=="bzyTable"){
                val gpa=row.selectFirst(".tj-cjjd")?.text()?:throw Notice("缺少绩点列")
                val score=cells.cell(h,"成绩")
                if((gpa.toDoubleOrNull()?:0.0)<=0){
                    if(score.failed()||gpa.toDoubleOrNull()==0.0&&"成绩" !in h)failed.add("$term:$code")
                    continue
                }
            }
            if(!pick.hasAttr("checked"))continue
            val points=row.selectFirst(".tj-xf")!!.text().credit()
            if(points>0&&term<(passed[code]?.term?:"z"))passed[code]=Course(code,cells[index+1],points,points,term,true,"估算",cross=row.selectFirst(".tj-kzy")?.attr("data")=="1")
        }
    }
    return passed
}
fun comparison(html:String,major:String):List<Module>{
    val nodes=Jsoup.parse(html).body().childNodes()
    val indices=nodes.indices.filter{nodes[it].nodeName()=="h3"}
    fun title(i:Int)=(nodes[indices[i]] as Element).text()
    ensure(indices.isNotEmpty()&&title(0).clean()==major.clean()+"专业培养方案对照","专业与个人培养方案不一致")
    val output=mutableListOf<Module>()
    var section="";var parent="";var ended=false
    for(i in 1 until indices.size){
        val label=title(i)
        if(label.contains("未在培养方案")){ended=true;break}
        if(Regex("^\\d+[.、]").containsMatchIn(label)){section=label;continue}
        val parts=nodes.subList(indices[i]+1,indices.getOrNull(i+1)?:nodes.size)
        val table=parts.filterIsInstance<Element>().find{it.tagName()=="table"}
        val text=parts.filter{it!==table}.joinToString(""){when(it){is TextNode->it.text();is Element->it.text();else->""}}.trim()
        var name=label.replace(Regex("^[（(][^）)]+[）)]\\s*"),"")
        val nested=Regex("^[（(]\\d+\\.")
        if(!nested.containsMatchIn(label))parent=name
        if(table==null&&text.isBlank()&&i+1<indices.size&&nested.containsMatchIn(title(i+1)))continue
        val rows=table?.rows().orEmpty()
        val header=rows.firstOrNull().orEmpty()
        val quota=rows.find{it.firstOrNull()=="学分要求"}?.getOrNull(1)?:text
        val note=rows.find{it.firstOrNull()=="备注"}?.getOrNull(1)?:text.split(Regex("备注\\s*[：:]")).getOrNull(1).orEmpty()
        val match=Regex("""必修[：:]([\d.]+)学分[，,]选修[：:]([\d.]+)学分""").find(quota.clean())
        ensure(match!=null||table==null&&!text.contains("学分要求"),"$name 学分要求无法识别")
        val req=match?.groupValues?.get(1)?.credit()?:0.0
        val opt=match?.groupValues?.get(2)?.credit()?:0.0
        val courses=mutableListOf<Course>()
        if("认定学分" in header){
            for(row in rows.drop(1))if(row.firstOrNull()?.toIntOrNull()!=null){
                val n=row.cell(header,"认定学分").credit()
                courses.add(Course("innovation-"+row.first(),row.cell(header,"名称"),n,n,row.cell(header,"认定学期"),true,"认定"))
            }
            rows.find{it.firstOrNull()=="合计"}?.let{ensure(kotlin.math.abs(it[1].credit()-courses.sumOf{c->c.earned})<0.001,"创新项目明细与合计不一致")}
        }else if(table!=null){
            ensure("获得学分" in header&&"课程号" in header)
            for(r in rows.drop(1)){
                if(r.firstOrNull().orEmpty() in listOf("","学分要求","备注"))continue
                ensure(r.size==header.size)
                fun get(k:String)=r.cell(header,k)
                val term=Regex("""20\d{3}(?=\s*[：:])""").findAll(get("学期：成绩")).lastOrNull()?.value.orEmpty()
                courses.add(Course(get("课程号"),get("课程名称"),get("学分").ifEmpty{"0"}.credit(),get("获得学分").ifEmpty{"0"}.credit(),term,
                    Regex("选修|限选|任选").containsMatchIn(get("修读要求")),offered=get("开课学期"),
                    requiredByPlan="必修" in get("修读要求")))
            }
        }
        if(nested.containsMatchIn(label)&&parent.isNotBlank()&&Regex("总和|合计|不限于本模块").containsMatchIn(note)){
            name=parent
            val existing=output.find{it.name==name&&it.section==section}
            if(existing!=null){
                ensure(existing.required==req&&existing.optional==opt,"方向课额度不一致");existing.courses.addAll(courses);continue
            }
        }
        output.add(Module(name,section,note,req,opt,courses))
    }
    ensure(output.any{it.total>0}&&(ended||html.trim().endsWith("</table>")),"未获得完整培养方案")
    return output
}
fun applyCredits(modules:List<Module>,passed:Map<String,Course>,pools:Map<String,Set<String>>,term:String):List<Course>{
    val used=mutableSetOf<String>()
    val planned=modules.flatMap{it.courses}
    val pending=mutableListOf<Course>()
    for(c in planned)if(c.earned>0){
        if(!used.add(c.code))c.earned=0.0
        else c.term=passed[c.code]?.term?.ifBlank{c.term}?:c.term
    }
    for((code,c) in passed)if(code !in used){
        val match=planned.find{it.code==code}
        val target=modules.singleOrNull{code in pools[it.name].orEmpty()||it.name=="跨专业类选修课"&&c.cross}
        when{
            match!=null&&term.isNotBlank()&&c.term==term->{match.earned=c.points;match.term=term;match.projected=c.projected}
            match==null&&target!=null->target.courses.add(c)
            else->pending.add(c)
        }
    }
    for(m in modules){
        val remaining=mutableMapOf(false to m.required,true to m.optional)
        for(c in m.courses.sortedWith(compareBy<Course>{it.projected}.thenBy{it.source=="估算"}.thenBy{it.term})){
            val left=remaining.getValue(c.elective)
            c.applied=minOf(c.earned,left)
            remaining[c.elective]=left-c.applied
        }
    }
    return pending
}
fun finalFailures(html:String,term:String):Set<String>{
    val failed=mutableSetOf<String>()
    for(table in Jsoup.parse(html).select("table")){
        val rows=table.rows();val h=rows.firstOrNull()?:continue
        for(r in rows.drop(1))if(r.cell(h,"学年学期")==term){
            val mark=r.cell(h,"带随课实验合并成绩").takeUnless{it.isBlank()||it.matches(Regex("[-—]+"))}?:r.cell(h,"总成绩")
            if(mark.failed())failed.add(r.cell(h,"课程编号"))
        }
    }
    return failed
}
fun enrollment(html:String,expected:String):Pair<String,List<Triple<String,String,Double?>>>{
    val doc=Jsoup.parse(html)
    val term=doc.text().term()
    ensure(term.isNotEmpty()&&(expected.isBlank()||term==expected))
    val credits=mutableMapOf<String,Double>()
    for(block in doc.select(".kbTd")){
        val code=Regex("""([A-Za-z]\w{5,})\s*[-－]""").find(block.text())?.groupValues?.get(1)?:continue
        val amount=Regex("""(\d*\.?\d+)\s*学分""").find(block.text())?.groupValues?.get(1)?.credit()?:continue
        credits[code]=maxOf(credits[code]?:0.0,amount)
    }
    for(t in doc.select("table")){
        val rows=t.rows();val h=rows.firstOrNull()?:continue
        val index=h.indexOfFirst{Regex("课程号.*课程名").containsMatchIn(it)}
        if(index<0||"选课状态" !in h)continue
        return term to rows.drop(1).mapNotNull{r->
            if(r.size<=h.indexOf("选课状态")||Regex("退选|撤销|取消|停开|未选中|落选|待审|不通过|候补|作废").containsMatchIn(r.cell(h,"选课状态")))return@mapNotNull null
            val(code,name)=Regex("""^([A-Za-z]\w{5,})\s*[-－]\s*(.+)$""").find(r[index])!!.destructured
            Triple(code,name,credits[code])
        }.distinctBy{it.first}
    }
    throw Notice("缺少选课表")
}
private data class Report(val major:String,val year:Int,val term:String,val modules:List<Module>,val target:Double?,val plan:String,
    val passed:Double,val studied:Double,val selected:List<String>,val pending:List<Course>,val warnings:List<String>,
    val failedRequired:List<Course>,val planMismatch:Boolean=false)

// A course can appear in several attempts or tracks. Count it only once, in its open required quota.
fun outstandingRequired(modules:List<Module>,failedCodes:Set<String>,studiedCodes:Set<String>):List<Course>{
    val resolved=studiedCodes.toMutableSet()
    modules.flatMap{it.courses}.filter{it.earned>0||it.projected}.forEach{resolved.add(it.code)}
    val outstanding=mutableListOf<Course>()
    for(module in modules){
        var remaining=module.gap(false)
        for(course in module.courses){
            if(remaining<=0)break
            if(course.elective||!course.requiredByPlan||course.points<=0||course.code.isBlank()||
                course.code !in failedCodes||!resolved.add(course.code))continue
            val amount=minOf(remaining,course.points)
            outstanding.add(course.copy(points=amount))
            remaining-=amount
        }
    }
    return outstanding
}
private fun School.report():Report{
    val html=read("$JW/tysfrz/navication.php?id=stuCj")
    val failures=mutableSetOf<String>()
    val results=grades(html,failures)
    val passed=results.values.sumOf{it.points}
    val fields=Jsoup.parse(read("$JW/student/xj.php")).select("tr").flatMap{it.cells().zipWithNext()}.associate{it.first.trimEnd('：',':') to it.second}
    val major=fields.getValue("专业")
    val college=fields.getValue("学院")
    val year=fields.getValue("年级").trimEnd('级').toInt()
    val modules=comparison(read("$JW/student/chengjiPyfaDz.php"),major)
    val warnings=mutableListOf<String>()
    val selected=mutableListOf<String>()
    val planned=modules.flatMap{it.courses}
    var term=html.term()
    val enrolled=runCatching{enrollment(read("$JW/tysfrz/navication.php?id=stuKb"),term)}
    term=enrolled.getOrNull()?.first?:term
    if(term.isBlank())term=runCatching{calendar().code.removeRange(4,5)}.getOrDefault("")
    val finals=if(term.isBlank())emptySet() else runCatching{finalFailures(read("$JW/student/chengjiQm.php"),term)}
        .getOrElse{warnings.add("未取得期末成绩，仅按成绩总表核对。");emptySet()}
    val failedCodes=failures.mapTo(mutableSetOf()){it.substringAfter(':')}+finals
    enrolled.onSuccess{(_,items)->
        for((code,name,amount) in items){
            val credits=amount?:planned.find{it.code==code}?.points
            val status=when{
                code in results||planned.any{it.code==code&&it.earned>0}->"已获得，不重复计入"
                "$term:$code" in failures||code in finals->"未通过"
                credits==null||credits==0.0->"无可计学分"
                else->{results[code]=Course(code,name,credits,credits,term,true,"估算",projected=true);"预计 $credits 分"}
            }
            selected.add("$name   $status")
        }
    }.onFailure{warnings.add("未核实本学期选课，仅统计已获学分。")}
    var plan=""
    var planMismatch=false
    val target=runCatching{
        ensure(year>=2024)
        val directory=J(read("$JW/pyfa2024/data/json_getReaderZyList.php"))
        val revision=Regex("""\(2024版(20\d\d)修订\)$""")
        val candidates=directory.rows("data").filter{it.s("yxm").clean()==college.clean()}.flatMap{it.rows("zyInfo")}.mapNotNull{
            val title=it.s("zym").clean()
            val since=revision.find(title)?.groupValues?.get(1)?.toInt()?:2024
            if(since<=year&&title.replace(revision,"")==major.clean())since to it.id("pid")else null
        }.sortedByDescending{it.first}
        val best=candidates.first()
        ensure(candidates.getOrNull(1)?.first!=best.first)
        val doc=Jsoup.parse(read("$JW/pyfa2024/showpyfa.php?pId=${best.second}").substringBefore("四、课程设置"))
        ensure(doc.selectFirst("h2")!!.text().clean().removeSuffix("专业培养方案")==major.clean())
        val (a,b,t)=Regex("""毕业学分要求必修[：:]?([\d.]+)学分[，,]选修[：:]?([\d.]+)学分[，,]总学分[：:]?([\d.]+)学分""").find(doc.text().clean())!!.destructured
        ensure(t.credit()>0&&kotlin.math.abs(a.credit()+b.credit()-t.credit())<0.001)
        plan=best.second
        planMismatch=a.credit()!=modules.sumOf{it.required}||b.credit()!=modules.sumOf{it.optional}
        t.credit()
    }.getOrElse{warnings.add("未核实方案正文，仅显示个人对照表。");null}
    val pools=mutableMapOf<String,Set<String>>()
    if(target!=null)for((name,path) in mapOf("美育" to "showMy","素质教育课" to "showSzjy"))if(modules.any{it.name==name&&it.optional>0}){
        runCatching{
            val codes=Jsoup.parse(read("$JW/pyfa2024/$path.php")).select("table").flatMap{
                val rows=it.rows();val index=rows.firstOrNull()?.indexOf("课程号")?:-1
                rows.drop(1).mapNotNull{r->r.getOrNull(index)?.takeIf{it.matches(codePattern)}}
            }.toSet()
            ensure(codes.isNotEmpty());pools[name]=codes
        }.onFailure{warnings.add("$name 课程池未加载")}
    }
    val pending=applyCredits(modules,results,pools,term)
    return Report(major,year,term,modules,target,plan,passed,results.values.sumOf{it.points},selected,pending,warnings,
        outstandingRequired(modules,failedCodes,results.keys),planMismatch)
}
internal fun Double.f()=java.math.BigDecimal.valueOf(this).setScale(2,java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
fun dueThisYear(c:Course,year:Int,note:String):Boolean{
    if(Regex("每年|每学年").containsMatchIn(c.offered))return when{
        "四年测试汇总" in note->year==4
        "五年测试汇总" in note->year==5
        else->true
    }
    val last=Regex("S?\\d+").findAll(c.offered.uppercase()).lastOrNull()?.value?:return false
    return if(last.startsWith("S"))last.drop(1).toInt()==year else (last.toInt()+1)/2==year
}
fun MainActivity.credits(){
    page("毕业学分",true)
    load("正在核对学籍、成绩与培养方案…",task={attendanceSession.school().report()}){r->
        val summary=summarizeCredits(r.modules,r.term,r.failedRequired)
        val earned=summary.counted
        val all=r.modules.flatMap{it.courses}
        val year=(r.term.take(4).toIntOrNull()?:0)-r.year+1
        val projected=all.filter{it.projected}.sumOf{it.applied}
        val estimate=all.filter{!it.projected&&it.source=="估算"}.sumOf{it.applied}
        section("${r.year} 级  ·  ${r.major}")
        val key="credits-"+MessageDigest.getInstance("SHA-256").digest((vault.get("school").s("account")+"|"+r.major+"|"+r.year+"|"+r.plan).toByteArray()).contentToString()
        val old=vault.get(key)
        if(!r.planMismatch&&r.warnings.isEmpty())vault.save(key,j("earned" to earned,"time" to display(System.currentTimeMillis())))
        fun selections()=go{
            page("本学期选课")
            if(r.selected.isEmpty())note("没有可核对的选课")
            r.selected.forEach{card(it)}
        }
        fun history()=go{
            page("学期变化")
            var sum=0.0
            all.filter{it.applied>0}.groupBy{it.term}.toSortedMap().forEach{(term,courses)->
                val delta=courses.sumOf{it.applied};sum+=delta
                card(term.ifBlank{"学期未确认"}+"    +${delta.f()} 分","累计 ${sum.f()} 分")
            }
            if(sum==0.0)note("暂无计入记录")
        }
        creditRing(summary,details={go{
            page("学分明细")
            card("预计计入 ${earned.f()} / ${summary.goal.f()} 分","必修还差 ${r.modules.sumOf{it.gap(false)}.f()} 分，选修还差 ${r.modules.sumOf{it.gap(true)}.f()} 分",purple)
            if(r.target!=null)note("方案正文要求 ${r.target.f()} 分")
            if(old.has("earned"))note("较 ${old.s("time")} 变化 ${(earned-old.getDouble("earned")).f()} 分")
            card("已修 ${r.studied.f()} 分","已通过 ${r.passed.f()} 分，选课预计计入 ${projected.f()} 分，课程池估算 ${estimate.f()} 分",click=::selections)
            card("学期变化","按首次通过和认定学期回算",click=::history)
        }},history=::history,failed={go{
            page("必修待补")
            if(r.failedRequired.isEmpty())note("没有待补的挂科必修课")
            r.failedRequired.forEach{card(it.name,it.code+"  ·  ${it.points.f()} 学分",coral)}
            note("只统计挂科且仍需补修的必修课。已通过、已认定和正在重修的课程不重复列入。")
        }},current={go{
            page("本学年学分")
            if(summary.thisYear==null)note("暂时无法确认当前学年",coral)
            else{
                val start=r.term.take(4).toInt()
                section("$start–${start+1} 学年  ·  ${summary.thisYear.f()} 学分")
                all.filter{it.applied>0&&it.inYear(r.term)}.sortedBy{it.term}.forEach{
                    val kind=if(it.projected)"在修" else "已获"
                    card(it.name,"$kind  ·  ${it.applied.f()} 学分",if(it.projected)purple else ink)
                }
            }
            card("本学期选课",click=::selections)
        }})
        r.warnings.forEach{note(it,coral)}
        section("培养方案")
        for(m in r.modules.unfinishedFirst()){
            val due=m.courses.filter{!it.elective&&it.earned==0.0&&dueThisYear(it,year,m.note)}
            val gap=minOf(m.gap(false),due.sumOf{it.points})
            card(m.name+"   ${m.earned.f()} / ${m.total.f()}","本学年必修缺 ${gap.f()}   ·   选修缺 ${m.gap(true).f()}",
                if(m.complete)teal else ink){
                go{
                    page(m.name)
                    note(m.section+"  "+m.note)
                    note("必修要求 ${m.required.f()} 分，选修要求 ${m.optional.f()} 分")
                    m.courses.forEach{c->
                        val label=when{c.projected->"选课预计";c in due->"本学年必修";c.elective&&c.earned==0.0->"可选";else->c.source}
                        card(c.name,"${c.code} · $label · 计入 ${c.applied.f()} / ${c.points.f()}")
                    }
                }
            }
        }
        if(r.pending.isNotEmpty())section("待确认课程")
        r.pending.forEach{card(it.name,it.code+"   "+it.points.f()+" 学分")}
        note("未出分的已选课按预计学分展示，毕业资格以学校审核为准。")
        if(r.planMismatch)note("方案正文与模块合计不同，请向学院核实。",coral)
    }
}

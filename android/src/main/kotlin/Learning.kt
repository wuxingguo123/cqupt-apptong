package cn.cqupt.apptong

import android.net.Uri
import android.provider.OpenableColumns
import okhttp3.*
import org.jsoup.Jsoup
import java.io.File

data class Work(val source:String,val title:String,val course:String,val due:Long?,val url:String="",val activity:J?=null,val session:J?=null,val status:String="")
const val schoolName="学在重邮"
const val rainName="雨课堂"
const val cxName="学习通"

fun School.pages(path:String,key:String,query:String=""):List<J>{
    val entries=linkedMapOf<String,J>()
    for(i in 1..100){
        val data=lms("$path?page=$i&page_size=10$query").json()
        val list=data.getJSONArray(key).objects()
        val n=entries.size
        list.forEach{entries[it.id()]=it}
        if(i>=data.optInt("pages",Int.MAX_VALUE)||entries.size>=data.optInt("total",Int.MAX_VALUE)||
            (!data.has("total")&&!data.has("pages")&&list.size<10))return entries.values.toList()
        ensure(entries.size>n,"学在重邮分页不完整")
    }
    throw Notice("课程列表过长")
}
fun School.courses():List<J>{
    val term=lms("my-semesters").json().getJSONArray("semesters").objects().filter{it.optBoolean("is_active")}
        .maxWithOrNull(compareBy<J>{it.optLong("academic_year_id")}.thenBy{it.optLong("id")})?.id()?:throw Notice("平台没有标记当前学期")
    val conditions=enc(j("semester_id" to A().put(term)))
    return pages("my-courses","courses","&conditions=$conditions&fields=id,name,display_name,semester_id")
        .filter{it.s("semester_id").ifBlank{it.obj("semester").s("id")}==term}
}
fun mergeTodos(courses:List<J>,assignments:Map<String,List<J>>,todos:List<J>):List<Work>{
    val work=linkedMapOf<String,Work>()
    val byCourse=todos.groupBy{it.s("course_id")}
    for(course in courses){
        val cid=course.id()
        val name=course.s("display_name","name")
        val records=assignments[cid].orEmpty().filter{it.s("course_id") in listOf("",cid)}
        // The homework endpoint is authoritative even if its type field is absent.
        val grouped=linkedMapOf<Pair<String,String>,MutableList<J>>()
        fun include(item:J,type:String){
            val id=item.s("id")
            if(!id.matches(Regex("[1-9][0-9]*")))return
            grouped.getOrPut(type to id){mutableListOf()}.add(item)
        }
        records.forEach{include(it,"homework")}
        byCourse[cid].orEmpty().forEach{include(it,it.s("type").lowercase().ifBlank{"homework"})}
        for((key,items) in grouped){
            if(items.any{it.optBoolean("submitted")})continue
            val (type,id)=key
            val title=items.firstNotNullOfOrNull{it.s("title").ifBlank{null}}?:"课程待办"
            val due=items.firstNotNullOfOrNull{stamp(it.s("end_time","due_at","deadline"))}
            val activity=if(type=="homework")j("id" to id,"course_id" to cid,"is_locked" to items.any{it.optBoolean("is_locked")}) else null
            work["$cid:$type:$id"]=Work(schoolName,title,name,due,"$LMS/course/$cid/learning-activity#/",activity,
                status=if(activity==null)"待办" else "")
        }
    }
    return work.values.toList()
}
internal fun School.assignments(index:CourseIndex,force:Boolean,warn:(String)->Unit):List<Work>{
    val courses=courses()
    val todos=runCatching{lms("todos").json().getJSONArray("todo_list").objects()}
        .onFailure{warn("待办未同步")}.getOrNull()
    val byCourse=todos?.groupBy{it.s("course_id")}
    val assignments=mutableMapOf<String,List<J>>()
    for(course in courses.sortedByDescending{it.id() in byCourse.orEmpty()}){
        requireCurrent()
        val id=course.id()
        runCatching{
            index.read(id,byCourse?.getOrDefault(id,emptyList()),force,System.currentTimeMillis()){
                pages("courses/$id/homework-activities","homework_activities")
            }
        }
            .onSuccess{assignments[id]=it}
            .onFailure{warn(course.s("display_name","name").ifBlank{"课程 $id"}+"作业未同步")}
    }
    requireCurrent()
    return mergeTodos(courses,assignments,todos.orEmpty())
}
fun orderedWorks(items:List<Work>,sources:List<String>)=items.filter{it.source in sources}
    .sortedWith(compareBy<Work>{it.due?:Long.MAX_VALUE}.thenBy{it.source}.thenBy{it.course}.thenBy{it.title})

fun MainActivity.workJobs(home:Boolean=false,initial:MutableList<Work>?=null):Map<String,((String)->Unit)->List<Work>>{
    val jobs=linkedMapOf<String,((String)->Unit)->List<Work>>()
    val logged=vault.get("rain").rows("accounts").filter{it.s("domain")=="changjiang.yuketang.cn"}
    fun register(platform:String,identity:String,fetch:((String)->Unit)->List<Work>){
        val key=localKey(platform,identity)
        initial?.addAll(sessions.tasks.preview(platform,key).orEmpty())
        jobs[platform]=sessions.tasks.job(platform,key,manualRefresh,home,fetch)
    }
    val account=vault.get("school")
    if(account.has("secret")){
        val force=manualRefresh
        register(schoolName,account.s("account")){warn->
            val school=attendanceSession.school()
            val owner=localKey(schoolName,school.connect())
            sessions.tasks.withCourseIndex(owner){index->school.assignments(index,force,warn)}
        }
    }
    if(logged.isNotEmpty())register(rainName,logged.map{it.identity()}.sorted().joinToString()){warn->logged.flatMap{account->
        runCatching{rainHomework(account)}.getOrElse{warn(it.hint());emptyList()}
    }}
    val cx=cxUser()
    if(cx.isNotBlank())register(cxName,cx){Chaoxing().homework()}
    return jobs
}
fun MainActivity.openWork(w:Work){
    when{
        w.url.isBlank()->{
            workFilter=listOf("全部",schoolName,rainName,cxName).indexOf(w.source).coerceAtLeast(0)
            select(1)
        }
        w.activity!=null->go{submission(w)}
        w.session!=null->openRain(w)
        else->web(w.url)
    }
}
fun MainActivity.homework(){
    page("作业与待办",true)
    val options=listOf("全部",schoolName,rainName,cxName)
    var filter=workFilter
    val tabs=body.box(true,6)
    val results=body.box(gap=4)
    val items=mutableListOf<Work>()
    val jobs=workJobs(initial=items)
    val errors=mutableMapOf<String,String>()
    val pending=mutableSetOf<String>()
    val started=mutableSetOf<String>()
    val id=epoch
    fun request(sources:List<String>,updated:()->Unit){
        for(name in sources){
            val job=jobs[name]?:continue
            if(!started.add(name))continue
            pending.add(name)
            io.execute{
                val warnings=linkedSetOf<String>()
                val data=runCatching{job{warnings.add(it)}}
                runOnUiThread{if(id==epoch){
                    pending.remove(name)
                    data.onSuccess{items.removeAll{row->row.source==name};items.addAll(it)}.onFailure{warnings.add(it.hint())}
                    if(warnings.isNotEmpty())errors[name]=warnings.joinToString("、",limit=3)
                    updated()
                }}
            }
        }
    }
    fun render(){
        tabs.removeAllViews();results.removeAllViews()
        options.forEachIndexed{i,title->tabs.btn(title,i==filter,1){filter=i;workFilter=i;render();scroll.scrollTo(0,0)}.apply{textSize=13f;pad(1,9)}}
        val old=body
        body=results
        try{
            val sources=if(filter==0)options.drop(1) else listOf(options[filter])
            request(sources,::render)
            val shown=orderedWorks(items,sources)
            if(shown.any{it.url.isBlank()})note("正在使用本机摘要，同步后可打开详情。")
            for(w in shown){
                val date=w.due?.let{display(it).drop(5)+" 截止"}?:"无截止时间"
                val color=if(w.due!=null&&w.due<System.currentTimeMillis())coral else ink
                card(w.title,"${w.source}  ·  ${w.course}\n$date  ${w.status}",color){
                    if(w.url.isBlank())toast("请等待同步完成或点刷新重试") else openWork(w)
                }
            }
            val busy=pending.intersect(sources.toSet())
            if(busy.isNotEmpty())note("正在同步 "+busy.joinToString("、")+"…",purple)
            else if(shown.isEmpty()&&sources.any{it in jobs}&&sources.none{it in errors})note("已连接的平台暂无待处理事项")
            for(s in sources)if(s in errors)note("$s · ${errors[s]}",coral)
            val missing=sources.filter{it !in jobs}
            if(missing.isNotEmpty())card("连接"+missing.joinToString("、"),"登录后在这里汇总本学期任务",purple){
                when(missing.singleOrNull()){
                    schoolName->go{editAccount("school","重邮统一身份认证")}
                    rainName->go{rainAccounts()}
                    cxName->go{editAccount("cx",cxName)}
                    else->select(2)
                }
            }
        }finally{body=old}
    }
    render()
}
fun MainActivity.fileName(uri:Uri):String=contentResolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use{
    if(it.moveToFirst())it.getString(0)else null
}?.substringAfterLast('/')?.replace(Regex("[\\r\\n\"]"),"_")?:"attachment"

private fun MainActivity.upload(school:School,uri:Uri):Long{
    val tmp=File.createTempFile("upload",null,cacheDir)
    try{
        val name=fileName(uri)
        val size=contentResolver.openInputStream(uri)!!.use{source->tmp.outputStream().use{source.copyTo(it)}}
        ensure(size>0,"附件为空")
        val record=school.lms("uploads",j("name" to name,"size" to size,"parent_type" to null,"parent_id" to 0)).json()
        val id=record.id().toLong()
        ensure(!record.optBoolean("is_cc_video"),"请在学校视频入口提交")
        val raw=record.s("storage_type")=="S3"&&record.s("transcoder")=="WRPC"
        val target=record.s("upload_url","url")
        ensure(target.isNotBlank())
        var url=HttpUrl.get("$LMS/").resolve(target)!!
        val campus=url.host().endsWith(".tc.cqupt.edu.cn")
        val qiniu=Regex("""\.(qiniup\.com|qbox\.me|qiniu\.com)$""").containsMatchIn(url.host())
        val signed=Regex("""\.(amazonaws\.com(\.cn)?|aliyuncs\.com|myqcloud\.com|myhuaweicloud\.com|ksyuncs\.com)$""").containsMatchIn(url.host())&&
            url.queryParameterNames().any{it.lowercase() in setOf("x-amz-signature","signature","x-oss-signature","q-signature")}
        ensure(campus||raw&&url.isHttps()&&signed||!raw&&qiniu,"学校返回的上传地址无效")
        val data=RequestBody.create(MediaType.parse(contentResolver.getType(uri)?:"application/octet-stream"),tmp)
        val payload=if(raw)data else MultipartBody.Builder().setType(MultipartBody.FORM).apply{
            if(qiniu){
                url=url.newBuilder().scheme("https").port(443).build()
                val key=record.getString("key")
                val token=school.lms("uptoken?key="+enc(key)).json().getString("uptoken")
                addFormDataPart("key",key);addFormDataPart("token",token)
            }
            addFormDataPart("file",name,data)
        }.build()
        val response=http(url.toString(),payload,method=if(raw)"PUT" else "POST",engine=if(campus)school.engine else client).ok()
        val parsed=runCatching{J(response)}.getOrNull()
        ensure(parsed?.has("error")!=true&&parsed?.optBoolean("success",true)!=false,"上传附件失败")
        if(raw)school.lms("uploads/$id/callback",J()).ok()
        return id
    }finally{tmp.delete()}
}
fun MainActivity.submission(w:Work){
    page("作业详情",true)
    val a=w.activity!!
    val id=a.id()
    load(task={
        val login=attendanceSession.login()
        val school=login.school
        val user=login.uid
        val detail=school.lms("activities/$id").json()
        ensure(detail.id()==id&&detail.s("type")=="homework"&&detail.s("course_id") in listOf("",a.id("course_id")),"作业编号不匹配")
        val group=detail.optBoolean("submit_by_group")||detail.obj("data").optBoolean("submit_by_group")
        ensure(!group||detail.optLong("group_id")>0,"请先在学校平台加入小组")
        val owner=if(group)"groups/"+detail.id("group_id") else "students/$user"
        val history=school.lms("activities/$id/$owner/submission_list").json().rows("list").filter{!it.optBoolean("is_draft")&&it.has("id")}
        Triple(school,detail,history)
    }){(school,detail,history)->
        val data=detail.obj("data")
        section(w.title)
        note(Jsoup.parse(data.s("description").ifBlank{detail.s("description")}).text())
        val limit=data.optInt("submit_times")
        val closed=detail.optBoolean("is_closed")||detail.optBoolean("submission_closed")||
            (!data.optBoolean("non_submit_times")&&limit>0&&detail.optInt("user_submit_count",history.size)>=limit)
        if(a.optBoolean("is_locked")||detail.optBoolean("is_locked")||!detail.optBoolean("is_started",true)||
            closed&&!detail.optBoolean("need_make_up")&&!detail.optBoolean("need_resubmit"))note("当前不可提交",coral)
        else{
            val answer=field("输入作业内容",lines=5)
            val files=mutableSetOf<Uri>()
            val list=body.box()
            fun render(){
                list.removeAllViews()
                files.forEach{uri->list.btn("移除  ·  "+fileName(uri)){files.remove(uri);render()}}
            }
            body.btn("添加附件"){pick("*/*"){files.add(it);render()}}
            body.btn("提交作业",true){
                val text=answer.text.toString().trim()
                if(text.isBlank()&&files.isEmpty())return@btn toast("请填写内容或添加附件")
                confirm("将「${w.title}」及 ${files.size} 个附件提交到学在重邮？","提交"){
                    val attachments=files.toList()
                    load("正在上传并提交…",true,{
                        val uploads=attachments.map{upload(school,it)}
                        val payload=j("comment" to android.text.TextUtils.htmlEncode(text).replace("\n","<br>"),"uploads" to A(uploads),"is_draft" to false,"slides" to A())
                        val result=runCatching{school.lms("course/activities/$id/submissions",payload)}.getOrNull()
                        ensure(result?.code==201,"未确认提交结果，请刷新核对提交记录，避免重复提交。")
                    }){sessions.tasks.clear(schoolName);toast("已提交");reload()}
                }
            }
        }
        section("提交记录  ·  ${history.size}")
        history.forEach{card(it.s("submitted_at","created_at"))}
    }
}

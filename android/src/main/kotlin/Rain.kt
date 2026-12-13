package cn.cqupt.apptong

import android.graphics.BitmapFactory
import android.webkit.CookieManager
import android.widget.ImageView
import android.os.Build
import android.provider.MediaStore
import android.content.ContentValues
import okhttp3.*

val servers=linkedMapOf("changjiang.yuketang.cn" to "长江雨课堂","pro.yuketang.cn" to "荷塘雨课堂","huanghe.yuketang.cn" to "黄河雨课堂","www.yuketang.cn" to "雨课堂主站")
fun J.origin()="https://"+s("domain").also{ensure(it in servers)}
fun J.headers()=mapOf("Cookie" to "sessionid="+s("cookie"),"xt-agent" to "web","Referer" to origin()+"/")
fun J.rainData(path:String,body:J?=null,extra:Map<String,String> = emptyMap()):J{
    val data=http(origin()+path,body?.body(),headers()+mapOf("xtbz" to "ykt","Accept" to "application/json")+extra).json()
    ensure(listOf("errcode","error_code","errorcode","code").all{data.optInt(it,0)==0}&&data.optBoolean("success",true),
        data.s("msg").ifBlank{"请在个人页重新登录雨课堂"})
    return data.obj("data")
}
fun MainActivity.openRain(work:Work){
    val account=work.session!!
    val origin=account.origin()+"/"
    load("正在打开雨课堂…",task={
        val jar=Jar()
        http(origin+"v/course_meta/user_info",headers=account.headers(),engine=client.newBuilder().cookieJar(jar).build()).ok()
        jar.loadForRequest(HttpUrl.get(origin)).find{it.name()=="csrftoken"}?.value()
    }){csrf->
        val manager=CookieManager.getInstance()
        if(csrf!=null)manager.setCookie(origin,"csrftoken=$csrf; Path=/; Secure")
        manager.setCookie(origin,"sessionid=${account.s("cookie")}; Path=/; Secure; HttpOnly"){ok->
            if(ok)web(work.url)else toast("会话写入失败")
        }
    }
}
fun rainHomework(account:J):List<Work>{
    val term=calendar()
    val results=linkedMapOf<String,Work>()
    val courses=account.rainData("/v2/api/web/courses/list?identity=2").getJSONArray("list").objects()
    for(course in courses.filter{it.s("term")==term.code}){
        val id=course.id("classroom_id")
        val meta=course.obj("course")
        val cid=meta.s("id").ifBlank{course.s("course_id")}
        val uni=meta.s("university_id").ifBlank{course.s("university_id")}
        val query="classroom_id=$id&term=latest"+if(uni.isBlank())"" else "&uv_id=$uni"
        val base=account.origin()+"/v2/web/"
        val fallback="studentLog/$id?classroom_id=$id&platform_id="+meta.s("platform").ifBlank{"3"}+if(uni.isBlank())"" else "&university_id=$uni"
        val leaves by lazy {runCatching{
            account.rainData("/c27/online_courseware/schedule/course/progress/?course_id=$cid&$query").rows("course_progress").flatMap{it.rows("section_leaf_list")}
        }.getOrDefault(emptyList())}
        val seen=mutableSetOf<String>()
        for(page in 0..99){
            val data=account.rainData("/v2/api/web/logs/learn/$id?actype=-1&page=$page&offset=100&sort=-1&$query")
            val activities=data.getJSONArray("activities").objects()
            if(!seen.add(activities.joinToString{it.s("id","courseware_id","create_time")}))break
            for(item in activities){
                val type=item.optInt("type")
                if(type !in listOf(4,5,19,20)||item.optBoolean("submitted"))continue
                val title=item.s("title").ifBlank{"未命名作业"}
                val content=item.obj("content")
                val leaf=content.s("leaf_id")
                val ex=content.s("leaf_type_id")
                val ref=item.s("courseware_id")
                val key="$id:$type:"+leaf.ifBlank{ref.ifBlank{item.s("id")}}
                if(key in results)continue
                val info=if(type!=19)J() else leaves.find{it.s("id")==leaf&&it.s("name")==title}
                    ?:leaves.singleOrNull{it.s("name")==title&&it.s("leaf_type_id") in listOf("",ex)}?:J()
                val sku=content.s("sku_id").ifBlank{info.s("sku_id")}
                var due=stamp(content.s("score_d"))?:stamp(info.s("score_deadline"))?:stamp(item.s("deadline"))
                var path=fallback
                var state="待核对"
                when(type){
                    4->{
                        if(item.optInt("status")==1)state=""
                        if(ref.isNotBlank())path=if(item.optInt("status") in 2..3)"quizSummary/$id/$ref" else "studentQuiz/$ref/1"
                    }
                    19->{
                        if(leaf.isNotBlank()&&sku.isNotBlank())path="cloud/student/exercise/$id/$leaf/$sku"
                        val p=info.obj("progress")
                        if(p.optInt("total")>0&&p.has("done")){
                            if(p.optInt("done")==p.optInt("total"))continue
                            state=""
                        }else if(ex.isNotBlank()){
                            val suffix=if(sku.isEmpty())"" else "$sku/"
                            val questions=runCatching{account.rainData("/mooc-api/v1/lms/exercise/get_exercise_list/$ex/$suffix?$query")}.getOrNull()
                            val list=questions?.rows("problems").orEmpty()
                            if(list.isNotEmpty()&&questions?.optInt("problem_count",list.size)==list.size){
                                if(list.all{it.obj("user").let{u->u.optLong("submit_time")>0||u.optInt("status") in 3..4}})continue
                                state=""
                            }
                        }
                    }
                    else->{
                        val exam=if(type==5)ref else ex
                        if(exam.isNotBlank()){
                            path="exam/$id/$exam"+if(type==20&&leaf.isNotBlank())"?leaf_id=$leaf" else ""
                            val cover=runCatching{account.rainData("/v/exam/cover?exam_id=$exam&$query")}.getOrNull()
                            if(cover!=null){
                                due=stamp(cover.s("deadline"))?:due
                                if(cover.obj("face_auth_status").optInt("monitor_status")!=2){
                                    if(cover.obj("result").optInt("status") in 4..5)continue
                                    state=""
                                }
                            }
                        }
                    }
                }
                results[key]=Work(rainName,title,course.s("name").ifBlank{meta.s("name")},due,base+path,session=account,status=state)
            }
            if(activities.isEmpty()||!data.optBoolean("has_more",activities.size>=100))break
        }
    }
    return results.values.toList()
}
fun J.identity()=s("domain")+"-"+s("id")
fun MainActivity.updateRain(a:J,delete:Boolean=false){
    sessions.tasks.clear(rainName)
    val data=vault.get("rain").rows("accounts").filter{it.identity()!=a.identity()}
    vault.save("rain",j("accounts" to A(if(delete)data else data+a)))
    rain.start()
}
fun MainActivity.rainAccounts(){
    page("雨课堂账号")
    for(a in vault.get("rain").rows("accounts")){
        card(a.s("name"),servers[a.s("domain")].orEmpty()){confirm("移除该账号并停止课堂监听？","移除"){
            updateRain(a,true);vault.save(a.identity(),null);reload()
        }}
    }
    body.btn("微信扫码添加",true){choose("选择学校服务器",servers.values.toList()){go{qrLogin(servers.keys.elementAt(it))}}}
    note("长江雨课堂的作业将合并到「作业」页。课堂监听可在首页雨课堂助手内开启。")
}
fun MainActivity.qrLogin(domain:String){
    page(servers.getValue(domain),true)
    val id=epoch
    val hint=note("正在请求二维码…")
    val img=body.put(ImageView(this),12,h=280)
    var image:ByteArray?=null
    body.btn("保存二维码"){
        val data=image?:return@btn toast("二维码尚未加载")
        if(Build.VERSION.SDK_INT<29){
            startActivityForResult(android.content.Intent(android.content.Intent.ACTION_CREATE_DOCUMENT).setType("image/png").putExtra(android.content.Intent.EXTRA_TITLE,"rain.png"),31)
            picker={uri->contentResolver.openOutputStream(uri)?.use{it.write(data)};toast("已保存")}
        }else runCatching{
            val uri=contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,ContentValues().apply{
                put("_display_name","Rain-${System.currentTimeMillis()}.png");put("mime_type","image/png")
            })!!
            contentResolver.openOutputStream(uri)!!.use{it.write(data)};toast("已保存到相册")
        }.onFailure{toast("保存失败")}
    }
    val request=j("op" to "requestlogin","role" to "web","version" to 1.4,"type" to "qrcode","from" to "web").toString()
    val socket=client.newWebSocket(Request.Builder().url("wss://$domain/wsapp/").build(),object:WebSocketListener(){
        override fun onOpen(ws:WebSocket,response:Response){ws.send(request)}
        override fun onFailure(ws:WebSocket,t:Throwable,response:Response?){runOnUiThread{if(id==epoch)hint.text="连接已断开，请刷新"}}
        override fun onMessage(ws:WebSocket,text:String){
            runCatching{
                val f=J(text)
                if(f.s("op")=="requestlogin"&&f.s("ticket").startsWith("https://mp.weixin.qq.com/")){
                    val data=bytes(f.s("ticket"))
                    val bitmap=BitmapFactory.decodeByteArray(data,0,data.size)!!
                    runOnUiThread{if(id==epoch){image=data;img.setImageBitmap(bitmap);hint.text="请用微信扫一扫，或保存后从微信相册识别"}}
                }
                if(f.s("op")=="loginsuccess"){
                    val jar=Jar()
                    val url="https://$domain/pc/web_login"
                    http(url,j("UserID" to f.get("UserID"),"Auth" to f.get("Auth")).body(),engine=client.newBuilder().cookieJar(jar).build()).ok()
                    val cookie=jar.loadForRequest(HttpUrl.get(url)).first{it.name()=="sessionid"}.value()
                    val a=j("domain" to domain,"cookie" to cookie)
                    val info=a.rainData("/api/v3/user/basic-info")
                    a.put("id",info.get("id")).put("name",info.s("name").ifBlank{"雨课堂账号"})
                    runOnUiThread{if(id==epoch){updateRain(a);toast("已登录");onBackPressed()}}
                }
            }.onFailure{runOnUiThread{if(id==epoch)hint.text="登录失败，请刷新二维码"}}
        }
    })
    fun refresh(){later(55000){socket.send(request);refresh()}}
    refresh()
    dispose={socket.cancel()}
}

package cn.cqupt.apptong

import android.app.*
import android.content.Context
import android.os.*
import android.speech.tts.TextToSpeech
import android.widget.Switch
import okhttp3.*
import java.util.concurrent.*
import java.util.Base64

private data class Provider(val name:String,val model:String,val url:String)
private val models=listOf(
    Provider("通义千问","qwen3-vl-plus","https://dashscope.aliyuncs.com/compatible-mode/v1/chat/completions"),
    Provider("DeepSeek","deepseek-flash","https://api.deepseek.com/chat/completions"),
    Provider("ModelScope","Qwen/Qwen3.5-397B-A17B","https://api-inference.modelscope.cn/v1/chat/completions")
)
private fun chat(key:J,prompt:String,cover:String=""):String{
    val p=models[key.getInt("provider")]
    var content:Any=prompt
    if(cover.isNotEmpty()){
        val url=if(p.name=="DeepSeek")"data:image/jpeg;base64,"+Base64.getEncoder().encodeToString(bytes(cover)) else cover
        content=A().put(j("type" to "text","text" to prompt)).put(j("type" to "image_url","image_url" to j("url" to url)))
    }
    val body=j("model" to p.model,"messages" to A().put(j("role" to "user","content" to content)),"max_tokens" to 512)
    when(p.name){
        "通义千问"->body.put("enable_thinking",false)
        "DeepSeek"->body.put("thinking",j("type" to "disabled"))
        else->body.put("chat_template_kwargs",j("enable_thinking" to false))
    }
    val reply=http(p.url,body.body(),mapOf("Authorization" to "Bearer "+key.getString("secret"))).json()
    return reply.getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content").trim().also{ensure(it.isNotBlank())}
}
fun MainActivity.toggle(title:String,on:Boolean,change:(Boolean)->Unit){
    body.put(Switch(this).apply{
        text=title;textSize=15f;setTextColor(ink);isChecked=on;pad(14);background=rect(white,14)
        setOnCheckedChangeListener{_,v->change(v)}
    },8)
}
fun MainActivity.aiSettings(){
    page("AI 大模型")
    val config=vault.get("ai")
    val keys=config.rows("keys")
    fun save(values:List<J>){vault.save("ai",config.put("keys",A(values)));reload()}
    keys.forEachIndexed{i,key->
        val p=models[key.getInt("provider")]
        card(p.name+if(i==0)"  ·  主用" else "  ·  备用",p.model+"   ••••"+key.s("secret").takeLast(4)){
            choose("管理密钥",listOf("测试连接","设为主用","删除")){choice->
                when(choice){
                    0->load("正在测试…",task={chat(key,"仅回复 OK")}){toast("连接成功")}
                    1->save(listOf(key)+(keys-key))
                    else->confirm("删除这个密钥？"){save(keys-key)}
                }
            }
        }
    }
    toggle("主用失败时切换备用密钥",config.optBoolean("fallback",true)){vault.save("ai",config.put("fallback",it))}
    section("添加密钥")
    var index=0
    val select=body.btn(models.first().name){}
    select.action{choose("服务商",models.map{it.name}){index=it;select.text=models[it].name}}
    val input=field("API 密钥",secret=true)
    body.btn("保存密钥",true){
        val token=input.text.toString().trim()
        if(!token.matches(Regex("[!-~]{6,}"))||keys.any{it.s("secret")==token})toast("密钥格式无效或已保存")
        else save(keys+j("provider" to index,"secret" to token))
    }
    note("开启自动答题后，题目图片会发送给所选服务商。")
}
fun MainActivity.rainPage(){
    page("雨课堂助手",true)
    val accounts=vault.get("rain").rows("accounts")
    if(accounts.isEmpty())body.btn("添加雨课堂账号",true){go{rainAccounts()}}
    accounts.forEach{a->
        section(a.s("name")+"  ·  "+servers[a.s("domain")])
        fun set(k:String,v:Boolean){updateRain(a.put(k,v))}
        toggle("监听课堂并签到",a.optBoolean("watch")){set("watch",it)}
        toggle("AI 自动答题",a.optBoolean("answer")){set("answer",it)}
        if(vault.get("ai").rows("keys").isEmpty())body.btn("设置 AI 密钥"){go{aiSettings()}}
        note("监听需要保持应用运行。自动答题会发送题目图片并提交答案，识别失败时不会提交。")
        for((id,title) in mapOf("signin" to "签到","problem" to "答题","call" to "点名")){
            toggle("$title · 系统通知",a.optBoolean(id)){
                set(id,it)
                if(it&&Build.VERSION.SDK_INT>=33)requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"),10)
            }
            toggle("$title · 语音播报",a.optBoolean("voice$id")){set("voice$id",it)}
        }
        section("最近活动")
        val events=vault.get(a.identity()).rows("events")
        if(events.isEmpty())note("暂无活动")
        events.forEach{card(it.s("title"),it.s("time")+"  "+it.s("course"))}
    }
}
class RainMonitor(private val context:Context,private val vault:Vault){
    private val timer=Executors.newScheduledThreadPool(2)
    private var poll:ScheduledFuture<*>?=null
    private val sockets=ConcurrentHashMap<String,WebSocket>()
    private val answered=ConcurrentHashMap.newKeySet<String>()
    private val closed=ConcurrentHashMap.newKeySet<String>()
    private val manager=context.getSystemService(NotificationManager::class.java)
    private var tts:TextToSpeech?=null
    @Volatile private var generation=0
    @Synchronized fun start(){
        generation++
        val token=generation
        poll?.cancel(true)
        sockets.values.forEach{it.cancel()};sockets.clear()
        val accounts=vault.get("rain").rows("accounts").filter{it.optBoolean("watch")}
        if(accounts.isEmpty())return
        if(tts==null)tts=TextToSpeech(context){}
        manager.createNotificationChannel(NotificationChannel("rain","课堂提醒",NotificationManager.IMPORTANCE_HIGH))
        poll=timer.scheduleWithFixedDelay({
            for(a in accounts)runCatching{
                val list=a.rainData("/api/v3/classroom/on-lesson-upcoming-exam").rows("onLessonClassrooms")
                val keys=list.map{a.identity()+":"+it.s("lessonId")}
                if(token!=generation)return@runCatching
                sockets.keys.filter{it.startsWith(a.identity()+":")&&it !in keys}.forEach{sockets.remove(it)?.cancel()}
                for((i,item) in list.withIndex())if(keys[i] !in sockets.keys&&token==generation)connect(a,item,keys[i],token)
            }.onFailure{if(generation==token)event(a,"","课堂同步失败，请检查网络或重新登录","session")}
        },0,60,TimeUnit.SECONDS)
    }
    fun stop(){generation++;timer.shutdownNow();sockets.values.forEach{it.cancel()};tts?.shutdown()}
    @Synchronized private fun event(a:J,course:String,msg:String,type:String){
        val log=vault.get(a.identity())
        val entries=listOf(j("title" to msg,"course" to course,"time" to display(System.currentTimeMillis())))+log.rows("events")
        vault.save(a.identity(),log.put("events",A(entries.take(6))))
        if(a.optBoolean(type))runCatching{
            manager.notify(msg.hashCode(),Notification.Builder(context,"rain").setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(course).setContentText(msg).setAutoCancel(true).build())
        }
        if(a.optBoolean("voice$type"))tts?.speak("$course，$msg",TextToSpeech.QUEUE_ADD,null,msg)
    }
    private fun connect(a:J,item:J,key:String,token:Int){
        val course=item.s("courseName")
        val headers=a.headers().toMutableMap()
        val req=Request.Builder().url(a.origin()+"/api/v3/lesson/checkin").headers(Headers.of(headers))
            .post(j("source" to 21,"lessonId" to item.get("lessonId")).body()).build()
        val auth=client.newCall(req).execute().use{r->
            r.header("Set-Auth")?.let{headers["Authorization"]="Bearer $it"}
            J(r.body()!!.string()).obj("data").s("lessonToken")
        }
        if(generation!=token)return
        if(auth.isEmpty())return event(a,course,"签到失败","signin")
        event(a,course,"签到成功","signin")
        val request=Request.Builder().url("wss://"+a.s("domain")+"/wsapp/").headers(Headers.of(headers)).build()
        val slides=ConcurrentHashMap<String,J>()
        val ws=client.newBuilder().pingInterval(25,TimeUnit.SECONDS).build().newWebSocket(request,object:WebSocketListener(){
            override fun onOpen(ws:WebSocket,r:Response){
                ws.send(j("op" to "hello","userid" to a.get("id"),"role" to "student","auth" to auth,"lessonid" to item.get("lessonId")).toString())
            }
            override fun onFailure(ws:WebSocket,t:Throwable,r:Response?){sockets.remove(key,ws)}
            override fun onClosed(ws:WebSocket,c:Int,reason:String){sockets.remove(key,ws)}
            override fun onMessage(ws:WebSocket,text:String){
                if(token!=generation)return
                val f=runCatching{J(text)}.getOrNull()?:return
                val ref=f.obj("problem")
                val raw=ref.s("prob","sid")
                val op=f.s("op")
                when(op){
                    "lessonfinished"->{ws.close(1000,null);event(a,course,"下课","lesson");return}
                    "callpaused"->if(f.s("name")==a.s("name"))event(a,course,"你被点名了","call")
                    "lockproblem"->{listOf(ref.s("prob"),ref.s("sid"),slides[raw]?.s("problemId")).forEach{closed.add("$key:$it")};return}
                }
                val ids=mutableSetOf<String>()
                f.optJSONArray("unlockedproblem")?.let{for(i in 0 until it.length())ids.add(it.optString(i))}
                if(op=="unlockproblem"&&raw.isNotEmpty())ids.add(raw)
                val presentations=(listOf(ref.s("pres"),f.s("presentation"))+f.rows("timeline").map{it.s("pres")}).filter{it.isNotEmpty()}.distinct()
                for(p in presentations)runCatching{
                    for(slide in a.rainData("/api/v3/lesson/presentation/fetch?presentation_id="+enc(p),extra=headers).rows("slides")){
                        val problem=slide.obj("problem").put("cover",slide.s("cover"))
                        if(problem.has("problemId")){
                            slides[problem.s("problemId")]=problem
                            slides[slide.s("id")]=problem
                        }
                    }
                }
                for(id in ids){
                    val problem=slides[id]
                    val uid="$key:"+(problem?.s("problemId")?:id)
                    if(token!=generation||closed.contains(uid)||!answered.add(uid))continue
                    event(a,course,"收到题目","problem")
                    if(problem==null||!a.optBoolean("answer")||!problem.isNull("result"))continue
                    val limit=problem.optLong("limit",ref.optLong("limit"))
                    val until=if(limit>0)problem.optLong("sendTime",System.currentTimeMillis())+limit*1000 else Long.MAX_VALUE
                    io.execute{
                        runCatching{
                            val result=answer(problem)
                            if(token!=generation||closed.contains(uid)||closed.contains("$key:$id")||sockets[key]!==ws||System.currentTimeMillis()>=until)return@execute
                            a.rainData("/api/v3/lesson/problem/answer",j("problemId" to problem.get("problemId"),"problemType" to problem.get("problemType"),
                                "dt" to System.currentTimeMillis(),"result" to result),headers)
                            event(a,course,"已提交 AI 答案","problem")
                        }.onFailure{if(token==generation)event(a,course,"自动答题未确认，请手动核对","problem")}
                    }
                }
            }
        })
        if(token==generation)sockets[key]=ws else ws.cancel()
    }
    private fun answer(problem:J):Any{
        val cfg=vault.get("ai")
        val type=problem.getInt("problemType")
        val cover=problem.s("cover").replaceFirst("http:","https:")
        ensure(cover.startsWith("https://")&&type in listOf(1,2,3,5))
        val options=problem.rows("options").map{it.s("key")}.filter{it.isNotBlank()}.distinct()
        val count=when(type){1->1;3->problem.optInt("pollingCount",1);else->options.size}
        val prompt=if(type==5)"请阅读图片中的简答题，仅回复简洁的答案。" else "请从 $options 中选出正确答案，最多 $count 项，仅回复编号，用空格分隔。"
        for(key in cfg.rows("keys").take(if(cfg.optBoolean("fallback",true))Int.MAX_VALUE else 1))runCatching{
            val text=chat(key,prompt,cover)
            if(type==5)return j("content" to text,"pics" to A().put(j("pic" to "","thumb" to "")))
            val tokens=text.uppercase().split(Regex("[\\s,，、;；]+"))
            val result=options.filter{it.uppercase() in tokens}.take(count)
            if(result.isNotEmpty())return A(result)
        }
        throw Notice("未识别答案")
    }
}
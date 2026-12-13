package cn.cqupt.apptong

import okhttp3.*
import org.json.*
import org.jsoup.Jsoup
import java.net.URLEncoder
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.*
import java.security.SecureRandom
import java.util.Base64

typealias J = JSONObject
typealias A = JSONArray
fun j(vararg pairs:Pair<String,Any?>)=J().apply{for((k,v) in pairs)put(k,v?:J.NULL)}
fun J.s(vararg names:String)=names.firstNotNullOfOrNull { if(isNull(it))null else optString(it).trim().takeIf(String::isNotEmpty) }.orEmpty()
fun J.obj(key:String)=optJSONObject(key)?:J()
fun J.rows(key:String)=optJSONArray(key)?.objects().orEmpty()
fun A.objects()=(0 until length()).map{getJSONObject(it)}
fun J.id(key:String="id")=s(key).also{ensure(it.matches(Regex("[1-9][0-9]*")))}
fun enc(text:Any)=URLEncoder.encode(text.toString(),"UTF-8").replace("+","%20")
fun J.body()=RequestBody.create(MediaType.get("application/json; charset=utf-8"),toString())
val client=OkHttpClient.Builder().retryOnConnectionFailure(false).followRedirects(false)
    .connectTimeout(10,TimeUnit.SECONDS).readTimeout(25,TimeUnit.SECONDS).writeTimeout(90,TimeUnit.SECONDS).build()
data class Reply(val url:HttpUrl,val code:Int,val text:String,val location:String){
    fun ok():String {ensure(code in 200..299,"服务请求失败（HTTP $code），请检查登录状态。");return text}
    fun json()=J(ok())
}
fun http(url:String,body:RequestBody?=null,headers:Map<String,String> = emptyMap(),
         method:String=if(body==null)"GET" else "POST",engine:OkHttpClient=client):Reply {
    val request=Request.Builder().url(url).method(method,body).apply{headers.forEach{(k,v)->header(k,v)}}.build()
    engine.newCall(request).execute().use{
        val data=it.peekBody(12_000_001)
        ensure(data.contentLength()<=12_000_000,"服务响应过大")
        return Reply(request.url(),it.code(),data.string(),it.header("Location").orEmpty())
    }
}
fun bytes(url:String,headers:Map<String,String> = emptyMap()):ByteArray {
    val request=Request.Builder().url(url).apply{headers.forEach{(k,v)->header(k,v)}}.build()
    client.newCall(request).execute().use{
        ensure(it.isSuccessful,"图片加载失败")
        val data=it.peekBody(10_485_761)
        ensure(data.contentLength()<=10_485_760,"图片超过 10 MB")
        return data.bytes()
    }
}
fun stamp(value:String):Long? {
    val raw=value.trim().replace('/','-').replace(' ','T')
    if(raw.matches(Regex("\\d{13}")))return raw.toLong().takeIf{it>0}
    val v=Regex("""^(\d{4})-(\d{1,2})-(\d{1,2})T(\d{1,2}):""").replace(raw){
        val(y,m,d,h)=it.destructured
        "$y-"+m.padStart(2,'0')+"-"+d.padStart(2,'0')+"T"+h.padStart(2,'0')+":"
    }
    return runCatching{OffsetDateTime.parse(v).toInstant().toEpochMilli()}.getOrNull()
        ?:runCatching{LocalDateTime.parse(v).atZone(zone).toInstant().toEpochMilli()}.getOrNull()
        ?:runCatching{LocalDate.parse(v,DateTimeFormatter.ofPattern("uuuu-M-d").withResolverStyle(java.time.format.ResolverStyle.STRICT)).atStartOfDay(zone).toInstant().toEpochMilli()}.getOrNull()
}
data class Term(val code:String,val first:LocalDate,val last:LocalDate){
    fun contains(ms:Long)=Instant.ofEpochMilli(ms).atZone(zone).toLocalDate() in first..last
    val monday:LocalDate get()=first.with(DayOfWeek.MONDAY)
}
private var savedTerm:Term?=null
private var termTime=0L
@Synchronized fun calendar():Term {
    savedTerm?.let{if(fresh(termTime,30*minuteMs)&&it.contains(System.currentTimeMillis()))return it}
    val data=http("$JW/xiaoliData.php").json()
    val key=data.s("current")
    ensure(data.optInt("code",-1)==0&&key.matches(Regex("\\d{4}[123]")),"校历暂不可用")
    val term=data.getJSONObject("xqData").getJSONObject(key)
    fun day(v:String)=Instant.ofEpochMilli(stamp(v)?:throw Notice("校历日期无效")).atZone(zone).toLocalDate()
    return Term(key.take(4)+"0"+key.last(),day(term.s("firstDay")),day(term.s("holidayEnd","endDay"))).also{
        savedTerm=it;termTime=System.currentTimeMillis()
    }
}
const val LMS="http://lms.tc.cqupt.edu.cn"
const val JW="https://jwzx.cqupt.edu.cn"
const val CAS="https://ids.cqupt.edu.cn/authserver/login"
class Jar:CookieJar{
    private val all=mutableMapOf<String,MutableList<Cookie>>()
    @Synchronized override fun saveFromResponse(url:HttpUrl,cookies:List<Cookie>){
        val host=all.getOrPut(url.host()){mutableListOf()}
        for(c in cookies){host.removeAll{it.name()==c.name()&&it.path()==c.path()};host.add(c)}
    }
    @Synchronized override fun loadForRequest(url:HttpUrl)=all[url.host()].orEmpty().filter{it.matches(url)&&it.expiresAt()>System.currentTimeMillis()}
}
class School(private val vault:Vault){
    internal val library by lazy{Library(this)}
    private val connected=LoginOnce<String>()
    @Volatile private var invalid=false
    @Volatile private var casAttempted=false
    private val jar=Jar()
    val engine=client.newBuilder().cookieJar(jar).build()
    init{credentials()}
    private fun credentials():J{
        val creds=vault.get("school")
        ensure(!invalid,"校园账号已变更，请重新加载。")
        ensure(creds.s("account").isNotEmpty()&&creds.s("secret").isNotEmpty(),"请在个人页填写重邮统一认证账号和密码。")
        return creds
    }
    fun invalidate(){invalid=true;connected.pause()}
    fun pauseLms(){connected.pause()}
    internal fun requireCurrent(){ensure(!invalid,"校园账号已变更，请重新加载。")}
    private fun isCas(url:HttpUrl)=url.isHttps()&&url.port()==443&&url.host()=="ids.cqupt.edu.cn"&&url.encodedPath()=="/authserver/login"
    private fun login(page:Reply):Reply {
        ensure(isCas(page.url))
        ensure(!casAttempted,"校园认证需要重新验证，请在个人页重新登录。")
        casAttempted=true
        val creds=credentials()
        val form=Jsoup.parse(page.ok()).selectFirst("form#pwdFromId")?:throw Notice("未获取到统一认证表单，请稍后重试。")
        val target=page.url.resolve(form.attr("action"))?:page.url
        ensure(isCas(target)&&form.attr("method").equals("post",true))
        val salt=form.selectFirst("#pwdEncryptSalt")?.attr("value")?.trim().orEmpty()
        val fields=form.select("input[type=hidden][name]:not([disabled])").associate{it.attr("name") to it.attr("value")}
        ensure(!fields["execution"].isNullOrEmpty()&&salt.length in listOf(16,24,32))
        val random=SecureRandom()
        fun noise(n:Int)=ByteArray(n){(65+random.nextInt(26)).toByte()}
        val cipher=Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE,SecretKeySpec(salt.toByteArray(),"AES"),IvParameterSpec(noise(16)))
        val encrypted=Base64.getEncoder().encodeToString(cipher.doFinal(noise(64)+creds.getString("secret").toByteArray()))
        val body=FormBody.Builder().apply{
            for((k,v) in fields)if(k!="username"&&k!="password")add(k,v)
            add("username",creds.s("account"));add("password",encrypted)
        }.build()
        val reply=http((if(target.query()==null)page.url else target).toString(),body,
            mapOf("Origin" to "https://ids.cqupt.edu.cn","Referer" to page.url.toString()),engine=engine)
        ensure(reply.code in 301..303&&reply.location.isNotEmpty(),"校园认证失败，请核对账号密码或在学校页面完成验证。")
        return reply
    }
    @Synchronized fun ticket(service:String):String {
        requireCurrent()
        val page=http("$CAS?service=${enc(service)}",engine=engine)
        val result=if(page.code==200)login(page) else page
        val location=result.location.replaceFirst("http://zw.cqupt.edu.cn/","https://zw.cqupt.edu.cn/")
        val prefix=service.replaceFirst("http://zw.cqupt.edu.cn/","https://zw.cqupt.edu.cn/")+(if('?' in service)"&" else "?")+"ticket="
        ensure(location.startsWith(prefix)&&location.removePrefix(prefix).matches(Regex("[a-zA-Z0-9._~-]{1,512}")),"未取得校园服务票据，请重新登录。")
        requireCurrent()
        return location
    }
    @Synchronized fun read(initial:String):String {
        var url=HttpUrl.get(initial)
        var submitted=false
        repeat(12){
            requireCurrent()
            if(url.host()=="jwzx.cqupt.edu.cn")url=url.newBuilder().scheme("https").port(443).build()
            val lms=url.host() in setOf("lms.tc.cqupt.edu.cn","identity.tc.cqupt.edu.cn")
            ensure(isCas(url)||url.host()=="jwzx.cqupt.edu.cn"||lms&&url.port()==HttpUrl.defaultPort(url.scheme()))
            var r=http(url.toString(),engine=engine)
            if(isCas(url)&&r.code==200){
                ensure(!submitted,"校园认证已过期，请刷新。")
                submitted=true;r=login(r)
            }
            if(r.code==403||"rump_frontend/access_forbidden" in r.location||"您是在校外访问本网站" in r.text)throw Notice("请连接校园网后重新同步。")
            requireCurrent()
            if(r.code !in 300..399)return r.ok()
            url=r.url.resolve(r.location)?:throw Notice("校园服务跳转异常")
        }
        throw Notice("校园认证跳转次数过多")
    }
    fun lms(path:String,body:J?=null):Reply {
        val url=LMS+"/api/"+path
        return lmsRequest(url,body,if(body==null)"GET" else "POST")
    }
    fun checkInRequest(path:String,body:J?=null):Reply {
        ensure(path=="profile"||path==currentRollcalls||
            path.matches(Regex("rollcall/[1-9][0-9]*/answer(_(number|qr)_rollcall)?")))
        ensure((body!=null)==path.startsWith("rollcall/"))
        return lmsRequest("https://lms.tc.cqupt.edu.cn/api/"+path,body,if(body==null)"GET" else "PUT")
    }
    private fun lmsRequest(url:String,body:J?,method:String):Reply {
        requireCurrent()
        ensure(!connected.isPaused(),"学在重邮登录已暂停，请在个人页重新登录。")
        val headers=mutableMapOf("Accept" to "application/json","X-Requested-With" to "XMLHttpRequest")
        jar.loadForRequest(HttpUrl.get(url)).find{it.name()=="session"}?.value()?.let{
            headers["X-SESSION-ID"]=it;headers["SESSION"]=it
        }
        val r=http(url,body?.body(),headers,method,engine)
        val response=if(body==null&&url.startsWith("http:")&&r.location==url.replace("http:","https:"))
            http(r.location,null,headers,engine=engine) else r
        requireCurrent()
        if(response.requiresNewLogin()){
            connected.pause()
            throw Notice("学在重邮需要重新验证，请在个人页重新登录。")
        }
        return response
    }
    fun connect():String=connected.get{
        requireCurrent()
        read("$LMS/login")
        val data=lms("profile").json()
        (data.optJSONObject("profile")?:data).id()
    }
}

fun Reply.requiresNewLogin()=code==401||code==429||
    (code in 300..399&&listOf("/login","/authserver/","identity.tc.cqupt.edu.cn").any{it in location})||
    (text.trimStart().startsWith("<")&&("authserver" in text||"统一身份认证" in text))

package cn.cqupt.apptong

import android.app.Activity
import android.content.*
import android.net.Uri
import android.os.Bundle
import android.security.keystore.*
import android.webkit.*
import android.widget.*
import java.security.KeyStore
import java.util.Base64
import javax.crypto.*
import javax.crypto.spec.GCMParameterSpec

class Vault(context:Context){
    private val prefs=context.getSharedPreferences("private-v2",0)
    private val key by lazy {
        val store=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
        store.getKey("app-v2",null) as? SecretKey ?: KeyGenerator.getInstance("AES","AndroidKeyStore").apply{
            init(KeyGenParameterSpec.Builder("app-v2",KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes("GCM").setEncryptionPaddings("NoPadding").build())
        }.generateKey()
    }
    fun get(id:String):J {
        val str=prefs.getString(id,null)?:return J()
        val data=Base64.getDecoder().decode(str)
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE,key,GCMParameterSpec(128,data,0,12))
        cipher.updateAAD(id.toByteArray())
        return J(String(cipher.doFinal(data,12,data.size-12),Charsets.UTF_8))
    }
    fun save(id:String,value:J?){
        if(value==null){prefs.edit().remove(id).apply();return}
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE,key)
        cipher.updateAAD(id.toByteArray())
        val data=cipher.iv+cipher.doFinal(value.toString().toByteArray())
        prefs.edit().putString(id,Base64.getEncoder().encodeToString(data)).apply()
    }
}
fun MainActivity.profile(){
    page("个人",true)
    section("账号与登录")
    for((id,name) in mapOf("school" to "重邮统一身份认证","cx" to "学习通","power" to "小源电")){
        val account=vault.get(id)
        val status=if(account.has("secret"))account.s("remark").ifBlank{"已加密保存"}+"  ·  "+account.s("account").takeLast(4) else "未填写"
        card(name,if(id=="cx"&&cxUser().isNotEmpty())"官方会话已登录" else status){go{editAccount(id,name)}}
    }
    card("雨课堂","${vault.get("rain").rows("accounts").size} 个账号  ·  微信扫码登录"){go{rainAccounts()}}
    val cardId=vault.lastCardAccount()
    val cardStatus=when{
        sessions.card.current()!=null->"已登录"
        cardId.isNotBlank()->"已记住卡号"
        else->"登录后查看余额与用水订单"
    }
    card("一卡通登录",cardStatus+if(cardId.isBlank())"" else "  ·  尾号 "+cardId.takeLast(4)){go{cardLogin(fromProfile=true)}}
    section("偏好设置")
    card("AI 大模型","模型选择、连接测试与备用密钥"){go{aiSettings()}}
    note("凭据使用 Android 密钥库加密保存在本机。更换设备后请重新登录。")
    note("重邮APP通   2.0")
}
fun MainActivity.editAccount(id:String,name:String){
    page(name,true)
    val old=vault.get(id)
    if(id=="cx"){
        card(if(cxUser().isEmpty())"登录学习通" else "已登录  ·  切换账号","通过官方页面建立作业和考勤会话，返回后刷新。",purple){web(CX_LOGIN)}
        section("本机保存")
    }
    val user=if(id!="power")field(if(id=="cx")"手机号或超星号" else "学号或工号",old.s("account")) else null
    val pass=field(if(id=="power")"Bearer 令牌" else "密码",old.optString("secret"),true)
    val remark=if(id=="school")field("本机备注（选填）",old.s("remark")) else null
    body.btn("保存",true){
        val u=user?.text?.toString()?.trim().orEmpty()
        var p=pass.text.toString()
        if(id=="power")p=p.trim().replace(Regex("(?i)^Bearer\\s+"),"")
        if(user!=null&&u.isBlank()||p.isBlank()||id=="power"&&!p.matches(Regex("[!-~]+")))toast("请填写有效的登录信息")
        else {
            val account=j("account" to u,"secret" to p)
            if(id=="school"){
                account.put("remark",remark?.text?.toString()?.trim()?.take(24))
            }
            vault.save(id,account)
            if(id=="school"&&(old.s("account")!=u||old.optString("secret")!=p)){
                sessions.tasks.clear(schoolName)
                vault.save("school-history-v1",null)
                vault.save("sport-summary",null)
                attendanceSession.clear();attendanceWatch.accountChanged()
            }
            toast("已加密保存");onBackPressed()
        }
    }
    body.btn("显示或隐藏"){
        pass.transformationMethod=if(pass.transformationMethod==null)android.text.method.PasswordTransformationMethod.getInstance() else null
        pass.setSelection(pass.length())
    }
    if(id=="school"&&old.has("secret"))body.btn("重新登录学在重邮"){
        if(user?.text?.toString()?.trim()!=old.s("account")||pass.text.toString()!=old.optString("secret"))
            return@btn toast("账号或密码已修改，请先保存")
        attendanceSession.clear()
        load("正在验证校园账号…",true,{attendanceSession.login()}){
            attendanceWatch.accountChanged()
            toast("已重新登录学在重邮")
            onBackPressed()
        }
    }
    if(old.has("secret"))body.btn("删除本机凭据"){
        confirm("删除 $name 保存的信息？","删除"){
            if(id=="school")vault.save(academicKey(old.s("account")),null)
            vault.save(id,null)
            if(id=="school"){
                sessions.tasks.clear(schoolName);vault.save("school-history-v1",null)
                vault.save("sport-summary",null)
                attendanceSession.clear();attendanceWatch.accountChanged()
            }
            onBackPressed()
        }
    }
}
fun MainActivity.web(url:String){
    startActivity(Intent(this,OfficialPage::class.java).setData(Uri.parse(url)))
}
class OfficialPage:Activity(){
    private lateinit var browser:WebView
    private var result:ValueCallback<Array<Uri>>?=null
    override fun onCreate(state:Bundle?){
        super.onCreate(state)
        val layout=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;fitsSystemWindows=true}
        layout.addView(Button(this).apply{text="关闭官方页面";setOnClickListener{finish()}})
        browser=WebView(this).apply{
            settings.javaScriptEnabled=true;settings.domStorageEnabled=true
            settings.allowFileAccess=false;settings.allowContentAccess=false
            webViewClient=object:WebViewClient(){
                override fun shouldOverrideUrlLoading(view:WebView,r:WebResourceRequest)=r.url.scheme!="https" && !(r.url.scheme=="http"&&r.url.host=="lms.tc.cqupt.edu.cn")
            }
            webChromeClient=object:WebChromeClient(){
                override fun onShowFileChooser(view:WebView,cb:ValueCallback<Array<Uri>>,params:FileChooserParams):Boolean{
                    result?.onReceiveValue(null);result=cb
                    startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE),18)
                    return true
                }
            }
        }
        layout.addView(browser,LinearLayout.LayoutParams(-1,0,1f));setContentView(layout)
        browser.loadUrl(intent.dataString!!)
    }
    override fun onActivityResult(request:Int,code:Int,data:Intent?){
        if(request==18){result?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(code,data));result=null}
    }
    override fun onBackPressed(){if(browser.canGoBack())browser.goBack() else finish()}
    override fun onDestroy(){result?.onReceiveValue(null);CookieManager.getInstance().flush();browser.destroy();super.onDestroy()}
}

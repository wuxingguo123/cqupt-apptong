package cn.cqupt.apptong

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import java.io.IOException
import java.net.SocketTimeoutException

enum class CheckProblem(val hint:String){
    LOGIN("登录已失效，请在个人页核对账号并重新登录。"),
    DENIED("平台拒绝了请求，请在官方客户端核对。"),
    EXPIRED("签到已结束或签到码已过期，请刷新。"),
    TIMEOUT("连接超时，请检查网络。"),
    NETWORK("网络连接失败，请检查校园网络。"),
    SERVER("平台服务暂时不可用。"),
    FORMAT("平台返回了无法识别的内容。"),
    QR("未识别到本次活动的课堂二维码，请重新扫码。"),
    CAMERA("相机不可用，请检查相机权限。"),
    LOCATION("未取得有效的本机位置。"),
    PARTIAL("本次同步不完整，部分记录可能缺失。"),
    UNKNOWN("未能确认签到结果，请先在平台核对，避免重复提交。")
}

class CheckError(val problem:CheckProblem):Exception(problem.hint)

fun Throwable.checkProblem()=when(this){
    is CheckError->problem
    is SocketTimeoutException->CheckProblem.TIMEOUT
    is IOException->CheckProblem.NETWORK
    is Notice->if(listOf("登录","认证","账号").any{message.orEmpty().contains(it)})CheckProblem.LOGIN else CheckProblem.PARTIAL
    else->CheckProblem.FORMAT
}

fun Reply.attendanceJson():J{
    val issue=when{
        code==401||code in 300..399||text.trimStart().startsWith("<")&&
            ("登录" in text||"authserver" in text)->CheckProblem.LOGIN
        code==403->CheckProblem.DENIED
        code==410->CheckProblem.EXPIRED
        code in 500..599->CheckProblem.SERVER
        code !in 200..299->CheckProblem.DENIED
        else->null
    }
    if(issue!=null)throw CheckError(issue)
    return runCatching{J(text)}.getOrElse{throw CheckError(CheckProblem.FORMAT)}
}

// All LMS screens share one connection. Only a user action replaces its owner.
class AttendanceSession(private val vault:Vault){
    class Login(val school:School,val uid:String)
    @Volatile private var current:School?=null
    @Synchronized fun clear(){
        current?.invalidate()
        current=null
    }
    fun pauseLogin(){current?.pauseLms()}
    @Synchronized fun school():School{
        return current?:School(vault).also{current=it}
    }
    fun login():Login{
        val client=school()
        val user=client.connect()
        ensure(current===client,"校园账号已变更，请重新加载。")
        return Login(client,user)
    }
    fun live(login:Login=login()):List<CheckIn>{
        try{
            val rows=login.school.checkInRequest(currentRollcalls).attendanceJson().getJSONArray("rollcalls").objects()
            return rows.mapNotNull{row->
                schoolCheck(row)?.copy(schoolUser=login.uid.takeIf{row.s("rollcall_id","id").isNotEmpty()})
            }
        }catch(e:Exception){
            if(e is CheckError&&e.problem==CheckProblem.LOGIN)login.school.pauseLms()
            throw e
        }
    }
}

// Only fixed labels and timestamps can reach the diagnostic history or clipboard.
enum class CheckStep(val label:String){
    SCHOOL("学在重邮同步"),CX("学习通同步"),SCAN("课堂扫码"),POSITION("定位"),SEND("本人签到"),PAGE("官方页面")
}

fun checkLog(previous:String,step:CheckStep,issue:CheckProblem,now:Long):String{
    val line="${display(now)}  ${step.label} · ${issue.hint}"
    return (sequenceOf(line)+previous.lineSequence()).filter{it.isNotEmpty()}.distinct().take(10).joinToString("\n")
}

internal val MainActivity.checkPrefs get()=getSharedPreferences("attendance-options",0)
fun MainActivity.recordCheckProblem(step:CheckStep,issue:CheckProblem){
    val prefs=checkPrefs
    prefs.edit().putString("issues",checkLog(prefs.getString("issues","").orEmpty(),step,issue,System.currentTimeMillis())).apply()
}

fun MainActivity.showCheckLog(){
    val entries=checkPrefs.getString("issues","").orEmpty()
    val dialog=AlertDialog.Builder(this).setTitle("考勤诊断").setPositiveButton("关闭",null)
        .setMessage(if(entries.isBlank())"暂无异常记录" else entries.replace("\n","\n\n"))
    if(entries.isNotBlank()){
        dialog.setNeutralButton("复制"){_,_->
            getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("考勤诊断",entries))
            toast("已复制脱敏记录")
        }
        dialog.setNegativeButton("清空"){_,_->checkPrefs.edit().remove("issues").apply()}
    }
    dialog.show()
}

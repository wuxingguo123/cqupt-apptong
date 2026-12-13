package cn.cqupt.apptong

import okhttp3.HttpUrl

// QR content is parsed locally. The scanned URL is never requested.
fun classroomQrData(text:String,id:String):String?{
    if(text.length !in 1..4096||text.any{it.isISOControl()||it=='\\'})return null
    val url=HttpUrl.parse(text)?:return null
    if(url.host() !in setOf("mobile.tc.cqupt.edu.cn","lms.tc.cqupt.edu.cn")||
        url.port()!=HttpUrl.defaultPort(url.scheme())||url.encodedPath()!="/j"||
        url.username().isNotEmpty()||url.password().isNotEmpty()||url.fragment()!=null)return null
    if(url.queryParameterValues("rollcallId").singleOrNull()!=id)return null
    return url.queryParameterValues("data").singleOrNull()?.takeIf{it.isNotBlank()&&it.none(Char::isISOControl)}
}

fun CheckIn.supportsSchoolAnswer()=platform==schoolName&&!schoolUser.isNullOrBlank()&&
    method in setOf("数字","二维码","雷达")

enum class SignResult(val issue:CheckProblem?=null){
    CONFIRMED,ALREADY_SIGNED,UNCONFIRMED(CheckProblem.UNKNOWN),
    REFUSED(CheckProblem.DENIED),EXPIRED(CheckProblem.EXPIRED),LOGIN_REQUIRED(CheckProblem.LOGIN)
}

fun submitPersonalCheckIn(item:CheckIn,input:String,device:String,
                          request:(String,J?)->J)=submitPersonalCheckIn(item,input,device,null,request)

internal fun submitPersonalCheckIn(item:CheckIn,input:String,device:String,position:RadarPosition?,
                                  request:(String,J?)->J):SignResult{
    ensure(item.supportsSchoolAnswer()&&item.actionable(System.currentTimeMillis()),"本次签到已不可用，请刷新。")
    ensure(device.isNotBlank(),"未取得本机设备标识，请在畅课中完成。")
    ensure((item.method=="雷达")== (position!=null),"请先获取当前设备位置。")
    val data=when(item.method){
        "数字"->{
            ensure(input.matches(Regex("[0-9]{4}")),"请输入老师展示的四位签到码。")
            j("numberCode" to input)
        }
        "二维码"->j("data" to (classroomQrData(input,item.id)?:throw Notice("二维码与当前签到不符。")))
        "雷达"->{ensure(input.isEmpty());null}
        else->throw Notice("请使用官方客户端完成签到。")
    }
    val profile=request("profile",null)
    ensure((profile.optJSONObject("profile")?:profile).s("id")==item.schoolUser,"校园账号已变更，请重新加载。")
    fun current():CheckIn?{
        val rows=request(currentRollcalls,null).getJSONArray("rollcalls").objects()
        val row=rows.singleOrNull{it.s("rollcall_id","id")==item.id}?:return null
        return schoolCheck(row)?.takeIf{it.course==item.course&&it.method==item.method&&
            (item.courseId.isEmpty()||it.courseId==item.courseId)}
    }
    val fresh=current()?:throw Notice("签到已结束或状态已变化，请刷新核对。")
    if(fresh.state in setOf("已签到","迟到","早退","迟到且早退"))return SignResult.ALREADY_SIGNED
    val now=System.currentTimeMillis()
    ensure(fresh.actionable(now)&&item.actionable(now),"当前签到不可提交，请刷新。")
    val path=when(item.method){
        "数字"->"answer_number_rollcall"
        "二维码"->"answer_qr_rollcall"
        else->"answer"
    }
    val body=(position?.answer()?:requireNotNull(data)).put("deviceId",device)
    // Exactly one write. If the reply is lost, only re-read the student's status.
    val sent=runCatching{request("rollcall/${item.id}/$path",body)}
    val status=runCatching{current()}.getOrNull()
    if(status?.state in setOf("已签到","迟到","早退","迟到且早退"))return SignResult.CONFIRMED
    when((sent.exceptionOrNull() as? CheckError)?.problem){
        CheckProblem.LOGIN->return SignResult.LOGIN_REQUIRED
        CheckProblem.DENIED->return SignResult.REFUSED
        CheckProblem.EXPIRED->return SignResult.EXPIRED
        else->Unit
    }
    val response=sent.getOrNull()?:return SignResult.UNCONFIRMED
    if(response.s("rollcall_id") !in setOf("",item.id))return SignResult.UNCONFIRMED
    if(response.s("error_code") !in setOf("","0")||response.opt("success")==false)return SignResult.REFUSED
    if(status==null&&response.s("student_status","status") in setOf("on_call","on_call_fine"))return SignResult.CONFIRMED
    return SignResult.UNCONFIRMED
}

fun MainActivity.sendPersonalCheckIn(item:CheckIn,input:String,position:RadarPosition?=null){
    val device=android.provider.Settings.Secure.getString(contentResolver,android.provider.Settings.Secure.ANDROID_ID).orEmpty()
    load("正在提交并核对签到…",true,{
        runCatching{
            val login=attendanceSession.login()
            ensure(login.uid==item.schoolUser,"校园账号已变更，请重新加载。")
            submitPersonalCheckIn(item,input,device,position){path,body->
                login.school.checkInRequest(path,body).attendanceJson()
            }
        }
    }){attempt->
        val failure=attempt.exceptionOrNull()
        if(failure!=null){
            val issue=failure.checkProblem()
            if(issue==CheckProblem.LOGIN)attendanceSession.pauseLogin()
            recordCheckProblem(CheckStep.SEND,issue)
            throw Notice(if(failure is Notice)failure.hint() else issue.hint)
        }
        when(val result=attempt.getOrThrow()){
            SignResult.CONFIRMED->toast("学校已确认签到")
            SignResult.ALREADY_SIGNED->toast("已签到，无需再次提交")
            else->{
                val issue=result.issue!!
                recordCheckProblem(CheckStep.SEND,issue)
                if(issue==CheckProblem.LOGIN)attendanceSession.pauseLogin()
                confirm(issue.hint,"知道了"){}
            }
        }
        reload()
    }
}

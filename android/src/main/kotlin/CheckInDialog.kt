package cn.cqupt.apptong

import android.Manifest.permission.*
import android.app.AlertDialog
import android.app.Dialog
import android.content.pm.PackageManager
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.webkit.*
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import okhttp3.HttpUrl

private fun portalHost(platform:String)=when(platform){
    schoolName->"lms.tc.cqupt.edu.cn"
    cxName->"mobilelearn.chaoxing.com"
    else->null
}

fun allowedCheckInNavigation(platform:String,raw:String):Boolean{
    val url=HttpUrl.parse(raw)?:return false
    if(!url.isHttps()||url.port()!=443||url.username().isNotEmpty()||url.password().isNotEmpty())return false
    if(url.host()==portalHost(platform))return true
    return when(platform){
        schoolName->(url.host()=="ids.cqupt.edu.cn"&&url.encodedPath().startsWith("/authserver/"))||
            url.host()=="identity.tc.cqupt.edu.cn"
        cxName->url.host() in setOf("passport2.chaoxing.com","passport2-api.chaoxing.com","sso.chaoxing.com")
        else->false
    }
}

// Accept only student-facing pages supplied by the current activity or the classroom QR.
// No construction of submission endpoints or copying credentials between clients.
fun verifiedCheckInPage(platform:String,id:String,raw:String):String?{
    val host=portalHost(platform)?:return null
    if(!id.matches(Regex("[1-9][0-9]*"))||raw.length !in 1..4096||raw.any{it.isWhitespace()||it=='\\'})return null
    val url=HttpUrl.parse(if(raw.startsWith("/")&&!raw.startsWith("//"))"https://$host$raw" else raw)?:return null
    if(!url.isHttps()||url.host()!=host||url.port()!=443||url.username().isNotEmpty()||url.password().isNotEmpty())return null
    val path=url.encodedPath()
    val fragment=url.fragment().orEmpty()
    val names=if(platform==schoolName)setOf("rollcall_id","rollcallid","id") else setOf("activeid","activeprimaryid","activityid","id")
    val ids=url.queryParameterNames().filter{it.lowercase() in names}.flatMap{url.queryParameterValues(it)}
    if(ids.any{it!=id})return null
    val page=when(platform){
        schoolName->{
            val route=Regex("/course/[1-9][0-9]*/(number|radar|qr|qrcode|self-registration)-rollcall/$id/answer/?")
            route.matches(path)||(path in setOf("/","/mobile/","/m/")&&route.matches(fragment))
        }
        cxName->ids.isNotEmpty()&&path in setOf("/newsign/preSign","/widget/sign/e","/sign/preSign","/widget/sign/preSign")
        else->false
    }
    return if(page)url.toString() else null
}

fun attendanceLink(platform:String,id:String,vararg objects:J):String?{
    for(obj in objects)for(field in listOf("signUrl","sign_url","webUrl","web_url","activityUrl","activity_url","url")){
        verifiedCheckInPage(platform,id,obj.s(field))?.let{return it}
    }
    return null
}

fun MainActivity.openCheckIn(item:CheckIn){
    if(attendanceDialog!=null)return
    if(!item.actionable(System.currentTimeMillis())){toast("签到状态已变化，请刷新");reload();return}
    attendanceDialog=CheckInDialog(this,item).also{it.show()}
}

class CheckInDialog(private val activity:MainActivity,private val item:CheckIn){
    private val screen=activity.epoch
    private val dialog=Dialog(activity)
    private val panel=LinearLayout(activity).apply{orientation=LinearLayout.VERTICAL}
    private val area=LinearLayout(activity).apply{orientation=LinearLayout.VERTICAL}
    private val app=if(item.platform==cxName)"学习通" else "畅课"
    private val host=portalHost(item.platform)
    private var web:WebView?=null
    private var scanner:ClassroomScanner?=null
    private var locating:RadarPosition.Request?=null
    private var hasPosition=false
    private var onResumePermission:(()->Unit)?=null
    private val entry=item.pageUrl?.let{verifiedCheckInPage(item.platform,item.id,it)}
    private var permission:Pair<Int,()->Unit>?=null
    private var prompt:AlertDialog?=null
    private var refresh=false
    private var paused=false
    private val valid get()=dialog.isShowing&&screen==activity.epoch&&!activity.isFinishing

    fun show()=with(activity){
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        panel.background=rect(white,21)
        panel.pad(16)
        panel.label(item.course,18,ink,true)
        val identity=if(item.platform==schoolName)vault.get("school").let{account->
            listOf(account.s("remark"),account.s("account").takeLast(4)).filter{it.isNotBlank()}.joinToString(" ")
        } else ""
        panel.label(listOf(item.platform,item.method,identity).filter{it.isNotBlank()}.joinToString(" · "),13,muted,gap=5)
        val detail=listOf(item.teacher,item.room,item.time?.let{display(it).drop(5)}.orEmpty()).filter{it.isNotBlank()}
        if(detail.isNotEmpty())panel.label(detail.joinToString(" · "),13,muted,gap=5)
        val deadline=item.endsAt
        if(deadline!=null){
            val countdown=panel.label("",13,purple,true,gap=5)
            fun tick(){
                if(!valid)return
                val now=System.currentTimeMillis()
                countdown.text=remainingCheckTime(deadline,now)
                if(now>=deadline){
                    reset()
                    countdown.setTextColor(coral)
                    message("请刷新考勤记录核对结果。")
                }else countdown.postDelayed({tick()},minOf(1000,deadline-now))
            }
            countdown.post{tick()}
        }
        panel.put(area,12)
        panel.box(true,8).apply{
            btn("打开$app",weight=1){launchApp()}
            btn("刷新状态",weight=1){refresh=true;close()}
        }
        dialog.setContentView(ScrollView(activity).apply{addView(panel)})
        dialog.setOnDismissListener{
            reset()
            if(attendanceDialog===this@CheckInDialog)attendanceDialog=null
            if(refresh&&epoch==screen&&!isFinishing&&!isDestroyed)reload()
        }
        dialog.show()
        dialog.window?.apply{
            setBackgroundDrawableResource(android.R.color.transparent)
            setLayout((resources.displayMetrics.widthPixels*.95).toInt(),-2)
            setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        when{
            item.supportsSchoolAnswer()&&item.method=="数字"->pinForm()
            item.supportsSchoolAnswer()&&item.method=="雷达"->radarForm()
            item.method=="二维码"&&(item.supportsSchoolAnswer()||entry==null)->{
                message("请扫描老师展示的课堂二维码。")
                area.btn("扫码签到",true){startScanner()}
                webOption()
            }
            entry!=null->openPanel(entry)
            else->message("本次活动未提供页内签到链接，请在${app}完成签到。返回后会自动刷新。")
        }
    }

    private fun message(text:String):TextView=with(activity){
        area.label(text,14,muted,gap=6).apply{setLineSpacing(dp(4).toFloat(),1f)}
    }
    private fun webOption(){
        if(entry!=null)with(activity){area.btn("使用官方签到页"){openPanel(entry)}}
    }
    private fun radarForm(note:String="仅在此页面获取一次设备位置。确认后才会将位置和设备标识提交给学在重邮。"):Unit=with(activity){
        reset()
        message(note)
        area.btn("获取当前位置",true){
            if(!valid||!item.actionable(System.currentTimeMillis()))return@btn toast("活动已变化，请刷新。")
            request(74,arrayOf(ACCESS_COARSE_LOCATION,ACCESS_FINE_LOCATION)){allowed->
                if(!valid||!item.actionable(System.currentTimeMillis()))return@request
                if(!allowed||!granted(ACCESS_FINE_LOCATION)){
                    recordCheckProblem(CheckStep.POSITION,CheckProblem.LOCATION)
                    radarForm("需要精确位置权限。请在系统设置中允许，或打开畅课。")
                    return@request
                }
                locate()
            }
        }
        webOption()
    }
    private fun locate():Unit=with(activity){
        reset()
        message("正在获取当前位置，最长等候 20 秒…")
        area.btn("取消定位"){radarForm()}
        val task=RadarPosition.Request(activity){position,problem->
            if(!valid||paused||!item.actionable(System.currentTimeMillis()))return@Request
            locating=null
            if(position==null){
                recordCheckProblem(CheckStep.POSITION,CheckProblem.LOCATION)
                radarForm(problem)
            }else{
                reset()
                hasPosition=true
                message("已定位 · ${display(position.time).takeLast(5)} · 精度约 ${position.accuracy} 米").setTextColor(teal)
                message("请在现场确认。将提交本次设备位置和设备标识，位置 30 秒内有效。")
                area.btn("确认本人签到",true){
                    if(!valid||paused||!item.actionable(System.currentTimeMillis()))return@btn toast("请刷新签到状态。")
                    if(!position.fresh()||!granted(ACCESS_FINE_LOCATION)){
                        radarForm("位置或权限已失效，请重新定位。")
                        return@btn
                    }
                    refresh=false
                    close()
                    sendPersonalCheckIn(item,"",position)
                }
                area.btn("重新定位"){locate()}
            }
        }
        locating=task
        task.start()
    }
    private fun pinForm()=with(activity){
        val code=area.put(EditText(activity).apply{
            inputType=InputType.TYPE_CLASS_NUMBER
            filters=arrayOf(InputFilter.LengthFilter(4))
            isSingleLine=true
            isSaveEnabled=false
            gravity=Gravity.CENTER
            hint="四位签到码"
            textSize=20f
            setTextColor(ink)
            setHintTextColor(muted)
            background=rect(paper,14)
            pad(12)
        },6)
        submitButton{code.text.toString()}
        webOption()
    }
    private fun submitButton(answer:()->String){
        message("确认后将签到码和本应用的设备标识提交给学在重邮。")
        with(activity){
            area.btn("确认本人签到",true){
                val input=answer()
                if(item.method=="数字"&&!input.matches(Regex("[0-9]{4}")))return@btn toast("请输入四位签到码")
                if(!valid||!item.actionable(System.currentTimeMillis()))return@btn toast("签到已过期，请刷新")
                refresh=false
                close()
                sendPersonalCheckIn(item,input)
            }
        }
    }
    private fun reset(){
        permission=null
        onResumePermission=null
        locating?.cancel();locating=null;hasPosition=false
        prompt?.dismiss();prompt=null
        scanner?.stop();scanner=null
        area.removeAllViews()
        web?.apply{stopLoading();webChromeClient=null;destroy()}
        web=null
    }
    fun close(){dialog.dismiss()}
    fun pause(){
        paused=true;scanner?.stop();web?.onPause()
        if(locating!=null||hasPosition)radarForm("已暂停定位并清除本次位置，请重新获取。")
    }
    fun resume(){
        paused=false
        scanner?.start();web?.onResume()
        val callback=onResumePermission
        onResumePermission=null
        if(valid)callback?.invoke()
    }
    private fun launchApp(){
        val name=if(item.platform==cxName)"com.chaoxing.mobile" else "com.wisdomgarden.trpc"
        val intent=activity.packageManager.getLaunchIntentForPackage(name)
        if(intent==null){activity.toast("本机未找到$app，请使用学校指定的客户端");return}
        try{
            activity.startActivity(intent)
            activity.refreshAttendanceOnReturn=true
            refresh=false
            close()
        }catch(_:Exception){activity.toast("无法打开$app")}
    }
    private fun granted(name:String)=activity.checkSelfPermission(name)==PackageManager.PERMISSION_GRANTED
    private fun request(code:Int,names:Array<String>,done:(Boolean)->Unit){
        if(!valid||permission!=null){done(false);return}
        if(if(code==74)granted(ACCESS_FINE_LOCATION) else names.any(::granted)){done(true);return}
        permission=code to {done(valid&&names.any(::granted))}
        activity.requestPermissions(names,code)
    }
    fun permissionResult(code:Int){
        val pending=permission?:return
        if(code!=pending.first)return
        permission=null
        if(paused)onResumePermission=pending.second else pending.second()
    }
    private fun startScanner(){
        if(!item.actionable(System.currentTimeMillis())){refresh=true;close();return}
        request(71,arrayOf(CAMERA)){allowed->
            if(!allowed){
                if(valid){activity.recordCheckProblem(CheckStep.SCAN,CheckProblem.CAMERA);activity.toast("需要相机权限才能扫码")}
                return@request
            }
            reset()
            val reader=ClassroomScanner(activity){value->
                if(valid){
                    reset()
                    val page=value?.let{verifiedCheckInPage(item.platform,item.id,it)}
                    if(value!=null&&item.supportsSchoolAnswer()&&classroomQrData(value,item.id)!=null){
                        message("已扫描本次课堂二维码，请核对上方课程。")
                        submitButton{value}
                        with(activity){area.btn("重新扫码"){startScanner()}}
                    }else if(page==null){
                        val issue=if(value==null)CheckProblem.CAMERA else CheckProblem.QR
                        activity.recordCheckProblem(CheckStep.SCAN,issue)
                        message(issue.hint)
                        with(activity){area.btn("重新扫码",true){startScanner()}}
                        webOption()
                    }else{
                        message("已识别本次活动的官方页面，确认课程后继续。")
                        with(activity){area.btn("进入签到页",true){openPanel(page)}}
                    }
                }
            }
            scanner=reader
            with(activity){area.put(reader,h=minOf(resources.configuration.screenHeightDp/3,300))}
            message("请将课堂二维码放在画面中央")
            if(!paused)reader.start()
        }
    }

    private fun sameOrigin(url:String?):Boolean{
        val parsed=HttpUrl.parse(url?:return false)?:return false
        return parsed.isHttps()&&parsed.host()==host&&parsed.port()==443&&
            parsed.username().isEmpty()&&parsed.password().isEmpty()
    }
    private fun access(origin:String,camera:Boolean,done:(Boolean)->Unit){
        fun trusted()=valid&&item.actionable(System.currentTimeMillis())&&sameOrigin(origin)&&sameOrigin(web?.url)
        if(!trusted()||prompt?.isShowing==true||permission!=null){done(false);return}
        val what=if(camera)"相机" else "当前位置"
        prompt=AlertDialog.Builder(activity).setMessage("允许 $host 在本次签到中使用$what？")
            .setNegativeButton("取消"){_,_->done(false)}.setOnCancelListener{done(false)}
            .setPositiveButton("允许"){_,_->
                val names=if(camera)arrayOf(CAMERA) else arrayOf(ACCESS_COARSE_LOCATION,ACCESS_FINE_LOCATION)
                request(if(camera)72 else 73,names){done(it&&trusted())}
            }.show()
    }
    private fun openPanel(url:String){
        if(!item.actionable(System.currentTimeMillis())){refresh=true;close();return}
        reset()
        refresh=true
        val status=message("正在打开 $host")
        val browser=WebView(activity)
        web=browser
        browser.settings.apply{
            javaScriptEnabled=true
            domStorageEnabled=true
            allowFileAccess=false
            allowContentAccess=false
            mixedContentMode=WebSettings.MIXED_CONTENT_NEVER_ALLOW
            setGeolocationEnabled(true)
        }
        browser.webViewClient=object:WebViewClient(){
            override fun shouldOverrideUrlLoading(view:WebView,r:WebResourceRequest):Boolean{
                if(allowedCheckInNavigation(item.platform,r.url.toString()))return false
                if(r.isForMainFrame)status.text="此步骤需要在${app}中完成。"
                return true
            }
            override fun onPageStarted(view:WebView,url:String,icon:android.graphics.Bitmap?){
                if(!allowedCheckInNavigation(item.platform,url)){
                    view.stopLoading()
                    status.text="此步骤需要在${app}中完成。"
                    return
                }
                status.text="正在打开 "+HttpUrl.get(url).host()
            }
            override fun onPageFinished(view:WebView,url:String){
                if(status.text.startsWith("正在打开"))status.text=HttpUrl.parse(url)?.host()?:host
            }
            override fun onReceivedError(view:WebView,r:WebResourceRequest,error:WebResourceError){
                if(valid&&r.isForMainFrame){
                    activity.recordCheckProblem(CheckStep.PAGE,CheckProblem.NETWORK)
                    status.text="签到页未能加载，请使用$app。"
                }
            }
            override fun onReceivedHttpError(view:WebView,r:WebResourceRequest,response:WebResourceResponse){
                if(valid&&r.isForMainFrame){
                    val issue=when(response.statusCode){401->CheckProblem.LOGIN;403->CheckProblem.DENIED;else->CheckProblem.SERVER}
                    activity.recordCheckProblem(CheckStep.PAGE,issue)
                    status.text=issue.hint
                }
            }
        }
        browser.webChromeClient=object:WebChromeClient(){
            override fun onGeolocationPermissionsShowPrompt(origin:String,callback:GeolocationPermissions.Callback){
                access(origin,false){callback.invoke(origin,it,false)}
            }
            override fun onPermissionRequest(req:PermissionRequest){
                if(item.method!="二维码"||PermissionRequest.RESOURCE_VIDEO_CAPTURE !in req.resources){req.deny();return}
                access(req.origin.toString(),true){allowed->
                    if(allowed)req.grant(arrayOf(PermissionRequest.RESOURCE_VIDEO_CAPTURE))else req.deny()
                }
            }
        }
        val heightLimit=if(item.method=="数字")260 else 440
        with(activity){area.put(browser,gap=8,h=minOf(resources.configuration.screenHeightDp/2,heightLimit))}
        browser.loadUrl(url)
    }
}

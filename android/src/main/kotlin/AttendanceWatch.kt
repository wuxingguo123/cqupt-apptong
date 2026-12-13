package cn.cqupt.apptong

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.time.LocalDateTime

const val attendanceAction="cn.cqupt.apptong.ATTENDANCE"

fun watchLesson(events:List<J>,now:LocalDateTime):J?=
    currentLesson(events,now)?:currentLesson(events,now.plusMinutes(5))

fun newCheckAlerts(items:List<CheckIn>,now:Long,seen:MutableSet<Pair<String,String>>):List<CheckIn> =
    items.filter{it.actionable(now)&&seen.add(it.platform to it.id)}

/** A read-only, foreground-only poll. Never requests a location or performs a write. */
class AttendanceWatch(private val app:MainActivity){
    private val handler=Handler(Looper.getMainLooper())
    private val seen=mutableSetOf<Pair<String,String>>()
    private val needsLogin=mutableSetOf<String>()
    private var generation=0
    private val tick=Runnable{poll()}
    var onChecks:((String,String,List<CheckIn>)->Unit)?=null
    fun synced(platform:String){needsLogin.remove(platform)}
    fun accountChanged(){
        seen.clear()
        needsLogin.clear()
        resume()
    }
    val interval get()=app.checkPrefs.getInt("interval",0)
    fun pause(){
        generation++
        handler.removeCallbacks(tick)
    }
    fun resume(){
        pause()
        if(interval>0)handler.postDelayed(tick,1500)
    }
    fun settings(updated:()->Unit)=with(app){
        val choices=listOf(0,30,60,120)
        choose("课前 5 分钟至下课 · 仅前台提醒",choices.map{
            if(it==0)"关闭" else "每 ${it} 秒检查一次"
        }){
            val seconds=choices[it]
            checkPrefs.edit().putInt("interval",seconds).apply()
            if(seconds==0)seen.clear()
            else if(Build.VERSION.SDK_INT>=33&&
                checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED)
                requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS),75)
            if(seconds>0&&vault.events().none{it.s("type")!="考试"})toast("请先同步课表或添加课程。")
            this@AttendanceWatch.resume()
            updated()
        }
    }
    private fun poll(){
        val delay=interval*1000L
        if(delay<=0)return
        val lesson=watchLesson(app.vault.events(),LocalDateTime.now(zone))
        if(lesson==null||app.attendanceDialog!=null){
            handler.postDelayed(tick,minOf(delay,60_000L))
            return
        }
        val version=generation
        val account=app.vault.get("school").s("account")
        val cx=cxUser()
        val work=mutableMapOf<String,()->List<CheckIn>>()
        if(account.isNotBlank()&&schoolName !in needsLogin)work[schoolName]={app.attendanceSession.live()}
        if(cx.isNotBlank()&&cxName !in needsLogin)work[cxName]={Chaoxing().lessonChecks(lesson,true).orEmpty()}
        if(work.isEmpty()){handler.postDelayed(tick,delay);return}
        var pending=work.size
        for((name,read) in work)io.execute{
            val result=runCatching{read()}
            app.runOnUiThread{
                if(version!=generation)return@runOnUiThread
                if(--pending==0)handler.postDelayed(tick,delay)
                if(account!=app.vault.get("school").s("account")||cx!=cxUser())return@runOnUiThread
                result.onSuccess{checks->
                    onChecks?.invoke(name,lesson.s("title"),checks)
                    val matching=checks.filter{it.course.courseName()==lesson.s("title").courseName()}
                    for(item in newCheckAlerts(matching,System.currentTimeMillis(),seen))notify(item)
                }.onFailure{
                    val problem=it.checkProblem()
                    if(problem==CheckProblem.LOGIN){
                        needsLogin.add(name)
                        app.toast("$name 需要重新登录，已暂停此平台提醒。")
                    }
                    app.recordCheckProblem(if(name==schoolName)CheckStep.SCHOOL else CheckStep.CX,problem)
                }
            }
        }
    }
    private fun notify(item:CheckIn){
        val title="${item.course} · ${item.method}签到"
        val manager=app.getSystemService(NotificationManager::class.java)
        val channel="attendance"
        if(manager==null||!manager.areNotificationsEnabled()){app.toast(title);return}
        manager.createNotificationChannel(NotificationChannel(channel,"课程考勤",NotificationManager.IMPORTANCE_HIGH))
        val intent=Intent(app,MainActivity::class.java).setAction(attendanceAction)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val pending=PendingIntent.getActivity(app,75,intent,PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val now=System.currentTimeMillis()
        val notification=Notification.Builder(app,channel).setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title).setContentText(item.platform+" · 点此查看本人签到")
            .setContentIntent(pending).setAutoCancel(true).setVisibility(Notification.VISIBILITY_PRIVATE)
            .setTimeoutAfter(((item.endsAt?:Long.MAX_VALUE)-now).coerceIn(1,300_000)).build()
        runCatching{manager.notify((item.platform+item.id).hashCode(),notification)}.onFailure{app.toast(title)}
    }
}

package cn.cqupt.apptong

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.util.TypedValue
import java.time.LocalDateTime

private val runColor=0xff00ad90.toInt()
private val otherColor=0xffff9336.toInt()
private val flexibleColor=0xffa4b2c8.toInt()
private val runOnlyColor=0xffdfe5ef.toInt()
private val trackColor=0xffe6ebf5.toInt()

private class ProgressRing(context:Context,val stats:SportProgress?):View(context){
    private val brush=Paint(Paint.ANTI_ALIAS_FLAG).apply{style=Paint.Style.STROKE}
    private val bounds=RectF()
    override fun onDraw(canvas:Canvas){
        val side=minOf(width,height).toFloat()
        brush.strokeWidth=side*.086f
        bounds.set(0f,0f,side,side)
        bounds.offset((width-side)/2,(height-side)/2)
        bounds.inset(brush.strokeWidth*.55f,brush.strokeWidth*.55f)
        brush.color=trackColor
        val p=stats
        if(p==null||p.goal==0){
            canvas.drawOval(bounds,brush)
            return
        }
        val step=360f/p.goal
        val gap=if(p.goal==1)0f else minOf(2.4f,step*.24f)
        for(i in 0 until p.goal){
            brush.color=when{
                i<p.runSegments->runColor
                i<p.runSegments+p.otherSegments->otherColor
                i<p.filled->purple
                i<p.filled+p.availableOtherSegments->flexibleColor
                else->runOnlyColor
            }
            canvas.drawArc(bounds,-90f+i*step+gap/2,step-gap,false,brush)
        }
    }
}

private fun MainActivity.progressSide(host:LinearLayout,p:SportProgress?,message:String,click:()->Unit){
    host.removeAllViews()
    host.gravity=Gravity.CENTER
    host.action(click)
    val ring=host.put(FrameLayout(this),h=78)
    ring.addView(ProgressRing(this,p),FrameLayout.LayoutParams(-1,-1))
    val center=TextView(this).apply{
        gravity=Gravity.CENTER
        text=p?.let{"${it.credited}/${it.goal}"}?:"—"
        setTextColor(if(p==null)muted else ink)
        setTypeface(typeface,android.graphics.Typeface.BOLD)
        maxLines=1
        setAutoSizeTextTypeUniformWithConfiguration(9,17,1,TypedValue.COMPLEX_UNIT_SP)
        importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    ring.addView(center,FrameLayout.LayoutParams(dp(58),dp(40),Gravity.CENTER))
    host.contentDescription=when{
        p==null->"体育打卡，$message"
        p.goal==0->"本学期无需打卡"
        else->"体育打卡，已计入 ${p.credited} 次，目标 ${p.goal} 次。剩余 ${p.remaining} 次，其中 ${p.availableOtherSegments} 次可选其他运动，${p.runOnlySegments} 次必须跑步。"
    }
}

private fun MainActivity.reminder(host:LinearLayout,text:String,color:Int,description:String,click:()->Unit){
    host.removeAllViews()
    host.action(click)
    host.contentDescription=description
    host.label(text,18,color,true).apply{
        gravity=Gravity.CENTER
        minimumHeight=dp(78)
        maxLines=1
        ellipsize=TextUtils.TruncateAt.END
        importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
}

private fun MainActivity.showWork(host:LinearLayout,w:Work?,pending:Boolean,partial:Boolean,missingSchedule:Boolean){
    val heading=if(missingSchedule)"最近作业 · 课表未同步" else "最近作业"
    fun list(){workFilter=0;select(1)}
    if(w==null){
        val title=when{pending->"同步中";partial->"未同步";else->"暂无作业"}
        reminder(host,title,muted,"$heading，$title"){list()}
        return
    }
    val due=w.due
    val deadline=due?.let{display(it)+" 截止"}?:"无截止时间"
    val note=when{pending->" · 同步中";partial->" · 部分已同步";w.status=="待核对"->" · 待核对";else->""}
    val urgent=due!=null&&due-System.currentTimeMillis()<86400000
    reminder(host,w.title,if(urgent)coral else ink,"$heading，${w.title}，${w.course}$note，$deadline"){openWork(w)}
}

private fun <T> MainActivity.fetchStatus(read:()->T,done:(Result<T>)->Unit){
    val screen=epoch
    io.execute{
        val result=runCatching(read)
        runOnUiThread{if(screen==epoch)done(result)}
    }
}

fun MainActivity.homeStatus(hero:LinearLayout){
    val panel=body.box(true,12,fill=white,padding=10,r=21)
    val left=panel.box(weight=9)
    val line=View(this).apply{setBackgroundColor(trackColor)}
    panel.addView(line,LinearLayout.LayoutParams(dp(1),dp(52)).apply{marginStart=dp(6);marginEnd=dp(6)})
    val right=panel.box(weight=11)
    val school=vault.get("school")
    val linked=school.has("secret")
    fun login()=go{editAccount("school","重邮统一身份认证")}
    val force=manualRefresh
    if(!linked)progressSide(left,null,"连接校园账号",::login)
    else{
        progressSide(left,null,"正在同步…"){go{sports()}}
        fetchStatus({
            val owner=localKey(school.s("account"))
            val old=runCatching{vault.get("sport-summary")}.getOrNull()
            if(!force&&old?.s("owner")==owner&&fresh(old.optLong("time"),10*minuteMs)){
                parseProgress(old.getJSONObject("stats"))
            }else{
                val account=attendanceSession.school()
                val p=Sports(account).progress()
                account.requireCurrent()
                val stats=j("totalCountNeed" to p.goal,"raceExamTime" to p.running,"otherExamTime" to p.other,
                    "otherCountNeed" to p.otherLimit,"examTime" to p.credited,"attachTime" to p.extra)
                runCatching{vault.save("sport-summary",j("owner" to owner,"time" to System.currentTimeMillis(),"stats" to stats))}
                p
            }
        }){result->
            val failure=result.exceptionOrNull()
            val message=if(failure is java.io.IOException)"请连接校园网" else "体育未同步"
            progressSide(left,result.getOrNull(),message){go{sports()}}
        }
    }
    val key=academicKey(school.s("account"))
    if(linked&&!vault.get(key).has("课程")&&currentLesson(vault.events(),LocalDateTime.now(zone))==null){
        reminder(right,"同步中",muted,"正在同步课表"){go{schedule()}}
        fetchStatus({
            val monday=calendar().monday
            parseCourses(attendanceSession.school().read("$JW/tysfrz/navication.php?id=stuKb"),monday)
        }){result->
            if(vault.get("school").s("account")!=school.s("account"))return@fetchStatus
            result.onSuccess{classes->
                vault.save(key,vault.get(key).put("课程",A(classes)))
                hero.removeViews(1,hero.childCount-1)
                showToday(hero,LocalDateTime.now(zone).toLocalDate())
            }
            homeReminder(right,linked,result.isFailure)
        }
    }else homeReminder(right,linked,false)
}

private fun MainActivity.homeReminder(right:LinearLayout,linked:Boolean,missingSchedule:Boolean){
    val now=LocalDateTime.now(zone)
    val events=vault.events()
    val lesson=currentLesson(events,now)
    fun attendanceStatus(state:String){
        val color=when(state){"已签到","已请假"->teal;"缺勤","待签到","迟到","早退"->coral;else->purple}
        reminder(right,compactAttendance(state),color,"${lesson!!.s("title")}，$state"){
            go{attendance()}
        }
    }
    val works=mutableListOf<Work>()
    var pending=0
    var partial=false
    var deadline:Long?=null
    fun renderWork(){
        val work=nearestWork(works,System.currentTimeMillis())
        deadline=work?.due
        showWork(right,work,pending>0,partial,missingSchedule)
    }
    if(lesson!=null){
        val cxLinked=cxUser().isNotBlank()
        if(!linked&&!cxLinked)attendanceStatus("登录查看考勤")
        else{
            attendanceStatus("正在查询…")
            val readers=mutableListOf<()->String>()
            if(linked)readers.add(LessonAttendance(attendanceSession,lesson)::read)
            if(cxLinked)readers.add{Chaoxing().lessonState(lesson)}
            fun refresh(){
                val states=mutableListOf<String>()
                for(reader in readers)fetchStatus(reader){result->
                    states.add(result.getOrDefault("考勤未同步"))
                    if(states.size==readers.size||"待签到" in states)attendanceStatus(combinedLessonState(states))
                    if(states.size==readers.size&&states.any{it!="考勤未同步"}){
                        later(60000){if(currentLesson(events,LocalDateTime.now(zone))===lesson)refresh()}
                    }
                }
            }
            refresh()
        }
    }else{
        val jobs=workJobs(home=true,initial=works)
        pending=jobs.size
        if(jobs.isEmpty())reminder(right,"去登录",purple,"登录学习平台查看作业"){select(2)}
        else{
            renderWork()
            for((platform,job) in jobs){
                fetchStatus({
                    var incomplete=false
                    val list=job{incomplete=true}
                    list to incomplete
                }){result->
                    pending--
                    result.onSuccess{(items,missing)->works.removeAll{it.source==platform};works.addAll(items);partial=partial||missing}
                        .onFailure{partial=true}
                    renderWork()
                }
            }
        }
    }
    fun tick(){
        val wallTime=System.currentTimeMillis()
        val nextMinute=60000-wallTime%60000
        val untilDeadline=deadline?.minus(wallTime)?:Long.MAX_VALUE
        later(minOf(15000L,nextMinute,untilDeadline).coerceAtLeast(100)){
            val time=LocalDateTime.now(zone)
            if(time.toLocalDate()!=now.toLocalDate()||currentLesson(events,time)!==lesson){
                reload()
            }else{
                if((deadline?:Long.MAX_VALUE)<=System.currentTimeMillis())renderWork()
                tick()
            }
        }
    }
    tick()
}

package cn.cqupt.apptong

import java.time.LocalDateTime

data class SportProgress(
    val goal:Int, val credited:Int, val running:Int, val other:Int,
    val otherLimit:Int, val extra:Int
){
    val remaining get()=(goal-credited).coerceAtLeast(0)
    val availableOtherSegments get()=minOf(remaining,(otherLimit-other).coerceAtLeast(0))
    val runOnlySegments get()=remaining-availableOtherSegments
    val capped get()=other>=otherLimit
    // The server can return more credited runs than the semester requires.
    val filled get()=minOf(goal,credited)
    val otherSegments get()=minOf(other,otherLimit,filled)
    val runSegments get()=minOf(running,filled-otherSegments)
}

fun parseProgress(data:J):SportProgress{
    fun count(key:String):Int?{
        if(data.isNull(key))return null
        return data.s(key).toIntOrNull()?.takeIf{it>=0}?:throw Notice("体育次数异常")
    }
    val total=count("totalCountNeed")
    val runNeed=count("raceCountNeed")
    val otherNeed=count("otherCountNeed")
    val goal=total?:Math.addExact(requireNotNull(runNeed),requireNotNull(otherNeed))
    val limit=otherNeed?:goal-requireNotNull(runNeed)
    ensure(goal in 0..1000&&limit>=0,"请核对体育考核要求")
    val run=requireNotNull(count("raceExamTime"))
    val other=requireNotNull(count("otherExamTime"))
    val credited=count("examTime")?:Math.addExact(run,minOf(other,limit))
    // Attach counts are additional activities, not semester credits.
    val extra=count("attachTime")?:Math.addExact(count("raceAttachTime")?:0,count("otherAttachTime")?:0)
    return SportProgress(goal,credited,run,other,limit,extra)
}

fun currentLesson(events:List<J>,now:LocalDateTime):J?{
    val day=now.toLocalDate().toString()
    val clock=now.toLocalTime().toString()
    return events.filter{it.s("day")==day&&it.s("type")!="考试"&&it.s("start")<=clock&&clock<it.s("end")}
        .maxByOrNull{it.s("start")}
}

fun nearestWork(works:List<Work>,now:Long):Work?{
    val tasks=works.filter{it.status!="待办"}
    return tasks.filter{it.due!=null&&it.due>now}.minByOrNull{it.due!!}
        ?:tasks.firstOrNull{it.due==null}
}

const val currentRollcalls="radar/rollcalls?api_version=1.1.0"
fun School.currentChecks()=checkInRequest(currentRollcalls).attendanceJson()
    .getJSONArray("rollcalls").objects().filter{!it.optBoolean("is_expired")&&it.s("rollcall_status")!="finished"}

fun compactAttendance(state:String)=when(state){
    "已签到"->"已考勤"
    "待签到"->"待考勤"
    "未发布签到"->"未发布"
    "签到进行中"->"考勤中"
    "签到已结束 · 待核对","考勤待核对"->"待核对"
    "考勤未同步"->"未同步"
    "课程未匹配"->"未匹配"
    "登录查看考勤"->"去登录"
    "正在查询…"->"查询中"
    else->state
}

fun checkLabel(record:J,active:Boolean):String{
    for(field in listOf("student_status","status","rollcall_status")){
        when(record.s(field).lowercase()){
            "on_call","on_call_fine"->return "已签到"
            "on_call_arrive_late"->return "迟到"
            "on_call_leave_early"->return "早退"
            "on_call_arrive_late_leave_early"->return "迟到且早退"
            "on_leave","on_personal_leave","on_sick_leave","on_public_leave",
            "on_physiological_leave","on_funeral_leave","on_mental_health_leave"->return "已请假"
            "absent"->return if(active)"待签到" else "缺勤"
            "waiting"->return "未发布签到"
        }
    }
    return if(active)"签到进行中" else "签到已结束 · 待核对"
}

internal fun String.courseName()=lowercase().replace('（','(').replace('）',')')
    .replace(Regex("""^[a-z0-9_.]{5,}\s*[-－]\s*"""),"").replace(Regex("""\s+"""),"")
fun matchingCourses(lesson:J,courses:List<J>):List<J>{
    val title=lesson.s("title").courseName()
    return courses.filter{title.isNotBlank()&&title in listOf(it.s("display_name").courseName(),it.s("name").courseName())}
}

fun lessonCheck(lesson:J,courseId:String?,active:List<J>,history:List<J>?):String{
    val start=stamp(lesson.s("day")+" "+lesson.s("start"))!!
    val end=stamp(lesson.s("day")+" "+lesson.s("end"))!!
    fun time(item:J)=stamp(item.s("rollcall_time","published_at","created_at"))
    fun same(item:J):Boolean{
        val id=item.s("course_id").ifBlank{item.obj("course").s("id")}
        if(courseId!=null&&id.isNotEmpty())return id==courseId
        val title=item.s("course_title","course_name").courseName()
        return title.isNotBlank()&&title==lesson.s("title").courseName()
    }
    val live=active.filter{same(it)&&time(it)?.let{ms->ms in start until end}!=false}
        .maxByOrNull{time(it)?:Long.MAX_VALUE}
    if(live!=null)return checkLabel(live,true)
    if(courseId==null)return "课程未匹配"
    if(history==null)return "考勤未同步"
    val records=history.filter{it.s("course_id") in listOf("",courseId)}
    val latest=records.filter{time(it)?.let{ms->ms in start until end}==true}.maxByOrNull{time(it)!!}
    if(latest==null){
        if(records.any{time(it)==null}||active.any{it.s("course_id","course_title","course_name").isBlank()})
            return "考勤待核对"
        return "未发布签到"
    }
    return checkLabel(latest,latest.s("rollcall_status")=="in_progress")
}

class LessonAttendance(private val session:AttendanceSession,private val lesson:J){
    private val login by lazy{session.login()}
    private val school get()=login.school
    private val courseId by lazy{matchingCourses(lesson,school.courses()).singleOrNull()?.id()}
    fun read():String{
        val user=login.uid
        val live=school.currentChecks()
        val id=courseId
        val current=lessonCheck(lesson,id,live,null)
        if(id==null||current!="考勤未同步")return current
        val past=school.lms("course/$id/student/$user/rollcalls").json().getJSONArray("rollcalls").objects()
        return lessonCheck(lesson,id,live,past)
    }
}

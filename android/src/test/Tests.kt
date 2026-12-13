package cn.cqupt.apptong

import java.time.LocalDate

private var count=0
private fun test(name:String,body:()->Unit){
    try{body()}catch(e:Throwable){throw AssertionError(name,e)}
    println("PASS $name")
    count++
}
private fun rejects(body:()->Unit){check(runCatching(body).isFailure)}

fun main(){
    test("Course sync checks only changed todos, expires per course and isolates accounts"){
        val now=1_800_000_000_000L
        val row=j("id" to 1,"title" to "复习","submitted" to false,"url" to "private")
        val first=CourseIndex("owner",J())
        first.read("3",listOf(row),false,now){listOf(row)}
        first.read("4",emptyList(),false,now){emptyList()}
        val saved=first.snapshot().toString()
        check("private" !in saved)
        val next=CourseIndex("owner",J(saved))
        val requests=mutableListOf<String>()
        fun read(index:CourseIndex,id:String,todos:List<J>?,force:Boolean=false,age:Long=minuteMs)=
            index.read(id,todos,force,now+age){requests.add(id);emptyList()}
        check(read(next,"3",listOf(row)).single().s("title")=="复习")
        read(next,"4",emptyList())
        check(requests.isEmpty())
        read(next,"4",listOf(row))
        check(requests==listOf("4"))
        read(next,"3",listOf(row),force=true)
        read(next,"3",listOf(row),age=15*minuteMs)
        read(next,"3",null)
        read(CourseIndex("other",J(saved)),"3",listOf(row))
        read(next,"3",listOf(row.put("submitted",true)))
        check(requests.size==6)
        val partial=CourseIndex("owner",J())
        rejects{partial.read("4",emptyList(),false,now){error("offline")}}
        check(!partial.snapshot().obj("courses").has("4"))
    }
    test("Library plans keep the aspect ratio of 2FA and 2FB and align seat centers"){
        val a=fitImage(892f,700f,516,780)
        check(a.top==0f&&a.left>200f)
        val x=(892*.50630-a.left)*516/a.width
        val y=(700*.14903-a.top)*780/a.height
        check(x in 262.0..267.0&&y in 114.0..119.0)
        val b=fitImage(892f,700f,856,435)
        check(b.left<.01f&&b.top>120f&&b.bottom<580f)
        val seat=j("id" to 1,"seat_number" to "W-Z2062","position_x" to 446,"position_y" to 98,
            "width" to 12,"height" to 12,"rotation" to 90,"status" to 1,"device_type" to "seat","is_available" to true)
        val points=seatPoints(listOf(seat,seat.keepFields("id"),J(seat.toString()).put("position_x",-20)),892f,700f)
        check(points.single().angle==90f&&seatAt(points,452f,104f)?.id=="1")
        check(seatAt(points,463f,104f)==null&&seatAt(points+points,452f,104f)==null)
        check(canBookSeat(seat,false,false))
        val cached=seatLayout(listOf(seat)).single()
        check(!cached.has("is_available")&&!cached.has("status")&&!canBookSeat(cached,true,true))
        check(!canBookSeat(seat.put("is_available","0"),true,false))
        check(!canBookSeat(seat.put("type",2).put("is_available",1),false,false))
        check(canBookSeat(seat,true,true))
    }
    test("Local layout cache survives recreation, expires and ignores malformed files"){
        val dir=java.nio.file.Files.createTempDirectory("library-test").toFile()
        try{
            val key="region-test"
            val row=regionLayout(j("id" to 7,"name" to "2FA","user" to "private","state" to "busy"))
            PlanCache(dir).store(key,listOf(row))
            val saved=PlanCache(dir).rows(key,dayMs)!!.single()
            check(saved.s("name")=="2FA"&&!saved.has("user")&&!saved.has("state"))
            check(PlanCache(dir).rows(key,0)==null)
            dir.listFiles()!!.single().writeText("broken")
            check(PlanCache(dir).rows(key,dayMs)==null)
        }finally{dir.listFiles()?.forEach{it.delete()};dir.delete()}
    }
    test("History checkpoint reuses confirmed old rows, but not recent, changed, missing or expired records"){
        val now=1_800_000_000_000L
        val item=j("id" to 7,"startTime" to now-dayMs,"endTime" to now-10*minuteMs,"status" to "2")
        val check=cxCheck(item,j("status" to 1),"示例",false)
        check(reusableHistory(item,check,now-minuteMs,now-minuteMs,now))
        check(!reusableHistory(item,null,now-minuteMs,now-minuteMs,now))
        check(!reusableHistory(item,check,now-8*minuteMs,now-minuteMs,now))
        check(!reusableHistory(item,check,now-minuteMs,now-dayMs,now))
        check(!reusableHistory(item,check.copy(live=true),now-minuteMs,now-minuteMs,now))
        check(!reusableHistory(item.put("endTime",now),check,now-minuteMs,now-minuteMs,now))
        val cached=check.copy(pageUrl="sensitive",schoolUser="id").historyRow()
        check(!cached.has("pageUrl")&&!cached.has("schoolUser")&&!cached.historyItem(cxName).live)
        rejects{check.copy(live=true).historyRow()}
        val work=Work(rainName,"复习","数学",now,"private",session=j("secret" to "private"))
        check("private" !in work.summary().toString()&&work.summary().workSummary(rainName).due==now)
    }
    test("Concurrent campus callers establish one login and reuse it until invalidation"){
        val session=LoginOnce<String>()
        val count=java.util.concurrent.atomic.AtomicInteger()
        val executor=java.util.concurrent.Executors.newFixedThreadPool(6)
        val start=java.util.concurrent.CountDownLatch(1)
        try{
            val calls=List(12){executor.submit<String>{
                start.await()
                session.get{count.incrementAndGet();"owner"}
            }}
            start.countDown()
            check(calls.all{it.get(5,java.util.concurrent.TimeUnit.SECONDS)=="owner"})
            check(count.get()==1)
            session.pause()
            rejects{session.get{count.incrementAndGet();"wrong"}}
            check(count.get()==1)
        }finally{executor.shutdownNow()}
    }
    test("Failed campus authentication cannot trigger a password retry loop"){
        val session=LoginOnce<String>()
        var attempts=0
        repeat(5){rejects{session.get{attempts++;error("sign-in required")}}}
        check(session.isPaused()&&attempts==1)
    }
    test("Invalidating during a login rejects the stale result"){
        val previous=LoginOnce<String>()
        rejects{previous.get{previous.pause();"old"}}
        check(previous.isPaused())
        check(LoginOnce<String>().get{"new"}=="new")
    }
    test("Only explicit LMS auth responses or rate limits pause access"){
        fun response(code:Int,location:String="",text:String="")=
            Reply(okhttp3.HttpUrl.get("https://example.org/"),code,text,location)
        check(response(401).requiresNewLogin()&&response(429).requiresNewLogin())
        check(response(302,"/login").requiresNewLogin())
        check(response(200,text="<html>统一身份认证</html>").requiresNewLogin())
        check(!response(503).requiresNewLogin()&&!response(200,text="{}").requiresNewLogin())
    }
    test("Live radar only accepts a foreground system fix, never a typed location"){
        val item=schoolCheck(j("rollcall_id" to 55,"course_title" to "物理","source" to "radar","status" to "absent",
            "created_by_name" to "张老师","classroom" to "二教","course_id" to 22))!!.copy(schoolUser="17")
        check(item.teacher=="张老师"&&item.room=="二教"&&item.courseId=="22"&&item.supportsSchoolAnswer())
        var calls=0
        for(value in listOf("","二教","0,0","0123")){
            rejects{submitPersonalCheckIn(item,value,"phone"){_,_->calls++;J()}}
        }
        check(calls==0)
        check(!item.copy(schoolUser=null).supportsSchoolAnswer())
        check(!item.copy(platform=cxName).supportsSchoolAnswer())
    }
    test("A rejection is distinct from missing confirmation and writes are never replayed"){
        val item=CheckIn(schoolName,"2","数学","数字",null,"待签到",true,schoolUser="4",courseId="22")
        var writes=0
        var outcome={j("error_code" to "invalid")}
        fun send(target:CheckIn)=submitPersonalCheckIn(target,"1234","example"){path,_->
            when(path){
                "profile"->j("id" to 4)
                currentRollcalls->j("rollcalls" to A().put(j("rollcall_id" to 2,"course_title" to "数学","source" to "number",
                    "status" to "absent","course_id" to 22)))
                else->{writes++;outcome()}
            }
        }
        rejects{send(item.copy(courseId="23"))}
        check(writes==0&&send(item)==SignResult.REFUSED)
        outcome={throw CheckError(CheckProblem.LOGIN)}
        check(send(item)==SignResult.LOGIN_REQUIRED)
        outcome={throw java.net.SocketTimeoutException()}
        check(send(item)==SignResult.UNCONFIRMED)
        check(writes==3)
    }
    test("History keeps confirmed outcomes, filters course and platform and excludes live rows"){
        val signed=schoolCheck(j("id" to 5,"status" to "on_call","rollcall_status" to "finished"),"语文",false)!!
        val missed=signed.copy(id="6",state="缺勤",time=8)
        val late=signed.copy(id="7",state="迟到",time=9)
        val cx=signed.copy(platform=cxName,course="英语",time=11)
        val rows=listOf(signed,missed,late,cx,cx,missed.copy(live=true,state="待签到"))
        check(checkHistory(rows)==listOf(cx,late,signed))
        check(checkHistory(rows,schoolName,"语文","已签到")==listOf(signed))
        check(checkHistory(rows,filter="其他")==listOf(late))
        check(checkHistory(rows,filter="缺勤").isEmpty())
        check(checkHistory(rows,course="英语")==listOf(cx))
        check(schoolCheck(j("id" to 8,"rollcall_status" to "in_progress","status" to "on_call"),"语文",false)==null)
    }
    test("Scheduled watch window, classroom hints and deadline boundaries"){
        val day=LocalDate.of(2026,12,12)
        val course=lesson(day,"08:00","08:45","数学","2201")
        val exam=lesson(day,"08:00","08:45","英语","1101","考试")
        val events=listOf(exam,course)
        check(watchLesson(events,day.atTime(7,54))==null)
        check(watchLesson(events,day.atTime(7,55))===course)
        check(watchLesson(events,day.atTime(8,45))==null)
        val item=CheckIn(schoolName,"3","数学","雷达",stamp("2026-12-12 07:57"),"待签到",true)
        check(item.withLesson(events).room.contains("2201"))
        check(item.copy(course="英语").withLesson(events).room.isEmpty())
        check(item.withLesson(events+lesson(day,"08:00","08:45","数学","3301")).room.isEmpty())
        check(!item.actionable(item.time!!-1))
        check(remainingCheckTime(1001,1000)=="剩余 0 分 1 秒"&&remainingCheckTime(1000,1000)=="签到已结束")
    }
    test("Only unexpired actionable checks alert once per platform"){
        val seen=mutableSetOf<Pair<String,String>>()
        val waiting=CheckIn(schoolName,"1","英语","数字",1,"待签到",true)
        val other=waiting.copy(platform=cxName)
        val data=listOf(waiting,waiting,other,waiting.copy(id="2",state="已签到"),waiting.copy(id="3",endsAt=4))
        check(newCheckAlerts(data,5,seen)==listOf(waiting,other))
        check(newCheckAlerts(data,6,seen).isEmpty())
    }
    test("Diagnostic entries contain only local labels and are capped at ten"){
        val url=okhttp3.HttpUrl.get("https://example.org/")
        val failures=mapOf(401 to CheckProblem.LOGIN,403 to CheckProblem.DENIED,410 to CheckProblem.EXPIRED,503 to CheckProblem.SERVER)
        for((code,expected) in failures){
            val failure=runCatching{Reply(url,code,"secret","").attendanceJson()}.exceptionOrNull()!!
            check(failure.checkProblem()==expected)
        }
        val failure=runCatching{Reply(url,200,"<html>登录 secret</html>","").attendanceJson()}.exceptionOrNull()!!
        check(failure.checkProblem()==CheckProblem.LOGIN)
        var history=""
        repeat(14){history=checkLog(history,CheckStep.SCHOOL,failure.checkProblem(),it*60_000L)}
        check("secret" !in history&&history.lines().size==10)
        check(checkLog(history,CheckStep.SCHOOL,CheckProblem.LOGIN,13*60_000L)==history)
    }
    test("School QR is bound to the correct activity and the classroom host"){
        val link="https://mobile.tc.cqupt.edu.cn/j?rollcallId=25&data=class-example"
        check(classroomQrData(link,"25")=="class-example")
        check(classroomQrData(link,"26")==null)
        check(classroomQrData(link+"&rollcallId=25","25")==null)
        check(classroomQrData(link.replace("mobile.tc.cqupt.edu.cn","example.org"),"25")==null)
        check(classroomQrData(link.replace("class-example",""),"25")==null)
    }
    test("Manual check-in verifies identity, rejects stale state and never repeats a write"){
        val target=CheckIn(schoolName,"25","网络","数字",null,"待签到",true,schoolUser="99")
        var writes=0
        var status="absent"
        fun fake(path:String,body:J?):J{
            if(path=="profile")return j("id" to 99)
            if(path.startsWith("radar/"))return j("rollcalls" to A().put(j("rollcall_id" to 25,
                "course_title" to "网络","is_number" to true,"student_status" to status)))
            writes++
            check(body!!.s("numberCode")=="0123")
            throw java.io.IOException("No response")
        }
        rejects{submitPersonalCheckIn(target,"123","example",::fake)}
        rejects{submitPersonalCheckIn(target,"0123","",::fake)}
        rejects{submitPersonalCheckIn(target.copy(schoolUser="100"),"0123","example",::fake)}
        rejects{submitPersonalCheckIn(target.copy(id="39"),"0123","example",::fake)}
        rejects{submitPersonalCheckIn(target.copy(method="雷达"),"0123","example",::fake)}
        rejects{submitPersonalCheckIn(target.copy(platform=cxName),"0123","example",::fake)}
        check(writes==0)
        check(submitPersonalCheckIn(target,"0123","example",::fake)==SignResult.UNCONFIRMED)
        check(writes==1)
        status="on_call"
        check(submitPersonalCheckIn(target,"0123","example",::fake)==SignResult.ALREADY_SIGNED)
        check(writes==1)
    }
    test("School QR result is confirmed by a second read after exactly one submission"){
        val target=CheckIn(schoolName,"25","网络","二维码",null,"待签到",true,schoolUser="99")
        var writes=0
        val answer=submitPersonalCheckIn(target,"https://lms.tc.cqupt.edu.cn/j?rollcallId=25&data=demo","example"){path,body->
            when{
                path=="profile"->j("id" to 99)
                path.startsWith("radar/")->j("rollcalls" to A().put(j("id" to 25,"course_title" to "网络",
                    "type" to "qr_rollcall","student_status" to if(writes==0)"absent" else "on_call_fine")))
                else->{check(body?.s("data")=="demo");writes++;J()}
            }
        }
        check(writes==1&&answer==SignResult.CONFIRMED)
    }
    test("QR frames decode locally and an unrelated class cannot be opened"){
        val link="https://mobilelearn.chaoxing.com/widget/sign/e?id=34"
        // ZXing 3.5.3 QRCodeWriter(link), 37x37 modules including the quiet zone,
        // packed row-major LSB first. Decode with exactly the library shipped in the APK.
        val qr=java.util.Base64.getDecoder().decode(
            "AAAAAAAAAAAAAAAAAAAAAAAAAH8f3R8gSEcKAnTFMV2ArnSlC9BVnHQBgsC8IMBfVfUHAMDwAABPxS8XYDJpPwIIe8wxAIhTqAgQ7btgAGDmszhANRRaB2B9ykgA+rS8CwAkfdIBtJUOEwAWj40CIB38fwAAUjo+wJ9X1wIIwqeYAF169gWg6zh3A3QNOVKAoCbKBfBXwpMAAAAAAAAAAAAAAAAAAAAAAAAAAA==")
        val size=37*8
        val bytes=ByteArray(size*size){
            val bit=(it/size/8)*37+it%size/8
            if(qr[bit/8].toInt() and (1 shl (bit%8))!=0)0 else -1
        }
        val decoded=decodeClassroomFrame(bytes,size,size)!!
        check(decoded==link&&verifiedCheckInPage(cxName,"34",decoded)==link)
        check(verifiedCheckInPage(cxName,"35",decoded)==null)
        check(decodeClassroomFrame(ByteArray(size*size),size,size)==null)
        check(decodeWaterCode(ByteArray(size*size),size,size)==null)
        check(decodeWaterCode(bytes,size,size)?.let(::waterDeviceNumber)==null)
    }
    test("Login navigation remains scoped to the correct attendance platform"){
        check(allowedCheckInNavigation(schoolName,CAS))
        check(allowedCheckInNavigation(cxName,CX_LOGIN))
        check(!allowedCheckInNavigation(cxName,CAS))
        check(!allowedCheckInNavigation(schoolName,CX_LOGIN))
        check(!allowedCheckInNavigation(schoolName,"https://ids.cqupt.edu.cn/other"))
        check(!allowedCheckInNavigation(cxName,"intent://other"))
    }
    test("Only pending live activities with valid IDs can open a check-in"){
        val row=CheckIn(schoolName,"4","数学","数字",1,"待签到",true,endsAt=20)
        check(row.actionable(19)&&!row.actionable(20))
        check(!row.copy(state="已签到").actionable(1))
        check(!row.copy(live=false).actionable(1))
        check(!row.copy(id="unknown").actionable(1))
        check(!row.copy(state="待核对").actionable(1))
    }
    test("Official Check-in pages belong to the chosen activity and platform"){
        val page="https://lms.tc.cqupt.edu.cn/course/12/number-rollcall/4/answer"
        val row=schoolCheck(j("rollcall_id" to 4,"status" to "absent","sign_url" to page))!!
        check(row.pageUrl==page&&row.actionable(1))
        check(verifiedCheckInPage(schoolName,"5",page)==null)
        check(verifiedCheckInPage(cxName,"4",page)==null)
        val cx="https://mobilelearn.chaoxing.com/newsign/preSign?activePrimaryId=4"
        check(cxCheck(j("id" to 4),j("url" to cx,"status" to 0),"数学",true).pageUrl==cx)
        check(verifiedCheckInPage(cxName,"4","/widget/sign/e?id=4")!=null)
        for(bad in listOf(cx+"&activeId=5",cx.replace("https:","http:"),cx.replace(".com/",".com.example.org/"),
            cx.replace("preSign","submit"),cx.substringBefore('?'),cx.replace("https://","https://user@"),
            "javascript:alert(1)","https://example.org/","unrecognized")){
            check(verifiedCheckInPage(cxName,"4",bad)==null)
        }
        check(attendanceLink(cxName,"4",J())==null)
    }
    test("Both platforms label numeric, QR and radar attendance without guessing unknown types"){
        check(schoolMethod(j("is_number" to true))=="数字")
        check(schoolMethod(j("type" to "qr_rollcall","is_radar" to true))=="二维码")
        check(schoolMethod(j("source" to "radar"))=="雷达")
        check(schoolMethod(j("type" to "another","title" to "签到")).isEmpty())
        check(cxMethod(j("otherId" to 5),J())=="数字")
        check(cxMethod(j("otherId" to "2"),J())=="二维码")
        check(cxMethod(j("nameOne" to "位置签到"),J())=="雷达")
        check(cxMethod(j("nameOne" to "手势签到","otherId" to 3),J()).isEmpty())
    }
    test("Current checks and absences merge across platforms without confusing identical IDs"){
        val signed=schoolCheck(j("rollcall_id" to 1,"course_title" to "网络","status" to "on_call"))!!
        val open=cxCheck(j("id" to 1,"startTime" to "2026-10-02 09:00"),j("status" to 0),"数学",true)
        val recent=schoolCheck(j("id" to 2,"rollcall_time" to "2026-10-01 08:00","student_status" to "absent"),"英语",false)!!
        val early=cxCheck(j("id" to 3,"startTime" to "2026-09-21 08:00"),j("status" to 0),"物理",false)
        val data=listOf(signed,early,open,signed,recent,early,early.copy(id="4",state="已签到"))
        check(orderedChecks(data,true)==listOf(open,signed))
        check(orderedChecks(data,false)==listOf(recent,early))
        check(combinedLessonState(listOf(signed.state,open.state))=="待签到")
        check(combinedLessonState(listOf("课程未匹配","已签到"))=="已签到")
        check(combinedLessonState(listOf("未发布签到","考勤未同步"))=="考勤未同步")
        check(schoolCheck(j("rollcall_status" to "waiting","status" to "absent"))==null)
        check(schoolCheck(j("rollcall_status" to "in_progress","status" to "absent"),"数学",false)==null)
        check(cxCheck(j("id" to 8),J(),"数学",true).state=="待核对")
    }
    test("Chaoxing respects activity phase, semester and start and end boundaries"){
        val term=Term("202601",LocalDate.parse("2026-09-01"),LocalDate.parse("2027-01-31"))
        val now=stamp("2026-10-01 09:00")!!
        val item=j("activeType" to 2,"startTime" to now-1000,"endTime" to now+60000,"status" to 1)
        check(cxActivityLive(item,term,now)==true)
        check(cxActivityLive(item.put("status",2),term,now)==null)
        check(cxActivityLive(item.put("endTime",now),term,now)==false)
        check(cxActivityLive(item.put("activeType",47),term,now)==null)
        check(cxActivityLive(item.put("activeType",2).put("startTime",now+1),term,now)==null)
        check(cxActivityLive(item.put("startTime","2026-06-01"),term,now)==null)
    }
    test("Completed modules follow all incomplete modules in stable plan order"){
        fun module(name:String,required:Double,optional:Double)=Module(name,"","",2.0,1.0,mutableListOf(
            Course("a","a",required,required,"20251",applied=required),
            Course("b","b",optional,optional,"20261",elective=true,applied=optional)))
        val modules=listOf(module("full1",2.0,1.0),module("missing elective",2.0,0.5),
            module("full2",2.0,1.0),module("missing required",1.0,1.0))
        check(modules.unfinishedFirst().map{it.name}==listOf("missing elective","missing required","full1","full2"))
        check(modules.first().name=="full1")
    }
    test("Outstanding failures exclude electives, passed, current retakes and never taken courses"){
        fun item(id:String)=Course(id,id,3.0,0.0,"")
        val required=item("A100001")
        val courses=mutableListOf(required,required.copy(),item("A100002").copy(elective=true),
            item("A100003"),item("A100004").copy(earned=3.0),item("A100005").copy(projected=true),
            item("A100006"),item("A100007").copy(requiredByPlan=false))
        val group=Module("专业课","","",20.0,3.0,courses)
        val failed=outstandingRequired(listOf(group),courses.map{it.code}.toSet()-"A100006",setOf("A100003"))
        check(failed.single().code=="A100001"&&failed.single().points==3.0)
        check(outstandingRequired(listOf(group.copy(required=2.0)),setOf(required.code),emptySet()).single().points==2.0)
    }
    test("Year includes both semesters and summer, failed credits never advance the ring"){
        fun entry(id:String,term:String,credits:Double)=Course(id,id,credits,credits,term,applied=credits)
        val courses=mutableListOf(entry("a","20253",12.0),entry("b","20261",2.5),
            entry("c","20262",3.0).copy(projected=true),entry("d","20263",1.5))
        val group=Module("专业课","","",28.0,2.0,courses)
        val summary=summarizeCredits(listOf(group),"20262",listOf(Course("e","e",4.0,0.0,"20251")))
        check(summary.completed==12.0&&summary.thisYear==7.0&&summary.failed==4.0)
        check(summary.counted==19.0&&summary.goal==30.0&&summary.remaining==7.0)
        check(summarizeCredits(listOf(group),"",emptyList()).thisYear==null)
    }
    test("Unreleased marks are not failures and later passing grades clear old attempts"){
        fun row(term:String,code:String,score:String,gpa:String)="""
            <tr><td>$term</td><td>$code</td><td>课程</td><td class="tj-xf">3</td>
            <td>$score</td><td class="tj-cjjd">$gpa</td><td><input class="choose" checked></td></tr>"""
        val marks="<table id='bzyTable'><tr><th>学期</th><th>课程编号</th><th>名称</th><th>学分</th><th>成绩</th><th>绩点</th></tr>"+
            row("20251","A100001","55","0")+row("20252","A100001","80","3")+
            row("20261","A100002","未出","0")+row("20261","A100003","不及格","0")+"</table>"
        val failed=mutableSetOf<String>()
        val passed=grades(marks,failed)
        check(passed.keys==setOf("A100001")&&failed==setOf("20251:A100001","20261:A100003"))
    }
    test("Gray segments are bounded by both remaining credits and available other quota"){
        fun progress(run:Int,other:Int)=parseProgress(j("totalCountNeed" to 36,
            "otherCountNeed" to 8,"raceExamTime" to run,"otherExamTime" to other))
        val seven=progress(22,7)
        check(seven.remaining==7&&seven.availableOtherSegments==1&&seven.runOnlySegments==6)
        val two=progress(33,1)
        check(two.remaining==2&&two.availableOtherSegments==2&&two.runOnlySegments==0)
        check(progress(14,8).availableOtherSegments==0)
        check(progress(38,0).availableOtherSegments==0)
        for(run in 0..40)for(other in 0..10){
            val p=progress(run,other)
            check(p.availableOtherSegments in 0..p.remaining&&p.runOnlySegments>=0)
            check(p.filled+p.availableOtherSegments+p.runOnlySegments==p.goal)
        }
    }
    test("Home shows only the compact attendance state"){
        check(compactAttendance("已签到")=="已考勤")
        check(compactAttendance("待签到")=="待考勤")
        check(compactAttendance("未发布签到")=="未发布")
        check(compactAttendance("考勤未同步")=="未同步")
        check(compactAttendance("缺勤")=="缺勤")
    }
    val monday=LocalDate.parse("2026-09-07")
    test("Dynamic ring and capped other activities exclude extra sessions"){
        val data=j("totalCountNeed" to "36","raceCountNeed" to 28,"raceExamTime" to 14,
            "otherExamTime" to 8,"otherAttachTime" to 3,"raceAttachTime" to 1)
        val p=parseProgress(data)
        check(p.goal==36&&p.remaining==14&&p.capped&&p.otherLimit==8&&p.extra==4)
        check(p.runSegments==14&&p.otherSegments==8)
        val more=parseProgress(data.put("otherExamTime",12))
        check(more.otherSegments==8&&more.remaining==14)
        check(parseProgress(data.put("examTime",36)).remaining==0)
        rejects{parseProgress(data.put("raceExamTime",-1))}
        rejects{parseProgress(J())}
    }
    test("Different semester goals and no requirement"){
        val p=parseProgress(j("raceCountNeed" to 20,"otherCountNeed" to 4,
            "raceExamTime" to 18,"otherExamTime" to 2))
        check(p.goal==24&&p.remaining==4&&!p.capped)
        check(parseProgress(j("totalCountNeed" to 0,"otherCountNeed" to 0,
            "raceExamTime" to 0,"otherExamTime" to 0)).filled==0)
    }
    val lesson=lesson(monday,"08:00","09:40","数学","二教")
    test("Only current classes, inclusive start and exclusive end"){
        val exam=lesson(monday,"08:30","10:30","英语","","考试")
        val events=listOf(lesson,exam)
        check(currentLesson(events,monday.atTime(7,59))==null)
        check(currentLesson(events,monday.atTime(8,0))===lesson)
        check(currentLesson(events,monday.atTime(9,39))===lesson)
        check(currentLesson(events,monday.atTime(9,40))==null)
        check(currentLesson(events,monday.plusDays(1).atTime(8,0))==null)
    }
    test("Rollcalls respect course and lesson time including finished attendance"){
        val other=j("course_id" to 222,"student_status" to "on_call","course_title" to "数学")
        val live=j("course_id" to 123,"student_status" to "absent")
        val completed=j("rollcall_time" to "2026-09-07 08:30","student_status" to "on_call_fine","rollcall_status" to "finished")
        check(lessonCheck(lesson,"123",listOf(live),emptyList())=="待签到")
        check(lessonCheck(lesson,"123",listOf(other),listOf(completed))=="已签到")
        check(lessonCheck(lesson,"123",emptyList(),listOf(completed.put("student_status","absent")))=="缺勤")
        check(lessonCheck(lesson,"123",listOf(other),listOf(completed.put("rollcall_time","2026-09-06 08:30")))=="未发布签到")
        check(lessonCheck(lesson,null,emptyList(),null)=="课程未匹配")
        check(lessonCheck(lesson,"123",emptyList(),null)=="考勤未同步")
        check(lessonCheck(lesson,"123",emptyList(),listOf(J()))=="考勤待核对")
    }
    test("Nearest future assignment excludes ordinary todos and overdue work"){
        val items=listOf(Work(schoolName,"past","",9),Work(schoolName,"notice","",11,status="待办"),
            Work(rainName,"later","",28),Work(cxName,"first","",12))
        check(nearestWork(items,10)?.title=="first")
        check(nearestWork(items,12)?.title=="later")
        check(nearestWork(items,28)==null)
        check(nearestWork(items+Work(cxName,"undated","",null),28)?.title=="undated")
    }
    test("Account schedules are isolated from manual lessons"){
        check(academicKey(" 12345 ")==academicKey("12345"))
        check(academicKey("12345")!=academicKey("54321"))
        check(academicKey("")!="manual")
    }
    val courses=listOf(j("id" to 1,"name" to "数学"),j("id" to 2,"name" to "物理"))
    val task=j("id" to 7,"title" to "练习")
    val todo=j("id" to 7,"course_id" to 1,"type" to "homework","due_at" to "2026-9-8 9:20","is_locked" to true)
    test("Merge by course, type and activity, preserving deadline and lock"){
        val all=mergeTodos(courses,mapOf("1" to listOf(task),"2" to listOf(task)),listOf(todo,todo,
            j("course_id" to 1,"id" to 7,"type" to "quiz"),j("course_id" to 3,"id" to 5),j("course_id" to 1)))
        check(all.size==3)
        val w=all.single{it.course=="数学"&&it.activity!=null}
        check(w.title=="练习"&&w.activity!!.getBoolean("is_locked")&&display(w.due!!)=="2026-09-08 09:20")
        check(all.single{it.status=="待办"}.activity==null)
        check(!task.has("course_id"))
    }
    test("Submitted work stays hidden even with a stale todo"){
        check(mergeTodos(courses,mapOf("1" to listOf(j("id" to 7,"submitted" to true))),listOf(todo)).isEmpty())
    }
    test("Platform filter and deadlines, undated last"){
        val works=listOf(Work(schoolName,"a","",null),Work(cxName,"b","",5),Work(rainName,"c","",2))
        check(orderedWorks(works,listOf(schoolName,cxName,rainName)).map{it.title}==listOf("c","b","a"))
        check(orderedWorks(works,listOf(cxName)).single().title=="b")
        check(pending("逾期，未提交")&&!pending("已完成"))
    }
    test("China time and strict dates"){
        check(stamp("2026-09-07T00:00:00Z")==stamp("2026/9/7 8:00"))
        check(stamp("2026-02-29")==null&&stamp("2026-12-01 25:00")==null)
        check(stamp("2026-09-07")!=null)
    }
    test("Card keeps only six newest records and balances in reverse chronological order"){
        val input=(1..9).joinToString("\n"){"2026-12-0$it 10:00,食堂,-3.50,$it.10"}
        val recent=statement(input)
        check(recent.size==6&&recent.first().balance.toString()=="9.10")
        check(recent.last().date=="2026-12-04 10:00")
        check(importBillFile(input.byteInputStream())==recent)
        val online=j("current" to 1,"pages" to 3,"rows" to A((1..9).map{
            j("time" to "2026-12-0$it","title" to if(it in listOf(1,9))"购电" else "消费","amount" to "-1.00")
        }))
        check(cardPage(online,CardKind.ALL).size==6)
        check(cardPage(online,CardKind.POWER).single().date=="2026-12-09")
        rejects{cardPage(online.put("current",2),CardKind.ALL)}
    }
    test("Card imports pipe tables, water transaction types and electricity"){
        val list=statement("| 时间 | 金额 | 设备 | 商户 | 余额 |\n| --- | --- | --- | --- | --- |\n| 2026-12-08 09:20 | -0.30 | 0000001234 | 示例楼 | 33.00 |")
        check(list.single().deviceTail=="1234"&&list.single().kind==CardKind.WATER)
        check(list.single().amount.toPlainString()=="-0.30")
        check(statement("2026-12-01,\"电费,预付\",-20").single().kind==CardKind.POWER)
        for((key,title) in mapOf("1015" to "洗澡热水","1018" to "直饮水","1020" to "呱呱直饮水")){
            val data=j("time" to "2026-12-08 09:00","transcode" to key,"amount" to "-0.23")
            for(field in listOf("records","list","rows")){
                val sample=j("data" to j(field to A().put(data)))
                check(statement(sample.toString()).single().title==title)
            }
        }
        rejects{statement("2026-11-31,购电,1\n2026-12-01,购电,-1")}
        rejects{statement("2026-12-11 24:00,热水,-1")}
    }
    test("Water QR validation and three independent encrypted device slots"){
        val a=WaterDevice("00001234","洗澡")
        check(waterDeviceNumber("?deviceName=00001234")==a.number)
        check(waterDeviceNumber("https://example.org/water?deviceName=00001234")==a.number)
        check(waterDeviceNumber("?deviceName=00001234&deviceName=777777")==null)
        check(waterDeviceNumber("javascript:bad?deviceName=00001234")==null)
        check(waterDeviceNumber("arbitrary text 00001234")==null)
        val one=changeDevice(J(),0,a)
        rejects{changeDevice(one,3,a)}
        rejects{changeDevice(one,1,a)}
        rejects{changeDevice(one,0,WaterDevice("bad","水"))}
        val three=changeDevice(changeDevice(one,1,WaterDevice("00005678","饮水")),2,WaterDevice("00009123","热水"))
        check(three.length()==3&&savedDevice(J(three.toString()),0)==a)
        val two=changeDevice(three,1,null)
        check(savedDevice(two,1)==null&&savedDevice(two,2)?.label=="热水")
        check(savedDevice(changeDevice(two,0,a.copy(label="浴室")),0)?.label=="浴室")
        check(savedDevice(three,1)?.label=="饮水")
    }
    test("Missing or invalid water orders cannot enable a new order"){
        fun sample(vararg keys:String)=j("status" to 0,"item" to j("data" to A(keys.map{j("ordersn" to it)})))
        check(waterOrders(sample()).isEmpty())
        check(waterOrders(sample("A-1","A-1","B2"))==listOf("A-1","B2"))
        rejects{waterOrders(sample(""))}
        rejects{waterOrders(sample("A-1").put("status",1))}
        rejects{waterOrders(J())}
    }
    test("Campus card import, totals and invalid rows"){
        val a=statement("日期,项目,金额,余额\n2026-10-01,食堂,-8.50,21.50\n2026-10-02 09:00，充值，+5，26.50")
        check(a.first().balance.toString()=="26.50"&&a.sumOf{it.amount}.toPlainString()=="-3.50")
        rejects{statement("2026-11-31,食堂,1")}
        rejects{statement("2026-10-01,食堂,-0.005")}
        rejects{statement(List(501){"2026-10-01,食堂,-1"}.joinToString("\n"))}
    }
    fun grid(content:String)="""<div id="kbStuTabs-table"><table><tr><th>1-2节</th><td>$content</td>${"<td></td>".repeat(6)}</tr></table></div>"""
    test("Course mask, title, room and duration"){
        val block="""<div class="kbTd" zc="1010">A100001-高等数学<br>地点：二教<br>连续3节<br>2学分</div>"""
        val result=parseCourses(grid(block+block),monday)
        check(result.map{it.s("day")}==listOf("2026-09-07","2026-09-21"))
        check(result.all{it.s("end")=="11:00"&&it.s("title")=="高等数学"&&it.s("place")=="二教"})
    }
    test("Odd weeks and unrecognized grids"){
        val result=parseCourses(grid("""<div class="kbTd">A100001-高等数学 1-6周(单周)</div>"""),monday)
        check(result.size==3&&result.last().s("day")=="2026-10-05")
        rejects{parseCourses(grid("请重新登录"),monday)}
    }
    test("Exams by week, explicit date, duplicates and invalid time"){
        val row="<tr><td>A100001-数学</td><td>第2周</td><td>周三</td><td>9:00-11:00</td></tr>"
        val table="<table><tr><th>课程名</th><th>周次</th><th>星期</th><th>考试时间</th></tr>$row$row</table>"
        check(parseExams(table,monday).single().s("day")=="2026-09-16")
        check(parseExams(table.replace("第2周","2026年12月8日"),monday).single().s("day")=="2026-12-08")
        rejects{parseExams(table.replace("11:00","27:00"),monday)}
        rejects{parseExams("没有登录权限",monday)}
    }
    test("Credit limits, repeated courses and annual requirements"){
        val c=Course("A100001","数学",3.0,3.0,"20261",offered="1,4,5,7")
        val m=Module("必修课","基础","",2.0,1.0,mutableListOf(c,c.copy()))
        applyCredits(listOf(m),emptyMap(),emptyMap(),"20261")
        check(m.earned==2.0&&m.gap(false)==0.0&&m.gap(true)==1.0)
        check(dueThisYear(c,4,"")&&!dueThisYear(c,3,""))
        check(dueThisYear(c.copy(offered="S3"),3,""))
        rejects{grades("请登录",mutableSetOf())}
    }
    test("Enrollment keeps zero credits and excludes withdrawn courses"){
        val html="""2026-2027学年第1学期<div class="kbTd">A100001-数学 .0学分</div>
            <table><tr><th>课程号-课程名</th><th>选课状态</th></tr>
            <tr><td>A100001-数学</td><td>正常</td></tr><tr><td>A100002-体育</td><td>退选</td></tr></table>"""
        check(enrollment(html,"20261").second.single().third==0.0)
        rejects{enrollment(html,"20252")}
    }
    test("Power quote and unsupported pricing"){
        val data=j("stationRateVO" to j("priceMode" to "byEnergy"),
            "stationPowerPriceVO" to A(listOf(j("price" to "0.5","servicePrice" to "0.15"))))
        check(quotePrice("1",data,3).cents==60L)
        rejects{quotePrice("1",data,24)}
        rejects{quotePrice("1",data.put("stationRateVO",J()),3)}
    }
    println("PASS $count test groups")
}

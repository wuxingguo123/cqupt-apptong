package cn.cqupt.apptong

import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.location.Location
import android.location.LocationManager
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class AttendanceTest{
    private val app get()=RuntimeEnvironment.getApplication()
    private val main get()=shadowOf(Looper.getMainLooper())
    private val item=CheckIn(schoolName,"52","示例课程","雷达",null,"待签到",true,schoolUser="17")
    private fun gps():LocationManager{
        shadowOf(app).grantPermissions(ACCESS_COARSE_LOCATION,ACCESS_FINE_LOCATION)
        val manager=app.getSystemService(LocationManager::class.java)!!
        shadowOf(manager).setLocationEnabled(true)
        shadowOf(manager).setProviderEnabled(LocationManager.GPS_PROVIDER,true)
        return manager
    }
    private fun location()=Location(LocationManager.GPS_PROVIDER).apply{
        latitude=0.001;longitude=0.002;accuracy=10f
        time=System.currentTimeMillis()
        elapsedRealtimeNanos=SystemClock.elapsedRealtimeNanos()
    }
    private fun View.labels():List<TextView> = when(this){
        is TextView->listOf(this)
        is ViewGroup->(0 until childCount).flatMap{getChildAt(it).labels()}
        else->emptyList()
    }
    private fun View.label(text:String)=labels().firstOrNull{it.text.toString()==text}
        ?:error("Missing $text in ${labels().map{it.text}}")

    @Test fun navigationAndActivityRecreationKeepTheSameSessionOwner(){
        val first=Robolectric.buildActivity(MainActivity::class.java).setup()
        val owner=first.get().sessions
        assertTrue(owner.card.begin())
        assertFalse(owner.card.begin())
        owner.card.end()
        val client=CardClient().apply{sid="local-test-only"}
        owner.card.attach(client)
        first.get().go{first.get().page("测试页面")}
        first.get().onBackPressed()
        assertSame(client,owner.card.current())
        first.pause().stop().destroy()
        val next=Robolectric.buildActivity(MainActivity::class.java).setup()
        try{
            assertSame(owner.campus,next.get().attendanceSession)
            assertSame(client,next.get().sessions.card.current())
            owner.card.remove(client)
            assertNull(next.get().sessions.card.current())
        }finally{next.pause().stop().destroy()}
    }
    @Test fun cardScreenHasThreeSlotsSixLatestEntriesAndAnExplicitLogin(){
        val controller=Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity=controller.get()
        try{
            val sample=statement((1..8).joinToString("\n"){"2026-12-0$it 12:30,示例商户$it,-0.20,$it.00"})
            activity.go{activity.campusCard(sample)}
            main.idle()
            val labels=activity.body.labels()
            assertEquals(3,labels.count{it.text.startsWith("导入设备 ")})
            assertEquals(6,labels.count{it.text.startsWith("示例商户")})
            assertFalse(labels.any{it.text=="示例商户1"||it.text=="示例商户2"})
            activity.body.label("一卡通登录  ›").performClick()
            main.idle()
            if (!cardGatewayConfigured()) {
                val offline = activity.body.labels()
                assertTrue(offline.any { it.text.contains("未配置一卡通网关") })
                assertFalse(offline.any { it is android.widget.EditText || it.text == "登录" })
                return
            }
            assertTrue(activity.body.label("登录").isEnabled)
            val password=activity.body.labels().single{it.hint=="一卡通密码"}
            assertTrue(password.isEnabled)
            assertTrue(password.text.isEmpty())
            assertFalse(activity.body.labels().any{it.text=="仅保存卡号"})
        }finally{controller.pause().stop().destroy()}
    }

    @Test fun onlyANewForegroundFixCanBeConfirmedAndItExpires(){
        val manager=gps()
        var result:RadarPosition?=null
        val request=RadarPosition.Request(app){value,_->result=value}
        request.start()
        request.onLocationChanged(location().apply{accuracy=800f})
        request.onLocationChanged(location().apply{elapsedRealtimeNanos-=10_000_000_000L})
        assertNull(result)
        shadowOf(manager).simulateLocation(location())
        main.idle()
        val position=requireNotNull(result)
        var writes=0
        var signed=false
        fun submit()=submitPersonalCheckIn(item,"","test-device",position){path,body->
            when(path){
                "profile"->j("id" to 17)
                currentRollcalls->j("rollcalls" to A().put(j("rollcall_id" to 52,"source" to "radar",
                    "course_title" to "示例课程","status" to if(signed)"on_call" else "absent")))
                else->{
                    writes++
                    assertEquals("rollcall/52/answer",path)
                    assertEquals(0.001,body!!.getDouble("lat"),1e-9)
                    assertEquals(0.002,body.getDouble("lon"),1e-9)
                    signed=true
                    J()
                }
            }
        }
        assertEquals(SignResult.CONFIRMED,submit())
        assertEquals(SignResult.ALREADY_SIGNED,submit())
        signed=false
        main.idleFor(Duration.ofSeconds(31))
        assertTrue(runCatching{submit()}.isFailure)
        assertEquals(1,writes)
    }

    @Test fun cancelledOrMockFixCannotBeUsed(){
        gps()
        val messages=mutableListOf<String>()
        val request=RadarPosition.Request(app){position,error->assertNull(position);messages.add(error)}
        request.start()
        request.cancel()
        request.onLocationChanged(location())
        assertTrue(messages.isEmpty())
        request.start()
        request.onLocationChanged(location().apply{isMock=true})
        assertTrue(messages.single().contains("模拟"))
        request.start()
        main.idleFor(Duration.ofSeconds(21))
        assertTrue(messages.last().contains("重试"))
    }

    @Test fun dialogWaitsForConfirmationAndDropsThePositionOnPause(){
        val manager=gps()
        val controller=Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity=controller.get()
        try{
            activity.go{activity.attendance()}
            activity.body.label("诊断记录")
            activity.openCheckIn(item)
            main.idle()
            val panel=ShadowDialog.getLatestDialog().window!!.decorView
            panel.label("获取当前位置").performClick()
            main.idle()
            assertFalse(panel.labels().any{it.text=="确认本人签到"})
            shadowOf(manager).simulateLocation(location())
            main.idle()
            panel.label("确认本人签到")
            assertTrue(panel.labels().any{it.text.contains("精度约 10 米")})
            controller.pause().resume()
            main.idle()
            panel.label("获取当前位置")
            assertFalse(panel.labels().any{it.text=="确认本人签到"})
        }finally{controller.pause().stop().destroy()}
    }
}

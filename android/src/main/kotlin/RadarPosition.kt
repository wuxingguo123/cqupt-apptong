@file:Suppress("DEPRECATION")
package cn.cqupt.apptong

import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import kotlin.math.ceil

// Only a foreground system callback can create a position. Neither a map nor a
// timetable nor any text input is a source of coordinates for this client.
class RadarPosition private constructor(private val fix:Location){
    val accuracy get()=ceil(fix.accuracy).toInt()
    val time get()=fix.time
    fun fresh()=SystemClock.elapsedRealtimeNanos()-fix.elapsedRealtimeNanos in 0L..30_000_000_000L

    internal fun answer():J{
        ensure(fresh(),"位置已过期，请重新定位后确认。")
        return j("lat" to fix.latitude,"lon" to fix.longitude)
    }

    class Request(context:Context,private val done:(RadarPosition?,String)->Unit):LocationListener{
        private val manager=context.getSystemService(LocationManager::class.java)
        private val handler=Handler(Looper.getMainLooper())
        private val timeout=Runnable{finish(null,"暂未获得准确位置，请靠近窗边重试或使用畅课。")}
        private var running=false
        private var started=0L

        fun start(){
            if(running)return
            running=true
            started=SystemClock.elapsedRealtimeNanos()
            var listening=false
            for(provider in listOf(LocationManager.GPS_PROVIDER,LocationManager.NETWORK_PROVIDER)){
                try{
                    if(manager?.isProviderEnabled(provider)!=true)continue
                    manager.requestLocationUpdates(provider,1000L,0f,this,Looper.getMainLooper())
                    listening=true
                }catch(_:SecurityException){
                    finish(null,"请允许使用精确位置后重试。")
                    return
                }catch(_:IllegalArgumentException){ /* Provider disappeared. */ }
            }
            if(listening)handler.postDelayed(timeout,20_000)
            else finish(null,"定位服务不可用，请检查系统位置开关。")
        }

        override fun onLocationChanged(location:Location){
            if(!running||location.elapsedRealtimeNanos<started)return
            if(location.isFromMockProvider){
                finish(null,"本次定位来自模拟来源，请使用设备实际位置。")
                return
            }
            if(!location.hasAccuracy()||location.accuracy !in 0.01f..100f||
                location.latitude !in -90.0..90.0||location.longitude !in -180.0..180.0)return
            val position=RadarPosition(Location(location))
            if(position.fresh())finish(position,"")
        }
        override fun onProviderEnabled(provider:String){}
        override fun onProviderDisabled(provider:String){}
        override fun onStatusChanged(provider:String?,status:Int,extras:Bundle?){}

        private fun finish(position:RadarPosition?,message:String){
            if(!running)return
            cancel()
            done(position,message)
        }
        fun cancel(){
            if(!running)return
            running=false
            handler.removeCallbacks(timeout)
            runCatching{manager?.removeUpdates(this)}
        }
    }
}

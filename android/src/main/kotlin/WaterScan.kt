package cn.cqupt.apptong

import android.Manifest.permission.CAMERA
import android.app.AlertDialog
import android.content.pm.PackageManager

internal const val WATER_CAMERA_REQUEST=84

internal fun MainActivity.scanWaterDevice(done:(String)->Unit){
    if(waterScan!=null)return
    val scan=WaterScan(this,done)
    waterScan=scan
    scan.start()
}

/** Reading a QR only fills the field. No URL is followed and no order is submitted here. */
internal class WaterScan(private val host:MainActivity,private val done:(String)->Unit){
    private val epoch=host.epoch
    private var paused=false
    private var waiting=false
    private var scanner:ClassroomScanner?=null
    private var dialog:AlertDialog?=null
    private val valid get()=host.waterScan===this&&host.epoch==epoch&&!host.isFinishing
    private fun granted()=host.checkSelfPermission(CAMERA)==PackageManager.PERMISSION_GRANTED
    fun start(){
        if(granted())resume() else{
            waiting=true
            host.requestPermissions(arrayOf(CAMERA),WATER_CAMERA_REQUEST)
        }
    }
    fun permissionResult(){
        waiting=false
        if(!granted()){host.toast("相机未授权，请手动输入设备号");close()}
        else if(!paused)resume()
    }
    fun resume(){
        paused=false
        if(!valid||waiting)return
        if(!granted()){close();return}
        if(scanner!=null){scanner?.start();return}
        val view=ClassroomScanner(host,::decodeWaterCode){value->
            if(valid){
                close()
                val number=value?.let(::waterDeviceNumber)
                if(number==null)host.toast("未识别设备号，请手动输入") else done(number)
            }
        }
        scanner=view
        val frame=android.widget.FrameLayout(host)
        frame.addView(view,android.widget.FrameLayout.LayoutParams(-1,host.dp(270)))
        dialog=AlertDialog.Builder(host).setTitle("扫描水控设备码").setView(frame)
            .setNegativeButton("取消",null).setOnDismissListener{close()}.show()
        view.start()
    }
    fun pause(){paused=true;scanner?.stop()}
    fun close(){
        if(host.waterScan===this)host.waterScan=null
        scanner?.stop();scanner=null
        dialog?.dismiss();dialog=null
    }
}

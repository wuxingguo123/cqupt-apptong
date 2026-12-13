@file:Suppress("DEPRECATION")
package cn.cqupt.apptong

import android.app.Activity
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.hardware.Camera
import android.view.TextureView
import com.google.zxing.BinaryBitmap
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader

fun decodeClassroomFrame(bytes:ByteArray,w:Int,h:Int):String?=runCatching{
    val image=PlanarYUVLuminanceSource(bytes,w,h,0,0,w,h,false)
    QRCodeReader().decode(BinaryBitmap(HybridBinarizer(image))).text
}.getOrNull()

/** Single-frame QR reader. Frames never leave memory and the camera closes on pause. */
internal class ClassroomScanner(private val activity:Activity,
    private val decode:(ByteArray,Int,Int)->String?=::decodeClassroomFrame,
    private val done:(String?)->Unit):
    TextureView(activity),TextureView.SurfaceTextureListener{
    private var camera:Camera?=null
    private var enabled=false
    private var generation=0

    init{surfaceTextureListener=this}
    fun start(){
        enabled=true
        if(isAvailable&&camera==null)openCamera()
    }
    fun stop(){
        enabled=false
        releaseCamera()
    }
    private fun releaseCamera(){
        generation++
        val c=camera?:return
        camera=null
        runCatching{c.setOneShotPreviewCallback(null);c.stopPreview()}
        c.release()
    }
    override fun onSurfaceTextureAvailable(surface:SurfaceTexture,w:Int,h:Int){if(enabled)openCamera()}
    override fun onSurfaceTextureSizeChanged(surface:SurfaceTexture,w:Int,h:Int){}
    override fun onSurfaceTextureUpdated(surface:SurfaceTexture){}
    override fun onSurfaceTextureDestroyed(surface:SurfaceTexture):Boolean{releaseCamera();return true}

    private fun openCamera(){
        val surface=surfaceTexture?:return
        if(camera!=null)return
        try{
            val info=Camera.CameraInfo()
            val id=(0 until Camera.getNumberOfCameras()).first{
                Camera.getCameraInfo(it,info)
                info.facing==Camera.CameraInfo.CAMERA_FACING_BACK
            }
            val c=Camera.open(id)
            camera=c
            val orientation=(info.orientation-activity.windowManager.defaultDisplay.rotation*90+360)%360
            c.setDisplayOrientation(orientation)
            val config=c.parameters
            val size=config.supportedPreviewSizes.minByOrNull{kotlin.math.abs(it.width-1280)+kotlin.math.abs(it.height-720)}!!
            config.setPreviewSize(size.width,size.height)
            config.previewFormat=ImageFormat.NV21
            if(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE in config.supportedFocusModes)
                config.focusMode=Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE
            c.parameters=config
            val ratio=if(orientation%180==0)size.width.toFloat()/size.height else size.height.toFloat()/size.width
            val scale=ratio*height/width
            setTransform(Matrix().apply{setScale(maxOf(1f,scale),maxOf(1f,1/scale),width/2f,height/2f)})
            c.setPreviewTexture(surface)
            c.startPreview()
            nextFrame(c,size.width,size.height,generation)
        }catch(_:Exception){stop();done(null)}
    }
    private fun nextFrame(c:Camera,w:Int,h:Int,token:Int){
        if(camera!==c||generation!=token)return
        c.setOneShotPreviewCallback{bytes,_->
            if(generation!=token)return@setOneShotPreviewCallback
            io.execute{
                val value=decode(bytes,w,h)
                activity.runOnUiThread{
                    if(generation!=token)return@runOnUiThread
                    if(value!=null){stop();done(value)}
                    else postDelayed({nextFrame(c,w,h,token)},100)
                }
            }
        }
    }
}

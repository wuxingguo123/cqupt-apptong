package cn.cqupt.apptong

import android.app.AlertDialog
import android.graphics.BitmapFactory
import android.net.Uri
import android.text.InputFilter
import android.view.Gravity
import android.widget.EditText
import com.google.zxing.BinaryBitmap
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.qrcode.QRCodeReader

private const val slotKey="card-water-slots-v1"
const val slotCount=3
data class WaterDevice(val number:String,val label:String)

fun savedDevice(slots:J,index:Int):WaterDevice?{
    require(index in 0 until slotCount)
    val data=slots.optJSONObject(index.toString())?:return null
    val number=data.s("number")
    if(!number.matches(Regex("[0-9]{6,20}")))return null
    return WaterDevice(number,data.s("label").take(8).ifBlank{"设备 ${index+1}"})
}

fun changeDevice(slots:J,index:Int,device:WaterDevice?):J{
    require(index in 0 until slotCount)
    val updated=J(slots.toString())
    if(device==null)updated.remove(index.toString()) else{
        val label=device.label.trim()
        ensure(device.number.matches(Regex("[0-9]{6,20}")),"设备号应为 6 至 20 位数字")
        ensure(label.length in 1..8&&label.none{it.isISOControl()},"设备名称请填 1 至 8 个字")
        ensure((0 until slotCount).none{it!=index&&savedDevice(slots,it)?.number==device.number},"该设备已在其他位置保存")
        updated.put(index.toString(),j("number" to device.number,"label" to label))
    }
    return updated
}

// Large, high-contrast printed QR modules can defeat the adaptive threshold.
fun decodeWaterCode(gray:ByteArray,w:Int,h:Int):String?=decodeClassroomFrame(gray,w,h)?:runCatching{
    val image=PlanarYUVLuminanceSource(gray,w,h,0,0,w,h,false)
    QRCodeReader().decode(BinaryBitmap(GlobalHistogramBinarizer(image))).text
}.getOrNull()

private fun MainActivity.readWaterImage(uri:Uri):String{
    val options=BitmapFactory.Options().apply{inJustDecodeBounds=true;inSampleSize=1}
    contentResolver.openInputStream(uri)?.use{BitmapFactory.decodeStream(it,null,options)}
    ensure(options.outWidth>0&&options.outHeight>0,"无法读取图片")
    while(maxOf(options.outWidth,options.outHeight)/options.inSampleSize>2000)options.inSampleSize*=2
    options.inJustDecodeBounds=false
    val bitmap=contentResolver.openInputStream(uri)?.use{BitmapFactory.decodeStream(it,null,options)}
        ?:throw Notice("无法读取图片")
    val w=bitmap.width
    val h=bitmap.height
    val gray=ByteArray(w*h)
    try{
        val row=IntArray(w)
        for(y in 0 until h){
            bitmap.getPixels(row,0,w,0,y,w,1)
            for(x in row.indices){
                val rgb=row[x]
                gray[y*w+x]=(((rgb shr 16 and 255)+2*(rgb shr 8 and 255)+(rgb and 255))/4).toByte()
            }
        }
    }finally{bitmap.recycle()}
    val code=decodeWaterCode(gray,w,h)?:throw Notice("未识别二维码，请裁剪后重试或长按设备位扫码")
    return waterDeviceNumber(code)?:throw Notice("未识别水控设备号，请检查二维码")
}

internal fun MainActivity.waterSlots(useDevice:(WaterDevice)->Unit){
    val row=body.box(true,10)
    fun render(){
        row.removeAllViews()
        val slots=vault.get(slotKey)
        for(index in 0 until slotCount){
            val saved=savedDevice(slots,index)
            val name=saved?.label?:"设备 ${index+1}"
            fun save(value:WaterDevice?){
                vault.save(slotKey,changeDevice(vault.get(slotKey),index,value))
                render()
            }
            fun edit(number:String){
                val input=EditText(this).apply{
                    isSingleLine=true;isSaveEnabled=false;filters=arrayOf(InputFilter.LengthFilter(8))
                    hint="例如 宿舍淋浴";setText(name);selectAll();pad(22,12)
                }
                val dialog=AlertDialog.Builder(this).setTitle("设备名称")
                    .setMessage("设备号 $number\n仅保存到本机，不会开启用水。")
                    .setView(input).setNegativeButton("取消",null).setPositiveButton("保存",null).show()
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{
                    runCatching{save(WaterDevice(number,input.text.toString()))}
                        .onSuccess{dialog.dismiss()}.onFailure{input.error=it.hint()}
                }
            }
            fun album(){
                pick("image/*"){uri->
                    load("正在识别设备…",task={runCatching{readWaterImage(uri)}}){result->
                        result.onSuccess{edit(it)}.onFailure{toast(it.hint())}
                    }
                }
            }
            fun manage(){
                val options=mutableListOf("从相册导入","相机扫码")
                if(saved!=null)options.addAll(listOf("重命名","移除设备"))
                choose(name,options){choice->
                    when(choice){
                        0->album()
                        1->scanWaterDevice(::edit)
                        2->edit(saved!!.number)
                        3->confirm("移除本机保存的「$name」？此操作不会结算订单。","移除"){save(null)}
                    }
                }
            }
            row.box(gap=if(index==0)0 else 9,weight=1,fill=white,r=16).apply{
                gravity=Gravity.CENTER;pad(4,14)
                if(saved==null){
                    label("＋",20,purple,true).gravity=Gravity.CENTER
                    label("导入设备 ${index+1}",12,muted,gap=4).gravity=Gravity.CENTER
                }else{
                    label(name,15,purple,true).apply{
                        gravity=Gravity.CENTER;maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.END
                    }
                    label("尾号 "+saved.number.takeLast(4),12,muted,gap=6).gravity=Gravity.CENTER
                }
                action{if(saved==null)album() else useDevice(saved)}
                setOnLongClickListener{manage();true}
            }
        }
    }
    render()
}

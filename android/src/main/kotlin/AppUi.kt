package cn.cqupt.apptong

import android.app.Activity
import android.app.AlertDialog
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

const val purple = 0xff5446e9.toInt()
const val ink = 0xff182340.toInt()
const val muted = 0xff606e88.toInt()
const val teal = 0xff008973.toInt()
const val coral = 0xffce493a.toInt()
const val blue = 0xff1466d6.toInt()
const val paper = 0xfff5f7fc.toInt()
const val white = Color.WHITE
val zone: ZoneId = ZoneId.of("Asia/Shanghai")
fun display(ms:Long)=Instant.ofEpochMilli(ms).atZone(zone).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))

abstract class AppUi : Activity() {
    lateinit var body: LinearLayout
    protected var working = false

    fun dp(n:Int)=(n*resources.displayMetrics.density).toInt()
    fun View.pad(x:Int,y:Int=x){setPadding(dp(x),dp(y),dp(x),dp(y))}
    fun rect(fill:Int,r:Int=18)=GradientDrawable().apply{ setColor(fill);cornerRadius=dp(r).toFloat() }
    fun View.action(click:()->Unit){
        foreground=RippleDrawable(ColorStateList.valueOf(0x226459ef),null,rect(white,16))
        isFocusable=true
        setOnClickListener{ if(!working&&isAttachedToWindow)click() }
    }
    fun <T:View> LinearLayout.put(v:T,gap:Int=0,weight:Int=0,h:Int=-2):T {
        val vertical=orientation==LinearLayout.VERTICAL
        val params=LinearLayout.LayoutParams(if(weight>0) 0 else if(vertical) -1 else -2,if(h>0)dp(h) else h,weight.toFloat())
        if(vertical)params.topMargin=dp(gap) else params.marginStart=dp(gap)
        addView(v,params)
        return v
    }
    fun LinearLayout.box(horizontal:Boolean=false,gap:Int=0,weight:Int=0,fill:Int=0,padding:Int=0,r:Int=18):LinearLayout =
        put(LinearLayout(this@AppUi).apply {
            orientation=if(horizontal)LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            if(horizontal)gravity=Gravity.CENTER_VERTICAL
            if(fill!=0)background=rect(fill,r)
            pad(padding)
        },gap,weight)
    fun LinearLayout.label(value:String,size:Int=15,color:Int=ink,bold:Boolean=false,gap:Int=0,weight:Int=0)=
        put(TextView(this@AppUi).apply{
            text=value;textSize=size.toFloat();setTextColor(color);includeFontPadding=false
            if(bold)typeface=Typeface.create("sans-serif-medium",Typeface.BOLD)
            setLineSpacing(dp(2).toFloat(),1f)
        },gap,weight)
    fun section(title:String){body.label(title,17,ink,true,22)}
    fun note(value:String,color:Int=muted)=body.label(value,14,color,false,10)
    fun LinearLayout.btn(title:String,primary:Boolean=false,weight:Int=0,click:()->Unit):TextView {
        val v=label(title,15,if(primary)white else purple,true,if(orientation==0 && childCount==0)0 else 8,weight)
        v.apply{gravity=Gravity.CENTER;pad(10,12);minimumHeight=dp(46);background=rect(if(primary)purple else 0xffebeaff.toInt(),14);action(click)}
        return v
    }
    fun confirm(msg:String,ok:String="确认",then:()->Unit){
        AlertDialog.Builder(this).setMessage(msg).setNegativeButton("取消",null)
            .setPositiveButton(ok){_,_->if(!working)then()}.show()
    }
    fun choose(title:String,items:List<String>,then:(Int)->Unit){
        AlertDialog.Builder(this).setTitle(title).setItems(items.toTypedArray()){_,i->then(i)}.show()
    }
}

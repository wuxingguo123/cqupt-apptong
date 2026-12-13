package cn.cqupt.apptong

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout

private val completedColor=0xff00ad90.toInt()
private val yearColor=0xff6455ed.toInt()
private val failedColor=0xfff16a5d.toInt()
private val unusedColor=0xffe6ebf5.toInt()

data class CreditSummary(val goal:Double,val completed:Double,val thisYear:Double?,val failed:Double){
    val counted get()=completed+(thisYear?:0.0)
    val remaining get()=(goal-counted-failed).coerceAtLeast(0.0)
}

fun Course.inYear(term:String):Boolean{
    val year=term.take(4)
    return year.length==4&&this.term.startsWith(year)&&this.term.drop(4) in listOf("1","2","3","01","02","03")
}

fun summarizeCredits(modules:List<Module>,term:String,outstanding:List<Course>):CreditSummary{
    val classes=modules.flatMap{it.courses}.filter{it.applied>0}
    val dated=term.matches(Regex("20[0-9]{2}0?[123]"))
    val current=if(dated)classes.filter{it.inYear(term)}.sumOf{it.applied} else null
    return CreditSummary(modules.sumOf{it.total},classes.sumOf{it.applied}-(current?:0.0),current,
        outstanding.sumOf{it.points})
}

private class CreditRing(context:Context,summary:CreditSummary):View(context){
    private val brush=Paint(Paint.ANTI_ALIAS_FLAG).apply{style=Paint.Style.STROKE}
    private val bounds=RectF()
    private val parts=listOf(
        completedColor to summary.completed,
        yearColor to (summary.thisYear?:0.0),
        failedColor to summary.failed,
        unusedColor to summary.remaining
    ).filter{it.second>0.000001}
    private val total=parts.sumOf{it.second}

    override fun onDraw(canvas:Canvas){
        val size=minOf(width,height).toFloat()
        val radius=size*.445f
        brush.strokeWidth=size*.102f
        bounds.set(width/2f-radius,height/2f-radius,width/2f+radius,height/2f+radius)
        var start=-90f
        for((color,points) in parts){
            val sweep=(360*points/total).toFloat()
            val gap=if(parts.size==1)0f else minOf(2f,sweep*.20f)
            brush.color=color
            canvas.drawArc(bounds,start+gap/2,sweep-gap,false,brush)
            start+=sweep
        }
    }
}

internal fun MainActivity.creditRing(summary:CreditSummary,details:()->Unit,history:()->Unit,
                                     failed:()->Unit,current:()->Unit){
    val small=resources.configuration.screenWidthDp<360||resources.configuration.fontScale>1.25f
    val panel=body.box(true,12,fill=white,padding=if(small)10 else 16,r=22)
    val size=dp(if(small)104 else 130)
    val ring=FrameLayout(this)
    panel.addView(ring,LinearLayout.LayoutParams(size,size))
    ring.addView(CreditRing(this,summary),FrameLayout.LayoutParams(-1,-1))
    val center=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;gravity=Gravity.CENTER}
    ring.addView(center,FrameLayout.LayoutParams(size*7/10,size*7/10,Gravity.CENTER))
    center.label(summary.counted.f(),28,ink,true).apply{
        gravity=Gravity.CENTER
        maxLines=1
        height=size*30/100
        setAutoSizeTextTypeUniformWithConfiguration(11,29,1,TypedValue.COMPLEX_UNIT_SP)
    }
    center.label("/ ${summary.goal.f()} 学分",12,muted).apply{
        gravity=Gravity.CENTER
        maxLines=1
        height=size*17/100
        setAutoSizeTextTypeUniformWithConfiguration(9,13,1,TypedValue.COMPLEX_UNIT_SP)
    }
    ring.contentDescription="预计计入 ${summary.counted.f()} / ${summary.goal.f()} 学分，查看明细"
    ring.action(details)
    val legend=panel.box(gap=if(small)10 else 20,weight=1)
    fun row(color:Int,name:String,value:Double?,click:()->Unit){
        val row=legend.box(true)
        row.minimumHeight=dp(44)
        row.action(click)
        row.addView(View(this).apply{background=rect(color,4)},LinearLayout.LayoutParams(dp(8),dp(8)))
        row.label(name,if(small)13 else 14,muted,gap=8,weight=1)
        row.label(value?.f()?:"—",18,ink,true,gap=4)
        row.contentDescription=name+"，"+(value?.let{it.f()+" 学分"}?:"学年未确认")
    }
    row(completedColor,if(summary.thisYear==null)"已修学分" else "往年已修",summary.completed,history)
    row(failedColor,"必修待补",summary.failed,failed)
    row(yearColor,"本学年",summary.thisYear,current)
}

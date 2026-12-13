package cn.cqupt.apptong

import android.view.Gravity
import android.view.View
import android.widget.LinearLayout

data class CheckIn(val platform:String,val id:String,val course:String,val method:String,
                   val time:Long?,val state:String,val live:Boolean,
                   val pageUrl:String?=null,val endsAt:Long?=null,val schoolUser:String?=null,
                   val teacher:String="",val room:String="",val courseId:String=""){
    fun actionable(now:Long)=live&&state in setOf("待签到","签到进行中")&&
        (time==null||time<=now)&&(endsAt==null||now<endsAt)&&id.matches(Regex("[1-9][0-9]*"))
}

fun AppUi.checkRows(items:List<CheckIn>,onDetail:((CheckIn)->Unit)?=null,openCheckIn:(CheckIn)->Unit){
    if(items.isEmpty())return
    val group=body.box(gap=10,fill=white)
    for((i,item) in items.withIndex()){
        if(i>0)group.addView(View(this).apply{setBackgroundColor(paper)},
            LinearLayout.LayoutParams(-1,dp(1)).apply{marginStart=dp(16);marginEnd=dp(16)})
        val row=group.box(true).apply{pad(16,13)}
        row.box(weight=1).apply{
            label(item.course,16,ink,true)
            val time=if(item.live)item.endsAt?.let{display(it).takeLast(5)+" 截止"} else item.time?.let{display(it).drop(5)}
            val detail=listOfNotNull(item.platform,item.method,time).filter{it.isNotBlank()}.joinToString("  ·  ")
            label(detail,13,muted,gap=5)
        }
        val now=System.currentTimeMillis()
        val enabled=item.actionable(now)
        val state=if(item.live&&item.endsAt!=null&&item.endsAt<=now&&!enabled&&
            item.state in setOf("待签到","签到进行中"))"已结束" else item.state
        val color=when(state){"待签到","缺勤","早退","迟到","迟到且早退"->coral;"已签到","已请假"->teal;else->muted}
        row.label(if(enabled)"去签到" else state,13,if(enabled)white else color,true,8).apply{
            background=rect(if(enabled)purple else (color and 0xffffff) or 0x14000000,9)
            gravity=Gravity.CENTER;pad(10,6)
        }
        if(enabled)row.action{openCheckIn(item)}
        else if(onDetail!=null)row.action{onDetail(item)}
    }
}

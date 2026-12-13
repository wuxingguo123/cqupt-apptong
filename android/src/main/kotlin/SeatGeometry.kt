package cn.cqupt.apptong

import kotlin.math.*

data class PlanBox(val left:Float,val top:Float,val width:Float,val height:Float){
    val right get()=left+width
    val bottom get()=top+height
}

fun fitImage(w:Float,h:Float,imageWidth:Int,imageHeight:Int):PlanBox{
    require(w>0&&h>0&&imageWidth>0&&imageHeight>0)
    val scale=min(w/imageWidth,h/imageHeight)
    val x=imageWidth*scale
    val y=imageHeight*scale
    return PlanBox((w-x)/2,(h-y)/2,x,y)
}

fun J.dimension(key:String,fallback:Float)=optDouble(key).toFloat().takeIf{it.isFinite()&&it>0}?:fallback

data class SeatPoint(val seat:J,val x:Float,val y:Float,val width:Float,val height:Float,val angle:Float){
    val id=seat.s("id")
    val number=seat.s("seat_number")
    val radius=min(width,height)*.37f
}

fun seatPoints(seats:List<J>,w:Float,h:Float)=seats.mapNotNull{s->
    val sw=s.dimension("width",34f)
    val sh=s.dimension("height",28f)
    val x=s.optDouble("position_x").toFloat()+sw/2
    val y=s.optDouble("position_y").toFloat()+sh/2
    val rotation=s.optDouble("rotation",0.0).toFloat().takeIf{it.isFinite()}?:0f
    if(!x.isFinite()||!y.isFinite()||x !in 0f..w||y !in 0f..h||s.s("id").isEmpty()||
        s.s("seat_number").isEmpty()||sw>w||sh>h)null else SeatPoint(s,x,y,sw,sh,rotation)
}

// Hit areas follow the painted markers. Never snap an aisle tap to a nearby chair.
fun seatAt(points:List<SeatPoint>,x:Float,y:Float):SeatPoint?{
    var best:SeatPoint?=null
    var distance=Float.POSITIVE_INFINITY
    var tied=false
    for(p in points){
        val delta=hypot(x-p.x,y-p.y)
        if(delta>p.radius*1.2f)continue
        if(delta<distance-.01f){best=p;distance=delta;tied=false}
        else if(abs(delta-distance)<=.01f)tied=true
    }
    return if(tied)null else best
}

fun regionSeats(payload:J,cycle:Boolean):List<J>{
    val list=payload.getJSONArray("seats").objects().filter{
        it.s("device_type")=="seat"&&(!cycle||it.optInt("type")==2)
    }
    ensure(list.all{it.s("id").isNotBlank()&&it.s("seat_number").isNotBlank()}&&
        list.distinctBy{it.s("id")}.size==list.size,"座位编号异常，请刷新区域。")
    return list
}

fun canBookSeat(seat:J,eligible:Boolean,cycle:Boolean):Boolean{
    val available=when(seat.s("is_available").lowercase()){
        "true","1"->true
        ""->cycle&&seat.isNull("is_available")
        else->false
    }
    return seat.s("device_type")=="seat"&&seat.optInt("status")==1&&available&&
        (!cycle||seat.optInt("type")==2)&&(seat.optInt("type")!=2||eligible)
}

package cn.cqupt.apptong

import android.graphics.*
import android.view.*
import kotlin.math.*

internal class SeatMap(private val ctx:MainActivity,private val region:J,
                       private val free:(J)->Boolean,private val choose:(J)->Unit):View(ctx){
    private val brush=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val bitmapBrush=Paint(Paint.FILTER_BITMAP_FLAG)
    private val floor=region.length()==0
    private val w=region.dimension("layout_width",892f)
    private val h=region.dimension("layout_height",700f)
    private var image:Bitmap?=null
    private var points=emptyList<SeatPoint>()
    private var activeId=""
    private var photo=PlanBox(0f,0f,w,h)
    private var scale=1f
    private var tx=0f
    private var ty=0f
    private val base get()=min(width/photo.width,height/photo.height)
    private val ratio get()=base*scale
    private var moved=false
    private var pendingFocus=""

    init{setBackgroundColor(Color.WHITE);contentDescription="座位图，轻点放大，拖动或双指缩放"}

    fun updateImage(bitmap:Bitmap){
        image=bitmap
        photo=fitImage(w,h,bitmap.width,bitmap.height)
        if(activeId.isNotBlank())focus(activeId) else adjust()
    }
    fun updateSeats(seats:List<J>){
        points=seatPoints(seats,w,h)
        if(points.none{it.id==activeId})activeId=""
        invalidate()
    }
    private fun adjust(){
        val r=ratio
        tx=if(width+.01f>=photo.width*r)(width-w*r)/2 else tx.coerceIn(width-photo.right*r,-photo.left*r)
        ty=if(height+.01f>=photo.height*r)(height-h*r)/2 else ty.coerceIn(height-photo.bottom*r,-photo.top*r)
        invalidate()
    }
    fun reset(){scale=1f;tx=0f;ty=0f;activeId="";pendingFocus="";adjust()}
    fun focus(id:String):Boolean{
        val point=points.find{it.id==id}?:return false
        if(width==0||height==0){pendingFocus=id;return true}
        activeId=id
        scale=max(scale,ctx.dp(23)/(point.radius*2*base)).coerceIn(1f,10f)
        tx=width/2f-point.x*ratio
        ty=height/2f-point.y*ratio
        adjust()
        return true
    }
    fun magnify(factor:Float,x:Float=width/2f,y:Float=height/2f){
        val old=scale
        scale=(scale*factor).coerceIn(1f,10f)
        tx=x-(x-tx)*scale/old;ty=y-(y-ty)*scale/old
        adjust()
    }
    override fun onSizeChanged(a:Int,b:Int,c:Int,d:Int){
        adjust()
        if(pendingFocus.isNotBlank()){focus(pendingFocus);pendingFocus=""}
    }
    private val zoom=ScaleGestureDetector(ctx,object:ScaleGestureDetector.SimpleOnScaleGestureListener(){
        override fun onScale(detector:ScaleGestureDetector):Boolean{
            moved=true
            magnify(detector.scaleFactor,detector.focusX,detector.focusY)
            return true
        }
    })
    private val drag=GestureDetector(ctx,object:GestureDetector.SimpleOnGestureListener(){
        override fun onDown(e:MotionEvent)=true
        override fun onScroll(a:MotionEvent?,b:MotionEvent,dx:Float,dy:Float):Boolean{
            moved=true
            if(!zoom.isInProgress){tx-=dx;ty-=dy;adjust()}
            return true
        }
        override fun onSingleTapUp(e:MotionEvent):Boolean{
            if(moved||floor)return true
            val p=seatAt(points,(e.x-tx)/ratio,(e.y-ty)/ratio)
            if(p==null){
                if(scale<2f)magnify(2f,e.x,e.y)
                return true
            }
            performClick()
            if(p.radius*ratio<ctx.dp(8)&&scale<10f){
                focus(p.id)
                ctx.toast("已放大 ${p.number} 号，轻点座位查看详情")
            }else{
                activeId=p.id;invalidate();choose(p.seat)
            }
            return true
        }
    })
    override fun performClick():Boolean{super.performClick();return true}
    override fun onTouchEvent(e:MotionEvent):Boolean{
        if(e.actionMasked==MotionEvent.ACTION_DOWN)moved=false
        if(e.pointerCount>1)moved=true
        parent.requestDisallowInterceptTouchEvent(e.actionMasked!=MotionEvent.ACTION_UP&&
            e.actionMasked!=MotionEvent.ACTION_CANCEL&&(scale>1f||e.pointerCount>1))
        zoom.onTouchEvent(e);drag.onTouchEvent(e);return true
    }
    override fun onDraw(canvas:Canvas){
        canvas.save()
        canvas.translate(tx,ty);canvas.scale(ratio,ratio)
        image?.let{canvas.drawBitmap(it,null,RectF(photo.left,photo.top,photo.right,photo.bottom),bitmapBrush)}
        for(p in points){
            if(p.x*ratio+tx !in -100f..width+100f||p.y*ratio+ty !in -100f..height+100f)continue
            val isFocus=p.id==activeId
            val radius=p.radius
            brush.color=when{p.seat.optBoolean("cached")->0xffa7b3c4.toInt();free(p.seat)->teal;else->ink}
            brush.style=Paint.Style.FILL
            canvas.save()
            canvas.rotate(p.angle,p.x,p.y)
            canvas.drawRoundRect(p.x-radius,p.y-radius,p.x+radius,p.y+radius,radius*.38f,radius*.38f,brush)
            if(isFocus){
                brush.style=Paint.Style.STROKE;brush.color=purple;brush.strokeWidth=2.2f
                canvas.drawCircle(p.x,p.y,radius+1.8f,brush)
            }
            canvas.restore()
            if(radius*ratio>=ctx.dp(8)){
                brush.style=Paint.Style.FILL;brush.color=white;brush.typeface=Typeface.DEFAULT_BOLD
                brush.textAlign=Paint.Align.CENTER
                val code=p.number.takeLast(3)
                brush.textSize=radius*.92f
                brush.textSize*=min(1f,radius*1.83f/max(.1f,brush.measureText(code)))
                canvas.drawText(code,p.x,p.y-(brush.ascent()+brush.descent())/2,brush)
            }
        }
        canvas.restore()
        points.firstOrNull{it.id==activeId}?.let{p->
            val x=tx+p.x*ratio;val y=ty+p.y*ratio
            if(x !in 0f..width.toFloat()||y !in 0f..height.toFloat())return
            brush.style=Paint.Style.FILL;brush.color=purple;brush.textSize=ctx.dp(13).toFloat()
            brush.textAlign=Paint.Align.CENTER
            val half=min(width/2f,brush.measureText(p.number)/2+ctx.dp(10))
            val center=x.coerceIn(half,width-half)
            val top=if(y>ctx.dp(40)+p.radius*ratio)y-p.radius*ratio-ctx.dp(35) else y+p.radius*ratio+ctx.dp(6)
            canvas.drawRoundRect(center-half,top,center+half,top+ctx.dp(26),ctx.dp(7).toFloat(),ctx.dp(7).toFloat(),brush)
            brush.color=white
            canvas.drawText(p.number,center,top+ctx.dp(13)-(brush.ascent()+brush.descent())/2,brush)
        }
    }
}

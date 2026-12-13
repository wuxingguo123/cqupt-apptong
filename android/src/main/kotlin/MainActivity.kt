package cn.cqupt.apptong

import android.app.*
import android.content.*
import android.graphics.*
import android.graphics.drawable.*
import android.net.Uri
import android.os.*
import android.text.InputType
import android.view.*
import android.widget.*
import java.time.*
import java.util.concurrent.Executors

val io = Executors.newFixedThreadPool(6)
class Notice(message:String): Exception(message)
fun ensure(ok:Boolean, message:String="服务返回的数据不完整，请刷新重试。") { if(!ok) throw Notice(message) }
fun Throwable.hint() = when(this) {
    is Notice -> message!!
    is java.io.IOException -> "连接失败，请检查网络。访问校内服务时请连接校园网。"
    else -> "数据格式异常，请刷新或使用官方页面核对。"
}

class MainActivity : AppUi() {
    lateinit var vault: Vault
    lateinit var root: LinearLayout
    lateinit var scroll: ScrollView
    private val history = mutableListOf<() -> Unit>()
    private var tab = 0
    var workFilter = 0
    var epoch = 0
    var dispose:(()->Unit)?=null
    var onPageResume:(()->Unit)?=null
    internal val sessions by lazy{AppSessions.get(this)}
    var showingOnlineCard=false
    var manualRefresh=false
        private set
    internal var waterScan:WaterScan?=null
    var picker: ((Uri)->Unit)? = null
    var attendanceDialog:CheckInDialog?=null
    val attendanceSession get()=sessions.campus
    val attendanceWatch by lazy{AttendanceWatch(this)}
    var refreshAttendanceOnReturn=false
    private var active = false
    val rain by lazy { RainMonitor(applicationContext,vault) }
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        vault = sessions.vault
        vault.migrateSchedule()
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(paper)
            setOnApplyWindowInsetsListener { view,w ->
                view.setPadding(w.systemWindowInsetLeft,w.systemWindowInsetTop,w.systemWindowInsetRight,w.systemWindowInsetBottom)
                w.consumeSystemWindowInsets()
            }
        }
        setContentView(root)
        workFilter=state?.getInt("filter")?:0
        select(state?.getInt("tab") ?: 0)
        if(state==null&&intent.action==attendanceAction)go{attendance()}
        rain.start()
    }
    override fun onNewIntent(intent:Intent){
        super.onNewIntent(intent)
        if(intent.action==attendanceAction&&attendanceDialog==null&&attendanceWatch.onChecks==null&&!showingOnlineCard)go{attendance()}
    }
    override fun onResume(){
        super.onResume(); active=true
        attendanceWatch.resume()
        if(refreshAttendanceOnReturn){refreshAttendanceOnReturn=false;reload()}
        if(!working)onPageResume?.invoke()
        attendanceDialog?.resume()
        waterScan?.resume()
    }
    override fun onPause(){ active=false;waterScan?.pause();attendanceWatch.pause();attendanceDialog?.pause();super.onPause() }
    override fun onDestroy(){ epoch++;waterScan?.close();attendanceDialog?.close();dispose?.invoke();rain.stop();super.onDestroy() }
    override fun onRequestPermissionsResult(requestCode:Int,permissions:Array<out String>,grantResults:IntArray){
        super.onRequestPermissionsResult(requestCode,permissions,grantResults)
        attendanceDialog?.permissionResult(requestCode)
        if(requestCode==WATER_CAMERA_REQUEST)waterScan?.permissionResult()
    }
    override fun onSaveInstanceState(out: Bundle){out.putInt("tab",tab);out.putInt("filter",workFilter);super.onSaveInstanceState(out)}
    override fun onBackPressed() {
        if(working) return toast("请等待本次操作完成")
        if(history.isNotEmpty()) reload(history.removeAt(history.lastIndex))
        else if(tab!=0) select(0) else finish()
    }
    private var current: ()->Unit = {}
    fun go(page:()->Unit) { if(!working){history.add(current);reload(page)} }
    fun reload(page:()->Unit=current){ dispose?.invoke(); dispose=null; onPageResume=null; picker=null; current=page; epoch++; waterScan?.close(); attendanceDialog?.close(); page() }
    fun select(index:Int) {
        if(working) return
        tab=index
        history.clear()
        reload { when(index){0->home();1->homework();else->profile()} }
    }
    fun buttons(vararg items:Pair<String,()->Unit>){
        body.box(true,10).apply{items.forEach{btn(it.first,false,1,it.second)}}
    }
    fun card(title:String,description:String="",color:Int=ink,click:(()->Unit)?=null):LinearLayout {
        val outer=body.box(true,10,fill=white,padding=16)
        outer.box(weight=1).apply{
            label(title,16,color,true)
            if(description.isNotBlank())label(description,13,muted,gap=5)
        }
        if(click!=null){outer.label("›",23,muted,gap=8);outer.action(click)}
        return outer
    }
    fun field(hint:String,value:String="",secret:Boolean=false,lines:Int=1):EditText {
        return body.put(EditText(this).apply{
            setHint(hint);setText(value);textSize=16f;setTextColor(ink);setHintTextColor(muted)
            inputType=InputType.TYPE_CLASS_TEXT or when{secret->InputType.TYPE_TEXT_VARIATION_PASSWORD
                lines>1->InputType.TYPE_TEXT_FLAG_MULTI_LINE;else->InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS}
            minLines=lines;isSingleLine=lines==1;isSaveEnabled=false
            if(secret)transformationMethod=android.text.method.PasswordTransformationMethod.getInstance()
            background=rect(white,14);pad(16,14)
        },10)
    }
    fun page(title:String,refresh:Boolean=false){
        showingOnlineCard=false
        root.removeAllViews()
        val header=root.box(true).apply{pad(18,12)}
        if(history.isNotEmpty())header.label("‹",32,purple,true).apply{
            gravity=Gravity.CENTER_VERTICAL;minimumWidth=dp(44);minimumHeight=dp(44);contentDescription="返回";action{onBackPressed()}
        }
        header.label(title,if(history.isEmpty())25 else 21,ink,true,weight=1)
        if(refresh)header.label("刷新",15,purple,true).apply{pad(6,10);action{
            manualRefresh=true
            try{reload()}finally{manualRefresh=false}
        }}
        scroll=ScrollView(this).apply{isVerticalScrollBarEnabled=false}
        root.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        body=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(18),0,dp(18),dp(32))}
        scroll.addView(body,FrameLayout.LayoutParams(-1,-2))
        if(history.isEmpty()) root.box(true,fill=white,r=0).apply{
            listOf("功能","作业","个人").forEachIndexed{i,name->
                val c=if(i==tab)purple else muted
                box(weight=1).apply{
                    gravity=Gravity.CENTER;pad(4,10)
                    put(Symbol(this@MainActivity,i,c),h=24)
                    label(name,13,c,i==tab,3).gravity=Gravity.CENTER
                    contentDescription=name;isSelected=i==tab
                    action{select(i)}
                }
            }
        }
    }
    fun toast(msg:String)=Toast.makeText(this,msg,Toast.LENGTH_LONG).show()
    fun pick(type:String,done:(Uri)->Unit){
        picker=done
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).setType(type).addCategory(Intent.CATEGORY_OPENABLE),31)
    }
    override fun onActivityResult(request:Int,result:Int,data:Intent?){
        super.onActivityResult(request,result,data)
        if(request==31){ val cb=picker; picker=null; if(result==RESULT_OK)data?.data?.let{cb?.invoke(it)} }
    }
    fun later(ms:Long,action:()->Unit){
        val id=epoch
        root.postDelayed({if(id==epoch){if(active && !working)action() else later(ms,action)}},ms)
    }
    fun <T> load(message:String="正在加载…",write:Boolean=false,task:()->T,done:(T)->Unit) {
        if(working)return
        val id=epoch
        val host=body
        val progress=note(message,purple)
        if(write){working=true;toast(message)}
        io.execute {
            val result=runCatching(task)
            runOnUiThread{
                if(write)working=false
                if(id!=epoch)return@runOnUiThread
                host.removeView(progress)
                val failed=result.mapCatching(done).exceptionOrNull()
                if(failed!=null){
                    if(write)confirm(failed.hint(),"知道了"){}
                    else {
                        note(failed.hint(),coral)
                        if(failed is Notice && failed.hint().contains("个人页"))body.btn("去设置"){select(2)}
                        else body.btn("重新加载"){reload()}
                    }
                }
            }
        }
    }
    fun home(){
        page("重邮APP通",true)
        val today=LocalDate.now(zone)
        val hero=body.box(gap=6,padding=21).apply{
            background=CampusSky(dp(23).toFloat())
            val row=box(true)
            row.label("${today.monthValue} 月 ${today.dayOfMonth} 日   星期${"一二三四五六日"[today.dayOfWeek.value-1]}",14,white,true,weight=1)
            row.label("查看课表  ›",14,white,true)
            action{go{schedule()}}
        }
        showToday(hero,today)
        homeStatus(hero)
        data class Tile(val label:String,val color:Int,val icon:Int,val open:()->Unit)
        fun tiles(name:String,vararg cells:Tile){
            section(name)
            val compact = cells.size==3
            cells.toList().chunked(if(compact)3 else 2).forEach { pair ->
                body.box(true,10).apply{
                    pair.forEachIndexed { index,t ->
                        box(!compact,if(index==0)0 else 10,1,white,if(compact)0 else 14).apply{
                            if(compact){gravity=Gravity.CENTER;pad(3,16)}
                            val symbol=Symbol(this@MainActivity,t.icon,t.color)
                            symbol.background=rect((t.color and 0xffffff) or 0x18000000,12)
                            addView(symbol,LinearLayout.LayoutParams(dp(36),dp(36)))
                            if(compact)label(t.label,14,ink,true,9).gravity=Gravity.CENTER
                            else label(t.label,15,ink,true,9,1)
                            action{go(t.open)}
                        }
                    }
                }
            }
        }
        tiles("学习",Tile("课程考勤",blue,3){attendance()},Tile("毕业学分",teal,6){credits()},
            Tile("雨课堂助手",purple,5){rainPage()},Tile("图书馆预约",coral,7){library()})
        tiles("校园生活",Tile("智慧体育",blue,8){sports()},Tile("重邮一卡通",purple,9){openCard()},
            Tile("小源电",0xffc56800.toInt(),10){power()})
    }
}
private class CampusSky(private val radius:Float):GradientDrawable(Orientation.TL_BR,intArrayOf(0xff4148e5.toInt(),0xff8350f3.toInt())){
    init{cornerRadius=radius}
    override fun draw(canvas:Canvas){
        super.draw(canvas)
        val w=bounds.width().toFloat()
        val h=bounds.height().toFloat()
        val brush=Paint(Paint.ANTI_ALIAS_FLAG)
        canvas.save()
        canvas.clipPath(Path().apply{addRoundRect(RectF(bounds),radius,radius,Path.Direction.CW)})
        canvas.translate(w,h)
        val unit=minOf(w/350,h/138)
        canvas.scale(unit,unit)
        brush.color=0x23ffffff
        canvas.drawCircle(-50f,-70f,18f,brush)
        fun ridge(color:Int,vararg peaks:Float){
            brush.color=color
            val line=Path().apply{
                moveTo(peaks[0],0f)
                for(i in peaks.indices step 2)lineTo(peaks[i],peaks[i+1])
                lineTo(0f,0f);close()
            }
            canvas.drawPath(line,brush)
        }
        ridge(0x20ffffff,-150f,0f,-98f,-46f,-80f,-36f,-42f,-69f,0f,-42f)
        ridge(0x32532acb,-162f,0f,-105f,-30f,-55f,-12f,-13f,-49f,0f,-45f)
        brush.color=0x36ffffff
        canvas.drawRect(-86f,-32f,-62f,0f,brush)
        canvas.drawRect(-60f,-22f,-28f,0f,brush)
        canvas.drawRect(-117f,-22f,-88f,0f,brush)
        canvas.drawRect(-82f,-37f,-66f,-33f,brush)
        brush.color=0x66705ae4
        for(i in 0..10)for(j in 0..1){
            val left=-113f+i*8
            canvas.drawRect(left,-17f+j*8,left+4,-12f+j*8,brush)
        }
        canvas.restore()
    }
}
private class Symbol(context:Context,val icon:Int,color:Int): View(context){
    private val pen=Paint(Paint.ANTI_ALIAS_FLAG).apply{this.color=color;style=Paint.Style.STROKE;strokeWidth=1.9f;strokeCap=Paint.Cap.ROUND;strokeJoin=Paint.Join.ROUND}
    override fun onDraw(c:Canvas){
        c.translate(width/2f,height/2f)
        val ratio=height/(if(icon<3)24f else 38f)
        c.scale(ratio,ratio);c.translate(-12f,-12f)
        fun line(vararg xy:Int){
            val path=Path();path.moveTo(xy[0].toFloat(),xy[1].toFloat())
            for(i in 2 until xy.size step 2)path.lineTo(xy[i].toFloat(),xy[i+1].toFloat())
            c.drawPath(path,pen)
        }
        fun box(x:Int,y:Int,w:Int,h:Int)=c.drawRoundRect(x.toFloat(),y.toFloat(),(x+w).toFloat(),(y+h).toFloat(),2f,2f,pen)
        when(icon){
            0->{for(x in listOf(3,14))for(y in listOf(3,14))box(x,y,7,7)}
            1->{box(4,3,16,18);line(8,9,16,9);line(8,14,11,17,16,12)}
            2->{c.drawCircle(12f,7f,4f,pen);c.drawArc(4f,14f,20f,28f,180f,180f,false,pen)}
            3->{line(2,8,12,3,22,8,12,13,2,8);line(6,11,6,17,12,20,18,17,18,11);line(22,8,22,15)}
            4->{box(3,4,18,16);line(12,5,12,20);line(6,9,9,9);line(15,9,18,9)}
            5->{box(3,4,18,13);line(12,17,12,21);line(8,21,16,21);line(7,13,11,9,14,12,17,8)}
            6->{c.drawCircle(12f,9f,6f,pen);line(8,14,7,22,12,19,17,22,16,14);line(10,9,12,11,15,7)}
            7->{line(3,9,12,3,21,9,3,9);for(x in listOf(6,12,18))line(x,12,x,17);line(3,20,21,20)}
            8->line(2,13,7,13,10,5,14,20,17,11,22,11)
            9->{box(2,5,20,14);line(2,10,22,10);line(6,15,10,15)}
            10->line(14,2,4,14,11,14,10,22,20,10,13,10,14,2)
        }
    }
}

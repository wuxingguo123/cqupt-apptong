package cn.cqupt.apptong

import android.graphics.*
import android.view.*
import android.widget.*
import java.net.URLDecoder
import java.time.*

private const val lib="https://zw.cqupt.edu.cn"
internal class Library(private val school:School){
    private val accept=mapOf("Accept" to "application/json")
    @Volatile private var headers:Map<String,String>?=null
    @Volatile private var eligibility:Boolean?=null
    val eligible get()=eligibility==true
    @Synchronized fun loadEligibility(){
        if(eligibility==null)eligibility=(call("user/profile") as J).optBoolean("is_kaoyan")
    }
    @Synchronized private fun authorize():Map<String,String>{
        school.requireCurrent()
        headers?.let{return it}
        val ticket=school.ticket("http://zw.cqupt.edu.cn/api/auth/cas/callback?client=mobile")
        val redirect=http(ticket).location.replaceFirst("http:","https:")
        val prefix="$lib/#/auth/callback?code="
        ensure(redirect.startsWith(prefix),"图书馆认证未完成")
        val code=URLDecoder.decode(redirect.removePrefix(prefix),"UTF-8")
        val reply=http("$lib/api/auth/cas/exchange",j("code" to code).body(),accept).json()
        ensure(reply.optInt("code") in 200..201,"图书馆认证未完成")
        val token=reply.getJSONObject("data").getString("token")
        ensure(token.isNotBlank())
        school.requireCurrent()
        return (accept+("Authorization" to "Bearer $token")).also{headers=it}
    }
    fun call(path:String,data:J?=null,delete:Boolean=false):Any?{
        val method=if(delete)"DELETE" else if(data==null)"GET" else "POST"
        val current=authorize()
        val r=try{http("$lib/api/$path",data?.body(),current,method)}catch(e:Exception){
            if(method=="GET")throw e
            throw Notice("操作未确认，请先刷新预约记录。")
        }
        school.requireCurrent()
        if(delete&&r.code==204)return null
        val json=if(r.code==401)J() else J(r.text)
        if(r.code==401||json.optInt("code")==401){
            synchronized(this){if(headers===current){headers=null;eligibility=null}}
            throw Notice("图书馆会话已过期，请手动刷新。")
        }
        ensure(r.code in 200..299&&json.optInt("code") in 200..201,json.s("message").ifBlank{"学校未确认操作，请刷新核对。"})
        return json.opt("data")
    }
    fun list(path:String):List<J>{
        val value=call(path)
        if(value==null||value===J.NULL)return emptyList()
        return (value as? A)?.objects()?:throw Notice("图书馆返回的列表格式异常。")
    }
}
private fun J.key()=s("id").also{ensure(it.matches(Regex("[a-zA-Z0-9_-]+")))}
private fun J.seatName()=listOf(s("venue_name","venueName").ifEmpty{obj("venue").s("name")},
    s("region_name","regionName").ifEmpty{obj("region").s("name")},s("seat_number","seatNumber").ifEmpty{obj("seat").s("seat_number")}).joinToString("  ")
private fun MainActivity.change(text:String,task:()->Any?){
    confirm("$text？"){load("正在提交…",true,task){toast("操作已完成");reload()}}
}
fun MainActivity.library(){
    page("图书馆预约",true)
    if(vault.get("school").has("secret")){
        val api=attendanceSession.school().library
        card("选择座位","按场馆、区域和时间预约",purple){go{book(api)}}
        buttons("预约记录" to {go{records(api)}},"我的收藏" to {go{favorites(api)}})
        card("考研周期预约","周期、续约和每日记录"){go{cycles(api)}}
        val input=field("查找座位号")
        body.btn("搜索座位"){
            val keyword=input.text.toString().trim()
            if(keyword.isNotEmpty())go{favorites(api,keyword)}
        }
    }else card("连接校园账号","登录后选择座位、查看预约和收藏",purple){go{editAccount("school","重邮统一身份认证")}}
    body.btn("打开学校预约系统"){web("$lib/")}
}
private fun MainActivity.favorites(api:Library,keyword:String=""){
    page(if(keyword.isEmpty())"我的收藏" else "座位搜索",true)
    load(task={api.list(if(keyword.isEmpty())"favorites" else "seats/search?keyword=${enc(keyword)}&limit=20")}){list->
        if(list.isEmpty())note("暂无座位")
        list.forEach{seat->
            card(seat.seatName(),"选择预约时段"){go{book(api,focus=seat)}}
            if(keyword.isEmpty())body.btn("取消收藏"){change("取消收藏"){api.call("favorites/${seat.key()}",delete=true)}}
        }
    }
}
private fun MainActivity.records(api:Library){
    page("预约记录",true)
    load(task={
        val current=api.call("reservations/current") as? J
        (listOfNotNull(current)+api.list("reservations/history")).distinctBy{it.key()}
    }){list->
        if(list.isEmpty())note("暂无预约")
        list.forEach{r->
            val status=r.optInt("status")
            val title=listOf("待确认","待签到","已签到","已完成","已取消","违约","已过期").getOrNull(status)
            val leave=r.obj("temporary_leave")
            val away=leave.optInt("status")==1
            val detail=listOf(r.s("reserve_date","reservation_date","date"),r.s("start_time","startTime")+" – "+r.s("end_time","endTime"),
                r.s("check_in_time"),r.s("check_out_time"),if(away)"暂离至 "+leave.s("expected_return_time","expectedReturnTime")else "").filter{it.isNotEmpty()}.joinToString("  ")
            card(r.seatName()+" · $title",detail)
            if(r.optInt("reservation_type")!=2&&status in 1..2){
                val path="reservations/${r.key()}"
                if(status==2&&!away)body.btn("登记暂离"){change("登记暂离"){api.call("$path/temporary-leave",J())}}
                body.btn("取消预约"){change("取消 ${r.seatName()} 的预约"){api.call("$path/cancel",J())}}
            }
        }
    }
}
private fun MainActivity.cycles(api:Library){
    page("周期预约",true)
    load(task={api.loadEligibility();runCatching{api.call("kaoyan/cycles/options") as J}.getOrNull() to api.list("kaoyan/cycles/my")}){(rules,list)->
        if(!api.eligible)note("当前账号没有新建周期预约的资格。")
        else if(rules==null)note("未获取到周期预约规则，请刷新后再创建。",coral)
        else body.btn("创建周期预约",true){go{book(api,rules)}}
        if(list.isEmpty())note("暂无周期预约")
        for(c in list){
            val state=listOf("待确认","进行中","已到期","已取消","考核未达标").getOrNull(c.optInt("status"))
            val path="kaoyan/cycles/${c.key()}"
            val cutoff=rules?.s("assess_cutoff").orEmpty()
            val active=c.optInt("status")==1
            val assessed=cutoff.isNotBlank()&&c.s("start_date")>=cutoff
            if(active&&assessed){
                val hours=rules?.s("weekly_hours").orEmpty()
                note("按学校规则考核续约"+if(hours.isBlank())"" else " · 每周 $hours 小时")
            }
            card(c.seatName()+" · $state","${c.s("start_date")} 至 ${c.s("end_date")}\n每日 ${c.s("daily_start_time")} – ${c.s("daily_end_time")}  ·  查看记录"){
                go{
                    page("每日记录",true)
                    load(task={api.list("reservations/cycle/${c.key()}/daily")}){items->
                        if(items.isEmpty())note("暂无记录")
                        for(day in items)card(day.s("reserve_date")+"  ·  ${day.optInt("study_minutes")} 分钟",day.s("check_in_time")+"  "+day.s("check_out_time"))
                    }
                }
            }
            if(active&&rules!=null&&!assessed){
                buttons("续约" to {change("续约 ${c.seatName()}"){api.call("$path/renew",J())}},
                    "取消周期" to {change("取消本周期预约"){api.call("$path/cancel",J())}})
            }
        }
    }
}
private fun MainActivity.book(api:Library,cycle:J?=null,focus:J?=null){
    page("选择预约时段",true)
    val force=manualRefresh
    val cache=sessions.plans
    load(task={
        val venues=(if(!force)cache.rows("venues",dayMs) else null)?:api.list("venues").map(::venueLayout).also{
            if(it.isNotEmpty())cache.store("venues",it)
        }
        val rules=cycle?:(if(!force)cache.rows("rules",30*minuteMs)?.singleOrNull() else null)
            ?:(api.call("system-config/public-rules") as J).keepFields("advance_days","max_duration_minutes").also{
                cache.store("rules",listOf(it))
            }
        venues to rules
    }){(venues,rules)->
        val now=LocalDateTime.now(zone)
        val first=if(cycle!=null)rules.s("daily_start").take(5) else now.plusMinutes(10).toLocalTime().withSecond(0).withNano(0).toString()
        val last=if(cycle!=null)rules.s("daily_end").take(5) else LocalTime.parse(first).plusHours(2).toString()
        note(if(cycle!=null)"周期天数 ${rules.s("min_days")} – ${rules.s("max_days")}" else "最多提前 ${rules.optInt("advance_days")} 天预约")
        val day=dateField("预约日期",now.toLocalDate())
        val duration=if(cycle!=null)field("预约天数",cycle.s("min_days")) else null
        val start=timeField("开始时间",first)
        val end=timeField("结束时间",last)
        section("场馆")
        for(v in venues.filter{focus==null||it.s("id")==focus.s("venue_id","venueId")}){
            card(v.s("name"),v.s("opening_hours").ifEmpty{v.s("open_time")+" – "+v.s("close_time")}){
                runCatching{
                    val date=LocalDate.parse(day.text)
                    val a=LocalTime.parse(start.text)
                    val b=LocalTime.parse(end.text)
                    val minutes=Duration.between(a,b).toMinutes()
                    ensure(date>=now.toLocalDate()&&minutes>=30,"请核对日期，并选择至少 30 分钟")
                    val slot=if(cycle!=null){
                        val n=duration!!.text.toString().toInt()
                        ensure(n in rules.getInt("min_days")..rules.getInt("max_days")&&a>=LocalTime.parse(first)&&b<=LocalTime.parse(last),"超出学校开放的周期或时间")
                        val semesterEnd=rules.s("semester_end").take(10)
                        ensure(semesterEnd.isBlank()||date.plusDays(n-1L)<=LocalDate.parse(semesterEnd),"预约日期超出本学期")
                        j("start_date" to date.toString(),"end_date" to date.plusDays(n-1L).toString(),"daily_start_time" to a.toString(),"daily_end_time" to b.toString())
                    }else{
                        ensure(date<=now.toLocalDate().plusDays(rules.optLong("advance_days",1))&&minutes<=rules.optInt("max_duration_minutes",1440),"超出允许预约的日期或时长")
                        j("reserve_date" to date.toString(),"start_time" to "$a:00","end_time" to "$b:00")
                    }
                    go{regions(api,v,slot,focus)}
                }.onFailure{toast(if(it is Notice)it.hint()else "请检查日期与时间格式")}
            }
        }
    }
}
private fun MainActivity.regions(api:Library,v:J,slot:J,focus:J?){
    page(v.s("name"),true)
    val force=manualRefresh
    val cache=sessions.plans
    val key="regions-"+v.key()
    load(task={
        (if(!force)cache.rows(key,dayMs) else null)?:api.list("venues/${v.key()}/regions").map(::regionLayout).also{
            if(it.isNotEmpty())cache.store(key,it)
        }
    }){list->
        for((floor,regions) in list.filter{focus==null||it.s("id")==focus.s("region_id","regionId")}.groupBy{it.s("floor")}){
            if(floor.isNotBlank())section("$floor 层")
            v.rows("floor_maps").find{it.s("floor")==floor}?.let{map->
                body.btn("查看整层图"){go{
                    page("楼层图",true)
                    val refresh=manualRefresh
                    load(task={mapImage(map.s("image"),refresh)}){image->
                        if(image==null)note("未获取到楼层图") else
                            body.put(SeatMap(this,J(),{false},{}).apply{updateImage(image)},h=480)
                    }
                }}
            }
            regions.forEach{r->card(r.s("name")){go{seats(api,v,r,slot,focus)}}}
        }
    }
}
private fun MainActivity.mapImage(path:String,force:Boolean):Bitmap?{
    val relative=path.removePrefix(lib)
    if(!relative.matches(Regex("""/uploads/(floors|backgrounds)/[a-zA-Z0-9_-]+\.(jpe?g|png|webp)""",RegexOption.IGNORE_CASE)))return null
    val cache=sessions.plans
    fun decode(data:ByteArray):Bitmap?{
        val options=BitmapFactory.Options().apply{inJustDecodeBounds=true;inSampleSize=1}
        BitmapFactory.decodeByteArray(data,0,data.size,options)
        if(options.outWidth<=0||options.outHeight<=0)return null
        while(maxOf(options.outWidth,options.outHeight)/options.inSampleSize>2560)options.inSampleSize*=2
        options.inJustDecodeBounds=false
        return BitmapFactory.decodeByteArray(data,0,data.size,options)
    }
    if(!force)cache.read(relative,7*dayMs)?.let{decode(it)}?.let{return it}
    val data=bytes(lib+relative)
    return decode(data)?.also{cache.write(relative,data)}
}

private fun MainActivity.seats(api:Library,v:J,r:J,slot:J,focus:J?){
    page(r.s("name"),true)
    val cycle=slot.has("start_date")
    val query=if(cycle)"for_cycle=true" else "date=${slot.s("reserve_date")}&start_time=${enc(slot.s("start_time"))}&end_time=${enc(slot.s("end_time"))}"
    val desc=if(cycle)"${slot.s("start_date")} 至 ${slot.s("end_date")}  ${slot.s("daily_start_time")} – ${slot.s("daily_end_time")}" else
        "${slot.s("reserve_date")}   ${slot.s("start_time").take(5)} – ${slot.s("end_time").take(5)}"
    val source="seats/region/${r.key()}?$query"
    val key="layout-${v.key()}-${r.key()}-$cycle-"+r.s("background_image")+"-"+r.s("layout_width")+"-"+r.s("layout_height")
    val screen=epoch
    val force=manualRefresh
    val cache=sessions.plans
    note(desc)
    val status=note("正在核对座位…")
    var current=emptyList<J>()
    var updated=0L
    var limit=25
    val focusId=focus?.s("seat_id","seatId").orEmpty()
    var positioned=false
    var failure=""
    var refreshing=false
    fun freshSeats()=fresh(updated,60_000)
    fun available(s:J)=canBookSeat(s,api.eligible,cycle)
    fun querySeats():List<J>{
        val seats=regionSeats(api.call(source) as J,cycle)
        if(seats.any{it.optInt("type")==2})api.loadEligibility()
        return seats
    }
    fun selectSeat(s:J){
        val label=v.s("name")+"  "+r.s("name")+"  "+s.s("seat_number")+" 号"
        if(!freshSeats()||s.optBoolean("cached"))return toast("请先刷新并确认座位状态")
        if(!available(s))return toast("$label 不可预约")
        choose(label,listOf("预约座位","收藏或取消收藏")){index->
            if(index==0)confirm("$label\n$desc","预约"){
                load("正在核对座位并预约…",true,{
                    val latest=querySeats().singleOrNull{it.key()==s.key()&&it.s("seat_number")==s.s("seat_number")}
                    ensure(latest!=null&&available(latest),"座位或状态已改变，请刷新后再选择。")
                    api.call(if(cycle)"kaoyan/cycles" else "reservations",J(slot.toString()).put("seat_id",s.get("id")))
                }){toast("预约成功");reload{if(cycle)cycles(api)else records(api)}}
            }else load(task={api.call("favorites/check?seatId=${s.key()}") as? J}){fav->
                if(fav!=null)change("取消收藏"){api.call("favorites/${fav.key()}",delete=true)}
                else change("收藏 $label"){api.call("favorites",j("seat_id" to s.get("id"),"venue_id" to v.get("id")))}
            }
        }
    }
    val map=body.put(SeatMap(this,r,::available,::selectSeat),10,h=360)
    buttons("放大" to {map.magnify(1.6f)},"缩小" to {map.magnify(.625f)},"全区" to {map.reset()})
    val selection=body.box()
    val grid=body.box()
    fun render(){
        val list=current
        status.text=when{
            failure.isNotEmpty()->failure
            updated==0L->"缓存布局 · 正在核对空位"
            !freshSeats()->"上次更新 ${display(updated).takeLast(5)} · 请刷新"
            else->"可预约 ${list.count(::available)} / ${list.size}   ·   绿色可约，深色不可约"
        }
        map.updateSeats(list)
        selection.removeAllViews()
        val selected=list.firstOrNull{focusId.isNotBlank()&&it.s("id")==focusId}
        if(selected!=null){
            if(!positioned)positioned=map.focus(focusId)
            selection.btn("定位座位 "+selected.s("seat_number"),true){map.focus(selected.key());selectSeat(selected)}
        }else if(focus!=null&&updated!=0L)selection.label("本区域未找到该座位，请重新选择。",14,coral,gap=8)
        grid.removeAllViews()
        list.take(limit).chunked(5).forEach{row->
            grid.box(true,7).apply{
                for(s in row)btn(s.s("seat_number"),false,1){
                    map.focus(s.key())
                    selectSeat(s)
                }.apply{
                    textSize=12f;pad(2,6);setTextColor(if(available(s))teal else ink)
                    if(s.optBoolean("cached")){setTextColor(muted);isEnabled=false}
                    else if(!available(s)){background=rect(ink,12);setTextColor(white)}
                }
            }
        }
        if(list.size>limit)grid.btn("显示更多位置"){limit+=25;render()}
    }
    // Decode the image independently so a slow map never blocks the seat list.
    io.execute{
        val bitmap=runCatching{mapImage(r.s("background_image"),force)}.getOrNull()
        runOnUiThread{if(screen==epoch&&bitmap!=null)map.updateImage(bitmap)}
    }
    if(!force)io.execute{
        val cached=cache.rows(key,dayMs)
        runOnUiThread{if(screen==epoch&&updated==0L&&!cached.isNullOrEmpty()){
            current=cached;render()
        }}
    }
    fun refresh(){
        if(refreshing)return
        refreshing=true
        io.execute{
            val response=runCatching{querySeats()}
            runOnUiThread{
                if(screen!=epoch)return@runOnUiThread
                refreshing=false
                response.onSuccess{list->
                    current=list;updated=System.currentTimeMillis();render()
                    val stamp=updated
                    later(30_000){if(stamp==updated)refresh()}
                }.onFailure{
                    failure="空位未确认 · "+it.hint()
                    updated=0L;current=seatLayout(current);render()
                }
            }
            response.onSuccess{list->cache.store(key,seatLayout(list))}
        }
    }
    onPageResume={
        if(updated!=0L&&!fresh(updated,30_000)){
            if(!freshSeats()){
                updated=0L
                current=seatLayout(current)
                render()
            }
            refresh()
        }
    }
    refresh()
}

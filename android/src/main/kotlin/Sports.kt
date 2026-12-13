package cn.cqupt.apptong

import android.graphics.*
import android.widget.ImageView
import okhttp3.*
import java.io.ByteArrayOutputStream
import java.time.LocalTime

private const val sportHost="http://172.20.2.228"
private const val mobilePath="sunlight/mobile"
private val statuses=listOf("可申诉","申诉中","申诉成功","申诉失败","已撤回")
fun eligible(row:J)=row.s("sportsType")=="1"&&row.s("isAppeal")=="0"&&row.s("reckonType") in listOf("","false","0")&&
    row.s("isValid") !in listOf("1","true")&&row.optDouble("distance")>=1500
private fun sportDate(value:String):String{
    val ms=if(value.matches(Regex("\\d{10}")))value.toLong()*1000 else stamp(value)
    return ms?.let(::display)?:value.replace('T',' ').take(16)
}
internal class Sports(school:School){
    val headers=mutableMapOf("X-FS-ORG" to "cqupt","X-FS-TYPE" to "portal-mobile","Accept" to "application/json",
        "Referer" to "$sportHost/portal/pages/casLogin/index","Origin" to sportHost)
    init{
        val ticket=school.ticket("$sportHost/portal/pages/casLogin/index").substringAfter("ticket=")
        val data=call("oauth/fs/sys/login",body=j("ticket" to ticket).body()) as J
        headers["Authorization"]="Bearer "+data.getString("access_token")
        headers["X-FS-TYPE"]="web-mobile";headers["Referer"]="$sportHost/sunlight/"
    }
    fun call(path:String,term:String="",body:RequestBody?=null,delete:Boolean=false):Any?{
        val h=if(term.isBlank())headers else headers+("YEAR-TERM" to term)
        val result=http("$sportHost/api/$path",body,h,if(delete)"DELETE" else if(body==null)"GET" else "POST")
        if(delete&&result.code==204)return null
        val text=result.ok().trim()
        if(path.startsWith("utils/attach/list")&&(text.startsWith("[")||text=="null"))return if(text=="null")A()else A(text)
        val json=J(text)
        ensure(json.s("code")=="10200"||path=="utils/attach/save"&&json.s("msg").trimStart('/').startsWith("sunlight/img/"),
            json.s("msg").ifBlank{"智慧体育未确认操作，请刷新核对。"})
        return json.opt("data")
    }
    fun progress()=parseProgress(call("$mobilePath/statistics") as J)
    fun attachments(id:String)=(call("utils/attach/listByServiceNo/$id") as? A)?.objects().orEmpty()
    fun original(id:String,term:String):J{
        ensure(id.matches(Regex("[a-zA-Z0-9_-]{1,128}"))&&term.matches(Regex("[0-9-]+")))
        val r=call("$mobilePath/sportsResult/$id?yearTerm=$term",term) as J
        ensure(eligible(r)&&r.s("sportsResultNo") in listOf("",id),"记录状态已改变，请刷新。")
        return r
    }
    fun upload(id:String,term:String,pic:ByteArray){
        ensure(pic.size in 1..10485760&&attachments(id).isEmpty(),"请先移除原照片，并确保新照片小于 10 MB")
        val body=MultipartBody.Builder().setType(MultipartBody.FORM).addFormDataPart("serviceNo",id)
            .addFormDataPart("serviceName","阳光体育锻炼申诉").addFormDataPart("resourceId","sunlight")
            .addFormDataPart("file","appeal.jpg",RequestBody.create(MediaType.get("image/jpeg"),pic)).build()
        call("utils/attach/save",term,body)
        ensure(attachments(id).isNotEmpty(),"照片尚未关联，请刷新确认。")
    }
    fun photo(raw:String,saved:Boolean):Bitmap{
        val base=if(saved)"$sportHost/file/study/" else "http://172.24.0.22/"
        val path=raw.removePrefix(base).trimStart('/').removePrefix("file/study/")
        val safe=path.split('/').joinToString("/"){
            val part=android.net.Uri.decode(it)
            ensure(part.isNotEmpty()&&part !in listOf(".","..")&&part.none{c->c in ":?#/\\"});enc(part)
        }
        return decodePhoto(bytes(base+safe,headers))
    }
    fun collage(id:String):ByteArray{
        val response=call("$mobilePath/cameraRecord/listByNo/$id")
        fun flatten(x:Any?):List<J> = when(x){
            is J->listOf(x)
            is A->(0 until x.length()).flatMap{flatten(x.get(it))}
            else->emptyList()
        }
        val rows=flatten(response).filter{it.s("imgUrl").isNotBlank()}
        ensure(rows.isNotEmpty(),"这次运动没有识别图片。")
        val columns=if(rows.size>12)3 else 2
        val lines=(rows.size+columns-1)/columns
        val width=minOf(510,7200/lines)
        ensure(width>=160,"记录过多，请从相册选择照片。")
        val bitmap=Bitmap.createBitmap(width*columns,lines*width,Bitmap.Config.RGB_565)
        val canvas=Canvas(bitmap);canvas.drawColor(white)
        val paint=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply{textSize=width/20f;color=ink}
        rows.forEachIndexed{i,row->
            val img=photo(row.s("imgUrl"),false)
            val x=(i%columns)*width;val y=(i/columns)*width
            val scale=minOf((width-12f)/img.width,width*0.8f/img.height)
            canvas.drawBitmap(img,null,RectF(x+6f,y+4f,x+6+img.width*scale,y+4+img.height*scale),paint)
            img.recycle()
            canvas.drawText(row.s("recordTime"),x+6f,y+width*0.88f,paint)
            canvas.drawText((row.s("placeName")+" "+row.s("cameraChannelName")).take(18),x+6f,y+width*0.96f,paint)
        }
        return bitmap.jpeg()
    }
}
private fun Bitmap.jpeg():ByteArray=ByteArrayOutputStream().use{out->compress(Bitmap.CompressFormat.JPEG,88,out);recycle();out.toByteArray()}
private fun decodePhoto(data:ByteArray):Bitmap{
    val options=BitmapFactory.Options().apply{inJustDecodeBounds=true}
    BitmapFactory.decodeByteArray(data,0,data.size,options)
    while(maxOf(options.outWidth,options.outHeight)/options.inSampleSize.coerceAtLeast(1)>2000)options.inSampleSize=options.inSampleSize.coerceAtLeast(1)*2
    options.inJustDecodeBounds=false
    return BitmapFactory.decodeByteArray(data,0,data.size,options)?:throw Notice("照片格式无效")
}
fun MainActivity.sports(term:String="",status:Int=0){
    page("智慧体育",true)
    note("请连接校园网。可申诉列表仅显示学校允许申诉且达到 1.5 公里的跑步记录。")
    load(task={
        val api=Sports(attendanceSession.school())
        val progress=runCatching{api.progress()}.getOrNull()
        Triple(api,progress,runCatching{(api.call("fbp/yearTerm/listAll") as A).objects()})
    }){(api,progress,termList)->
        if(progress!=null){
            val p=progress
            val cap=if(p.capped)"已达上限" else "还可计入 ${p.otherLimit-p.other} 次"
            val extra=if(p.extra>0)"\n额外运动 ${p.extra} 次，未计入考核" else ""
            card("本学期打卡  ${p.credited} / ${p.goal} 次",
                "跑步 ${p.running} 次  ·  其他 ${p.other} / ${p.otherLimit} 次（$cap）\n还差 ${p.remaining} 次达标$extra",teal)
        }else note("本学期打卡次数暂未同步",coral)
        section("跑步申诉")
        val terms=termList.getOrThrow()
        val selected=terms.find{it.s("yearTerm")==term}?:terms.find{it.s("isCurrent")=="1"}?:terms.first()
        val t=selected.s("yearTerm")
        ensure(t.matches(Regex("[0-9-]+")))
        buttons(selected.s("yearTermName","yearTerm") to {choose("切换学期",terms.map{it.s("yearTermName","yearTerm")}){i->reload{sports(terms[i].s("yearTerm"),status)}}},
            statuses[status] to {choose("筛选记录",statuses){i->reload{sports(t,i)}}})
        load(task={
            val path=if(status==0)"sportsResult/list?sportsType=1" else "appeal/listAll?appealStatus=$status"
            (api.call("$mobilePath/$path&yearTerm=$t",t) as A).objects().filter{status!=0||eligible(it)}
        }){rows->
            if(rows.isEmpty())note("当前条件下没有记录")
            for(r in rows)if(status==0){
                card(sportDate(r.s("sportsStartTime"))+"  ·  ${r.getDouble("distance")/1000} km",r.s("placeName")+"  ·  发起申诉"){
                    go{appeal(api,r.s("sportsResultNo"),t)}
                }
            }else card(sportDate(r.s("appealSportsStartTime","createTime")),r.s("appealDesc")+"\n"+r.s("processDesc"))
        }
    }
}
private fun MainActivity.appeal(api:Sports,id:String,term:String){
    page("发起申诉",true)
    load(task={
        val original=api.original(id,term)
        val categories=(api.call("fbp/dictDetail/cache") as A).objects().first{it.s("dictKey")=="appeal_type"}.rows("children")
        Triple(original,categories,api.attachments(id))
    }){(row,categories,attachments)->
        val from=sportDate(row.s("sportsStartTime"))
        val to=sportDate(row.s("sportsEndTime"))
        section(from.take(10)+"  "+row.s("placeName"))
        var category=""
        val choice=body.btn("选择申诉分类"){}
        choice.action{choose("申诉分类",categories.map{it.s("label")}){category=categories[it].s("value");choice.text=categories[it].s("label")}}
        var running=true
        val type=body.btn("运动类型 · 跑步"){}
        type.action{choose("运动类型",listOf("跑步","其他运动")){running=it==0;type.text=if(running)"运动类型 · 跑步" else "运动类型 · 其他运动"}}
        val start=field("开始时间",from.drop(11))
        val end=field("结束时间",to.drop(11))
        val distance=field("里程（公里）",(row.getDouble("distance")/1000).toString())
        val description=field("申诉说明",lines=3)
        section("照片附件")
        val image=body.put(ImageView(this),10,h=230).apply{visibility=android.view.View.GONE;adjustViewBounds=true}
        fun preview(bitmap:Bitmap){image.visibility=android.view.View.VISIBLE;image.setImageBitmap(bitmap)}
        var selected:ByteArray?=null
        for(attachment in attachments){
            val name=attachment.s("attachName")
            body.btn("预览已上传照片"){load(task={api.photo(name,true)}){preview(it)}}
            body.btn("移除照片"){confirm("从学校系统移除这张照片？"){
                load("正在移除…",true,{
                    api.original(id,term)
                    ensure(name.isNotBlank()&&api.attachments(id).any{it.s("attachName")==name})
                    api.call("utils/attach/deleteByAttachName?attachName="+enc(name),term,delete=true)
                    ensure(api.attachments(id).none{it.s("attachName")==name})
                }){reload()}
            }}
        }
        if(attachments.isEmpty()){
            fun show(pic:ByteArray){selected=pic;preview(decodePhoto(pic))}
            body.btn("合成此次识别记录"){load(task={api.collage(id)}){show(it)}}
            body.btn("从相册选择"){pick("image/*"){uri->
                load(task={
                    val data=contentResolver.openInputStream(uri)!!.use{input->
                        val buffer=ByteArray(32768);val out=ByteArrayOutputStream()
                        while(true){val n=input.read(buffer);if(n<0)break;out.write(buffer,0,n);ensure(out.size()<=10485760,"照片不能超过 10 MB")}
                        out.toByteArray()
                    }
                    decodePhoto(data).jpeg()
                }){show(it)}
            }}
            body.btn("单独上传照片"){
                val pic=selected?:return@btn toast("请先选择照片")
                confirm("将照片关联到本次跑步？"){
                    load("正在上传…",true,{api.original(id,term);api.upload(id,term,pic)}){selected=null;toast("照片已上传")}
                }
            }
        }
        body.btn("提交申诉",true){
            val a=start.text.toString();val b=end.text.toString()
            val metres=distance.text.toString().toDoubleOrNull()?.times(1000)
            val msg=description.text.toString().trim()
            if(category.isEmpty()||runCatching{LocalTime.parse(a)<LocalTime.parse(b)}.getOrDefault(false).not()||
                running&&(metres==null||!metres.isFinite()||metres<=0))return@btn toast("请核对分类、时间和里程")
            val pic=selected
            confirm("确认提交此次申诉${if(pic==null)"" else "并上传所选照片"}？","提交"){
                load("正在提交申诉…",true,{
                    val original=api.original(id,term)
                    ensure(original.getDouble("distance")==row.getDouble("distance"),"原记录已变化")
                    if(pic!=null)api.upload(id,term,pic)
                    val payload=j("sportsResultRecordNo" to id,"yearTerm" to term,"appealType" to category,"appealDesc" to msg,
                        "isAttach" to if(api.attachments(id).isEmpty())"0" else "1","sportsTypeBefore" to "1",
                        "appealSportRunMileBefore" to original.getDouble("distance"),"appealSportsType" to if(running)"1" else "2",
                        "appealSportDura" to "","appealSportRunMile" to if(running)metres else null,"sportsStartTime" to a,"sportsEndTime" to b)
                    if(!original.isNull("duration"))payload.put("appealSportDuraBefore",original.getDouble("duration"))
                    api.call("$mobilePath/appeal",term,payload.body())
                }){toast("申诉已提交");onBackPressed()}
            }
        }
    }
}

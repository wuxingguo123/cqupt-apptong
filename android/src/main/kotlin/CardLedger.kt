package cn.cqupt.apptong

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.net.URI

enum class CardKind(val label:String){ ALL("全部流水"),WATER("洗澡饮水"),POWER("宿舍电费") }
const val recentBillLimit=6

data class Bill(val date:String,val title:String,val amount:BigDecimal,val balance:BigDecimal?,
                val kind:CardKind=CardKind.ALL,val scene:String="",val deviceTail:String="")

fun money(s:String):BigDecimal{
    ensure(Regex("""[+-]?\d{1,10}(\.\d{1,2})?""").matches(s),"金额格式异常")
    return s.toBigDecimal().setScale(2)
}

private fun billTime(text:String):String{
    val date=text.trim().replace('/','-').replace('T',' ')
    val day=LocalDate.parse(date.take(10))
    if(date.length==10)return day.toString()
    require(date.length in listOf(16,19)&&date[10]==' ')
    val time=LocalTime.parse(date.drop(11))
    val format=if(date.length==16)"HH:mm" else "HH:mm:ss"
    return "$day "+time.format(DateTimeFormatter.ofPattern(format))
}

private fun billMoney(raw:String)=money(raw.trim().removePrefix("¥").removePrefix("￥").trim())

private fun cardBill(time:String,name:String,delta:String,after:String="",code:String="",device:String="",
             scene:String="",water:Boolean=false,local:Boolean=true):Bill{
    val title=name.trim()
    val description=listOf(title,scene).joinToString(" ")
    val type=when{
        code=="1015"->"洗澡热水"
        code=="1018"->"直饮水"
        code=="1020"->"呱呱直饮水"
        Regex("电费|购电|电量充值|电力缴费").containsMatchIn(description)->"宿舍电费"
        Regex("直饮水|饮用水|饮水机").containsMatchIn(description)->"直饮水"
        water||Regex("洗澡|淋浴|水控|热水|开水|浴室").containsMatchIn(description)->"洗澡热水"
        else->""
    }
    val kind=when(type){"宿舍电费"->CardKind.POWER;""->CardKind.ALL;else->CardKind.WATER}
    val primary=type.ifBlank{title}
    require(primary.isNotBlank()&&title.length<=120&&scene.length<=120)
    val detail=listOf(title,scene).filter{it.isNotBlank()&&it!=primary}.distinct().joinToString(" · ")
    return Bill(if(local)billTime(time) else time,primary,billMoney(delta),after.takeIf{it.isNotBlank()}?.let(::billMoney),
        kind,detail,device.takeIf{it.matches(Regex("[0-9]{6,20}"))}?.takeLast(4).orEmpty())
}

fun recentBills(bills:List<Bill>)=bills.sortedByDescending{it.date}.take(recentBillLimit)

private fun splitFields(line:String):List<String>{
    val separator=when{
        '\t' in line->'\t'
        '|' in line->'|'
        ',' in line->','
        else->'，'
    }
    val text=if(separator=='|')line.trim().removePrefix("|").removeSuffix("|") else line
    val parts=mutableListOf<String>()
    val field=StringBuilder()
    var quoted=false
    var i=0
    while(i<text.length){
        val c=text[i++]
        when{
            c=='"'&&quoted&&text.getOrNull(i)=='"'->{field.append('"');i++}
            c=='"'->quoted=!quoted
            c==separator&&!quoted->{parts.add(field.toString().trim());field.clear()}
            else->field.append(c)
        }
    }
    require(!quoted)
    parts.add(field.toString().trim())
    return parts
}

private fun tableBills(raw:String,limit:Int):List<Bill>{
    val lines=raw.lineSequence().map{it.trim()}.filter{it.isNotBlank()}.take(limit+3).toList()
    val header=splitFields(lines.first())
    val hasHeader=header.first() in setOf("时间","交易时间","日期","消费时间")
    val offset=if(!hasHeader)0 else if(lines.getOrNull(1)?.matches(Regex("[-| :]+"))==true)2 else 1
    ensure(lines.size-offset in 1..limit,"每次可导入 1 到 $limit 笔流水")
    return lines.drop(offset).mapIndexed{i,line->
        runCatching{
            val row=splitFields(line)
            if(hasHeader&&header.size>=5){
                require(row.size==header.size)
                fun get(vararg keys:String)=row.getOrNull(header.indexOfFirst{it in keys}).orEmpty()
                val device=get("设备","设备号")
                val code=get("交易码","交易代码","交易类型码")
                cardBill(row.first(),get("项目","交易名称","商户","商户名称"),get("金额","交易金额"),
                    get("余额","交易后余额"),code,device,get("场景","类别"),water=header.size==5&&device.isNotBlank()&&"商户" in header)
            }else when(row.size){
                3,4->cardBill(row[0],row[1],row[2],row.getOrNull(3).orEmpty())
                5,6->cardBill(row[0],row[3],row[1],row[4],row.getOrNull(5).orEmpty(),row[2],water=true)
                else->throw Notice("列数异常")
            }
        }.getOrElse{throw Notice("第 ${i+1} 笔流水格式异常，请核对时间、项目和金额。")}
    }
}

private fun jsonBills(raw:String,limit:Int):List<Bill>{
    val rows=if(raw.startsWith("["))A(raw) else{
        val root=J(raw)
        val container=root.optJSONObject("item")?:root
        val data=container.optJSONObject("data")?:container
        data.optJSONArray("records")?:data.optJSONArray("list")?:data.optJSONArray("rows")
            ?:throw Notice("未找到明文账单列表")
    }
    ensure(rows.length() in 1..limit,"每次可导入 1 到 $limit 笔流水")
    return (0 until rows.length()).map{i->
        runCatching{
            val row=rows.getJSONObject(i)
            cardBill(row.s("time","date","交易时间","时间"),row.s("title","merchant","商户","项目"),
                row.s("amount","金额"),row.s("balance","余额"),row.s("transcode","TRANSCODE","交易码"),
                row.s("device","deviceno","设备"),row.s("scene","场景"))
        }.getOrElse{throw Notice("第 ${i+1} 笔流水缺少可识别的日期或金额")}
    }
}

fun statement(text:String,limit:Int=500):List<Bill>{
    val raw=text.removePrefix("\uFEFF").trim()
    ensure(raw.isNotBlank(),"请先添加交易流水")
    return runCatching{
        recentBills(if(raw.first() in "[{")jsonBills(raw,limit) else tableBills(raw,limit))
    }.getOrElse{throw if(it is Notice)it else Notice("无法识别账单，请使用 UTF-8 的表格文本或 JSON。")}
}

fun importBillFile(input:InputStream):List<Bill>{
    val buf=ByteArray(16384)
    val out=ByteArrayOutputStream()
    while(true){
        val n=input.read(buf)
        if(n<0)break
        ensure(out.size()+n<=4*1024*1024,"请选择小于 4 MB 的账单文件")
        out.write(buf,0,n)
    }
    return statement(out.toString("UTF-8"),20000)
}

fun cardPage(data:J,kind:CardKind):List<Bill>{
    ensure(data.s("page","current")=="1","账单页码不一致，请刷新。")
    val bills=data.getJSONArray("rows").objects().map{row->
        val title=row.s("title").ifBlank{"一卡通交易"}
        cardBill(row.s("time"),title,row.s("amount"),row.s("balance"),row.s("transcode"),
            row.s("device"),row.s("scene"),water=kind==CardKind.WATER,local=false)
    }
    return recentBills(bills).filter{kind!=CardKind.POWER||it.kind==kind}
}

fun validOrder(value:String)=value.matches(Regex("[a-zA-Z0-9_-]{1,80}"))
fun waterOrders(data:J):List<String>{
    ensure(data.getInt("status")==0)
    return data.getJSONObject("item").getJSONArray("data").objects().map{
        it.s("ordersn","ORDERSN","orderno","id").also{number->ensure(validOrder(number),"用水订单号异常")}
    }.distinct()
}

fun waterDeviceNumber(raw:String):String?{
    val value=raw.trim()
    val valid=Regex("[0-9]{6,20}")
    if(valid.matches(value))return value
    if(value.length>1024)return null
    val uri=runCatching{URI(value)}.getOrNull()?:return null
    if(uri.scheme!=null&&uri.scheme.lowercase() !in setOf("https","http"))return null
    val field=uri.rawQuery?.split('&')?.singleOrNull{it.substringBefore('=')=="deviceName"}?:return null
    return field.substringAfter('=',"").takeIf(valid::matches)
}

package cn.cqupt.apptong

import java.math.BigDecimal
import java.math.RoundingMode
import java.util.concurrent.ConcurrentHashMap
import java.security.MessageDigest

private val stations=mapOf("29271875" to "数字图书馆","29271308" to "综合实验楼","20048015" to "南部驿站","25072089" to "九教车库")
private val vendorHeaders=mapOf("merchant" to enc("""{"id":2572,"name":"小源电充电桩"}"""),"keycode" to "DING",
    "referer" to "https://servicewechat.com/wx990c61a3da0c3e51/31/page-frame.html","xweb_xhr" to "1","Accept" to "application/json")
private const val orderPath="/uapp/charging/order"
private fun vendor(path:String,token:String="",body:J?=null,method:String=if(body==null)"GET" else "POST"):J{
    val headers=if(token.isEmpty())vendorHeaders else vendorHeaders+("Authorization" to "Bearer $token")
    val response=http("https://api.dingdingzn.com$path",body?.body(),headers,method)
    val json=response.json()
    ensure(json.getInt("code")==200,json.s("msg").ifBlank{"小源电未接受请求"})
    return json.obj("data")
}
private fun equipment(code:String)=vendor("$orderPath/equipment?equipmentCode=$code")
data class Price(val station:String,val cents:Long,val mode:String,val unit:String)
fun quotePrice(station:String,data:J,hours:Int):Price{
    val rate=data.getJSONObject("stationRateVO")
    val list=data.getJSONArray("stationPowerPriceVO").objects()
    ensure(hours in 1..12&&rate.s("priceMode")=="byEnergy"&&list.isNotEmpty()&&list.none{it.s("startTime","endTime").isNotBlank()},"不支持当前计费模式")
    val price=list.first().getString("price").toBigDecimal()
    val fee=list.first().getString("servicePrice").toBigDecimal()
    ensure(price.signum()>=0&&fee.signum()>=0)
    val cents=((price.movePointLeft(1)+fee)*hours.toBigDecimal()).movePointRight(2).setScale(0,RoundingMode.HALF_UP).longValueExact()
    return Price(station,cents,rate.s("servicePriceMode"),rate.s("servicePriceUnit"))
}
private class Charge(val code:String,val number:String,val hours:Int,val token:String){
    val key="$code:$number"
    val label="${stations[code]}  ·  $number 号  ·  $hours 小时"
    var expires=0L
    fun check():Pair<Price,List<J>>{
        ensure(token.isNotEmpty(),"请在个人页填写小源电令牌。")
        val site=equipment(code)
        ensure(site.rows("socketList").any{it.s("socketNumber")==number&&it.s("socketStatusCode")=="free"},"插座已被占用")
        val id=enc(site.getString("stationId"))
        val price=quotePrice(id,vendor("/uapp/ext/station/$id",token),hours)
        val amount=BigDecimal.valueOf(price.cents,2)
        val cards=vendor("$orderPath/payment?productType=equipment&stationId=$id&money=$amount&duration=$hours",token)
            .rows("ecardList").filter{it.optBoolean("usable")&&it.s("ecardId").isNotEmpty()&&it.optDouble("totalResidueBalance")>=0}
        return price to cards
    }
}
private data class Order(val owner:String,val key:String,val label:String,val id:String,var state:String)
private val orders=java.util.concurrent.CopyOnWriteArrayList<Order>()
private val locks=ConcurrentHashMap<String,Long>()
private fun owner(token:String)=MessageDigest.getInstance("SHA-256").digest(token.toByteArray()).contentToString()
private fun place(charge:Charge,price:Price,card:J)=synchronized(locks){
    val key=charge.key
    ensure((locks[key]?:0L)<System.currentTimeMillis(),"该插座已提交过订单，请核对后再试")
    val (fresh,cards)=charge.check()
    val amount=BigDecimal.valueOf(price.cents,2)
    ensure(price==fresh&&System.currentTimeMillis()<charge.expires,"报价已变化或过期，请重新获取")
    val chosen=cards.find{it.s("ecardId")==card.s("ecardId")&&it.s("totalResidueBalance").toBigDecimal()>=amount}
        ?:throw Notice("储值卡不可用或余额不足")
    val payload=j("chargeChannel" to "ONLINE","isAssuredCharge" to false,"assuredChargeType" to null,
        "equipmentCode" to charge.code,"socketNumber" to charge.number,"chargeTime" to charge.hours.toString(),
        "payType" to "rechargePay","payMethod" to "rechargePay","orderSource" to "wxmp","chargeMoney" to amount,
        "autoStop" to true,"ecardId" to chosen.get("ecardId"),"userChoosePower" to 100,"realPayMoney" to amount,
        "userEndType" to "smartStop","couponId" to "","onceRemarkUserEndType" to "")
    charge.expires=0
    val id=runCatching{vendor(orderPath,charge.token,payload).s("orderId")}.getOrDefault("")
    locks[key]=if(id.isEmpty())Long.MAX_VALUE else System.currentTimeMillis()+30000
    orders.add(0,Order(owner(charge.token),key,charge.label,id,if(id.isEmpty())"结果未知" else "已提交"))
    ensure(id.isNotEmpty(),"未确认下单结果，请到小源电小程序核对。")
}
fun MainActivity.power(){
    page("小源电",true)
    val token=vault.get("power").s("secret")
    section("选择充电站")
    stations.forEach{(code,name)->card(name,code){go{sockets(code,token)}}}
    section("本次使用的订单")
    val current=orders.filter{it.owner==owner(token)}
    if(current.isEmpty())note("暂无订单，重启前的订单请到小源电小程序管理。")
    current.forEach{o->
        card(o.label,o.state+"  "+o.id)
        if(o.state=="已提交")body.btn("结束充电"){
            confirm("结束 ${o.label} 的充电？"){
                load("正在结束充电…",true,{
                    synchronized(o){
                        ensure(o.state=="已提交")
                        o.state="结束结果未知，请在小程序核对"
                        vendor("$orderPath/finish",token,j("orderId" to o.id,"orderEndType" to "userHandStop"),"PUT")
                        o.state="已结束"
                    }
                }){reload()}
            }
        }
    }
}
private fun MainActivity.sockets(code:String,token:String){
    page(stations.getValue(code),true)
    load(task={equipment(code).getJSONArray("socketList").objects()}){list->
        list.chunked(3).forEach{row->body.box(true,8).apply{
            row.forEach{s->
                val n=s.s("socketNumber")
                val free=s.s("socketStatusCode")=="free"
                val v=btn("$n 号\n"+s.s("socketStatusName"),false,1){
                    choose("选择充电时长",(1..12).map{"$it 小时"}){index->go{quote(Charge(code,n,index+1,token))}}
                }
                v.isEnabled=free;v.setTextColor(if(free)teal else muted)
            }
        }}
    }
}
private fun MainActivity.quote(c:Charge){
    page("充电报价",true)
    note(c.label)
    load(task={c.check()}){(price,cards)->
        c.expires=System.currentTimeMillis()+90000
        val amount=BigDecimal.valueOf(price.cents,2)
        section("¥ $amount  ·  报价有效期 90 秒")
        if(cards.isEmpty())note("没有可用储值卡")
        for(card in cards){
            val name=card.s("ecardName").ifBlank{"储值卡"}
            val balance=card.s("totalResidueBalance").toBigDecimal()
            card(name,"余额 ¥ $balance"+if(balance<amount)"  ·  余额不足" else "",if(balance<amount)muted else teal){
                if(balance<amount)return@card toast("余额不足")
                confirm("${c.label}\n确认已插好充电器，并用 $name 支付 ¥ $amount？","确认支付"){
                    load("正在核对价格并下单…",true,{place(c,price,card)}){toast("订单已提交");reload{power()}}
                }
            }
        }
    }
}
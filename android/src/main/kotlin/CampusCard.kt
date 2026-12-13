package cn.cqupt.apptong

import java.util.concurrent.atomic.AtomicBoolean

private const val cardAccountKey="card-account-v1"
internal fun Vault.lastCardAccount()=get(cardAccountKey).s("account")
internal fun Vault.rememberCardAccount(id:String){
    save(cardAccountKey,id.trim().takeIf{it.isNotEmpty()}?.let{j("account" to it)})
}

// A live client never leaves this process. No card password or session is persisted.
internal class SignedInCard {
    @Volatile private var client:CardClient?=null
    private val signingIn=AtomicBoolean()
    fun current()=client?.takeIf{it.active}
    fun begin()=signingIn.compareAndSet(false,true)
    fun end(){signingIn.set(false)}
    @Synchronized fun attach(value:CardClient){
        check(value.active)
        if(client!==value)client?.logout()
        client=value
    }
    @Synchronized fun remove(value:CardClient){
        if(client===value)client=null
        value.logout()
    }
}

internal fun MainActivity.openCard(){
    val current=sessions.card.current()
    if(current==null)campusCard() else onlineCard(current)
}

internal fun MainActivity.cardLogin(fromProfile:Boolean=false){
    sessions.card.current()?.let{onlineCard(it);return}
    page("一卡通登录")
    if (!cardGatewayConfigured()) {
        note("当前构建未配置一卡通网关，不能在线登录。仍可在重邮一卡通页面导入账单。")
        return
    }
    val remembered=vault.lastCardAccount()
    note("登录成功后只在本机记住卡号，不保存一卡通密码。")
    val user=field("统一认证码（校园卡号）",remembered)
    val pass=field("一卡通密码",secret=true)
    body.btn("登录",true){
        val id=user.text.toString().trim()
        val password=pass.text.toString()
        if(id.isBlank()||password.isBlank())return@btn toast("请填写校园卡号和一卡通密码")
        val state=sessions.card
        if(!state.begin())return@btn toast("正在登录，请稍候")
        pass.text.clear()
        load("正在登录…",true,{
            try{
                val c=CardClient()
                val data=c.call("auth/login",j("userno" to id,"password" to password))
                ensure(data.obj("user").s("userno")==id&&data.s("sid").matches(Regex("[\\w.~-]{1,512}")))
                c.sid=data.s("sid")
                state.attach(c)
                runCatching{vault.rememberCardAccount(id)}.isSuccess
            }finally{state.end()}
        }){saved->
            if(!saved)toast("登录成功，但卡号未能保存到本机")
            reload{openCard()}
        }
    }
    if(remembered.isNotEmpty())body.btn("忘记卡号"){
        confirm("从本机移除已记住的一卡通卡号？","移除"){
            vault.rememberCardAccount("")
            reload{cardLogin(fromProfile)}
        }
    }
}
internal class CardClient{
    private val gateway=CardGateway()
    @Volatile var sid=""
    val active get()=sid.isNotEmpty()
    fun logout(){
        sid=""
        io.execute{synchronized(this@CardClient){gateway.reset()}}
    }
    @Synchronized fun call(path:String,body:J?=null):J{
        try{return dispatch(path,body)}catch(e:Notice){
            if(e.message.orEmpty().contains("登录已过期"))logout()
            throw e
        }
    }
    private fun dispatch(path:String,body:J?):J{
        val session=sid
        ensure(path.startsWith("auth/")||session.isNotBlank(),"请重新登录一卡通。")
        val route=path.substringBefore('?')
        val query=path.substringAfter('?',"")
        val page=query.split('&').firstOrNull{it.startsWith("page=")}?.substringAfter('=')?.toIntOrNull()?:1
        val size=query.split('&').firstOrNull{it.startsWith("size=")}?.substringAfter('=')?.toIntOrNull()?:recentBillLimit
        return when(route){
            "auth/login"->gateway.login(body?.s("userno").orEmpty(),body?.s("password").orEmpty())
            "auth/logout"->J()
            "balance"->gateway.balance()
            "transactions","canteen","water/history"->gateway.ledger(route,page,size)
            "water/orders"->gateway.orders()
            "water/open"->gateway.open(body?.s("deviceno").orEmpty())
            "water/settle"->gateway.settle(body?.s("ordersn").orEmpty())
            else->throw Notice("一卡通接口不存在。")
        }
    }
}
private fun CardClient.orders()=waterOrders(call("water/orders"))

private fun MainActivity.onlineCard(c:CardClient,kind:CardKind=CardKind.ALL,canteen:Boolean=false){
    if(sessions.card.current()!==c){cardLogin();return}
    page("重邮一卡通",true)
    showingOnlineCard=true
    val path=when{
        kind==CardKind.WATER->"water/history"
        canteen->"canteen"
        else->"transactions"
    }
    load("正在同步一卡通…",task={
        val balance=runCatching{
            val item=c.call("balance").also{ensure(it.getInt("status")==0)}.getJSONObject("item")
            money(item.s("accountAmount0")).toPlainString() to item.s("accountStatusStr")
        }
        val orders=runCatching{c.orders()}
        val ledger=runCatching{cardPage(c.call("$path?page=1&size=$recentBillLimit"),kind)}
        Triple(balance,orders,ledger)
    }){(balance,orders,ledger)->
        if(sessions.card.current()!==c){
            sessions.card.remove(c)
            toast("一卡通登录已失效，请重新登录")
            reload{cardLogin()}
            return@load
        }
        val account=balance.getOrNull()
        balancePanel(account?.first,"一卡通余额",account?.second?.ifBlank{"账户余额"}?:"余额暂未同步")
        waterHeader()
        waterControls(c,orders.getOrNull())
        val filter=if(canteen)"全部交易" else "食堂消费"
        recentHeader(kind,{reload{onlineCard(c,it)}},filter){reload{onlineCard(c,canteen=!canteen)}}
        ledger.onSuccess{items->
            billRows(items,if(kind==CardKind.POWER)"最近 6 笔中没有电费记录" else "暂无流水")
        }.onFailure{note("账单未同步 · "+it.hint(),coral)}
        body.btn("退出登录"){
            sessions.card.remove(c)
            onBackPressed()
        }
    }
}

private fun MainActivity.waterControls(c:CardClient,orders:List<String>?){
    fun water(action:String,key:String,id:String){
        confirm(if(action=="open")"开启设备 $id 并从一卡通扣费？" else "结束用水并结算订单 $id？"){
            load("正在核对用水订单…",true,{
                val latest=c.orders()
                ensure(if(action=="open")latest.isEmpty() else id in latest,"订单状态已改变，请刷新后核对。")
                val reply=runCatching{c.call("water/$action",j(key to id))}.getOrNull()
                if(action=="open")reply?.opt("confirmed")==true&&validOrder(reply.s("ordersn"))
                else reply?.optInt("status",-1)==0
            }){confirmed->
                if(confirmed)toast(if(action=="open")"已确认开启" else "已确认结算")
                else confirm("结果未确认，请先核对订单，避免重复操作。","知道了"){}
                reload()
            }
        }
    }
    waterSlots{device->
        when{
            orders==null->toast("未能核对订单，请刷新后再试")
            orders.isNotEmpty()->toast("请先处理未结算订单")
            else->water("open","deviceno",device.number)
        }
    }
    if(orders==null)note("未能核对用水订单，请刷新后再操作。",coral)
    else if(orders.isNotEmpty()){
        section("未结算订单 · ${orders.size}")
        for(id in orders)body.btn("结束并结算 $id"){water("settle","ordersn",id)}
    }
}

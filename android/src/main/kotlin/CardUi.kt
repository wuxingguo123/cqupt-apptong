package cn.cqupt.apptong

import android.app.AlertDialog
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout

internal fun MainActivity.balancePanel(amount:String?,source:String,detail:String){
    body.box(gap=5,padding=19).apply{
        background=GradientDrawable(GradientDrawable.Orientation.TL_BR,intArrayOf(0xff4148e5.toInt(),0xff8350f3.toInt()))
            .apply{cornerRadius=dp(22).toFloat()}
        box(true).apply{
            label(source,14,white,true,weight=1)
            if(!showingOnlineCard)label(if(sessions.card.current()==null)"一卡通登录  ›" else "查看一卡通  ›",14,white,true).apply{
                background=rect(0x27ffffff,12);pad(11,8)
                action{go{cardLogin()}}
            }
        }
        label(amount?.let{"¥ $it"}?:"—",29,white,true,9)
        label(detail,13,white,gap=7)
    }
}

internal fun MainActivity.recentHeader(kind:CardKind,change:(CardKind)->Unit,
                                       actionLabel:String,open:()->Unit){
    body.box(true,14).apply{
        val title=if(kind==CardKind.ALL)"最近流水" else kind.label
        label("$title  ▾",17,ink,true,weight=1).apply{
            pad(0,10)
            action{choose("流水分类",CardKind.entries.map{it.label}){i->change(CardKind.entries[i])}}
        }
        label(actionLabel,14,purple,true).apply{pad(4,10);action(open)}
    }
}

internal fun MainActivity.waterHeader(){
    body.box(true,19).apply{
        label("洗澡与直饮水",17,ink,true,weight=1)
        label("长按管理",12,muted)
    }
}

internal fun MainActivity.billRows(items:List<Bill>,empty:String){
    if(items.isEmpty()){note(empty);return}
    val group=body.box(gap=10,fill=white)
    items.forEachIndexed{i,bill->
        if(i>0)group.addView(View(this).apply{setBackgroundColor(paper)},
            LinearLayout.LayoutParams(-1,dp(1)).apply{marginStart=dp(16);marginEnd=dp(16)})
        val row=group.box(true).apply{pad(15,13)}
        val income=bill.amount.signum()>0
        val suffix=bill.deviceTail.takeIf{it.isNotEmpty()}?.let{"设备尾号 $it"}.orEmpty()
        row.box(weight=1).apply{
            label(bill.title,15,ink,true)
            label(listOf(bill.date,bill.scene).filter{it.isNotEmpty()}.joinToString(" · "),12,muted,gap=5)
        }
        row.label((if(income)"+" else "")+bill.amount.toPlainString(),17,if(income)teal else ink,true,8)
        row.action{
            val info=listOf(bill.date,bill.scene,suffix,"金额  ¥ ${bill.amount}",
                bill.balance?.let{"交易后余额  ¥ $it"}.orEmpty()).filter{it.isNotBlank()}
            AlertDialog.Builder(this).setTitle(bill.title).setMessage(info.joinToString("\n"))
                .setPositiveButton("关闭",null).show()
        }
    }
}

private fun MainActivity.pasteBills(done:(List<Bill>)->Unit){
    val input=EditText(this).apply{
        hint="2026-10-01 12:30,直饮水,-0.50,20.00"
        minLines=4;maxLines=8;gravity=Gravity.TOP
        isSaveEnabled=false;textSize=14f
        inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        setTextColor(ink);setHintTextColor(muted);pad(22,12)
    }
    val dialog=AlertDialog.Builder(this).setTitle("粘贴流水")
        .setMessage("普通账单按时间、项目、金额、余额排列。\n水控账单按时间、金额、设备、商户、余额排列。\n用逗号或制表符分隔，支出填负数。")
        .setView(input).setNegativeButton("取消",null).setPositiveButton("导入",null).show()
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{
        if(input.length()>256*1024){input.error="内容过长，请从文件导入";return@setOnClickListener}
        runCatching{statement(input.text.toString())}.onFailure{input.error=it.hint()}
            .onSuccess{list->dialog.dismiss();done(list)}
    }
    dialog.setOnDismissListener{input.text.clear()}
}

fun MainActivity.campusCard(bills:List<Bill> = emptyList(),kind:CardKind=CardKind.ALL){
    page("重邮一卡通")
    val latest=bills.firstOrNull{it.balance!=null}
    val summary=when{
        bills.isEmpty()->"导入流水后显示最近余额"
        latest==null->"本次导入未提供余额"
        else->"${latest.date}  ·  非实时余额"
    }
    balancePanel(latest?.balance?.toPlainString(),"账单余额",summary)
    fun replace(list:List<Bill>){reload{campusCard(list)}}
    fun importFile(){
        pick("*/*"){uri->
            load("正在读取本机账单…",task={runCatching{
                contentResolver.openInputStream(uri)?.use(::importBillFile)?:throw Notice("无法打开该文件")
            }}){result->result.onSuccess{replace(it)}.onFailure{toast(it.hint())}}
        }
    }
    fun importMenu(){
        val options=mutableListOf("选择文件","粘贴流水")
        if(bills.isNotEmpty())options.add("清除本次账单")
        choose("导入本地账单",options){i->
            when(i){0->importFile();1->pasteBills(::replace);else->replace(emptyList())}
        }
    }
    waterHeader()
    waterSlots{go{cardLogin()}}
    recentHeader(kind,{reload{campusCard(bills,it)}},"导入账单",::importMenu)
    val shown=bills.filter{kind==CardKind.ALL||it.kind==kind}
    if(bills.isEmpty()){
        card("暂无流水","可导入文件或粘贴流水，仅显示最近 6 笔。",muted,::importMenu)
    }else billRows(shown,"最近 6 笔中没有此类记录")
}

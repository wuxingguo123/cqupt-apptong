package cn.cqupt.apptong

import java.math.BigDecimal
import java.math.RoundingMode
import java.security.MessageDigest
import java.time.LocalDate
import java.util.Base64
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec
import okhttp3.MediaType
import okhttp3.RequestBody

// 重邮一卡通网关直连实现。协议还原自官方 App v1.2.42。
// 只接入查询与用水两类能力，充值、支付、转账、电费均不实现。
internal fun cardGatewayConfigured() = cardAppKey.isNotBlank() && cardMacSalt.isNotBlank()
private const val cardApi = "http://202.202.43.47:8080/ZNCard-Access/appEntrance!"
private val cardForm = MediaType.get("application/x-www-form-urlencoded")
private val cardExpired = Regex("登录|令牌|token|会话|超时", RegexOption.IGNORE_CASE)
private const val cardConfirmBudget = 12_000L
private const val cardConfirmGap = 1_000L
private const val cardSettledTtl = 5 * 60_000L

private fun cardHex(bytes: ByteArray) = bytes.joinToString("") { "%02X".format(it.toInt() and 0xFF) }

private fun cardAes(mode: Int, data: ByteArray, key: ByteArray): ByteArray {
    val cipher = Cipher.getInstance("AES/ECB/PKCS5Padding")
    cipher.init(mode, SecretKeySpec(key, "AES"))
    return cipher.doFinal(data)
}

private fun cardEncrypt(plain: String, key: ByteArray) =
    Base64.getEncoder().encodeToString(cardAes(Cipher.ENCRYPT_MODE, plain.toByteArray(Charsets.UTF_8), key))

private fun cardDecrypt(payload: String, key: ByteArray) =
    String(cardAes(Cipher.DECRYPT_MODE, Base64.getDecoder().decode(payload), key), Charsets.UTF_8)

private fun cardSessionKey(seed: String): ByteArray {
    val raw = cardEncrypt(seed, cardAppKey.toByteArray(Charsets.UTF_8)).take(16)
    return (raw + "F".repeat(16 - raw.length)).toByteArray(Charsets.UTF_8)
}

/** 与 JS 的 encodeURIComponent 逐字节一致，否则服务端算出的 MAC 对不上。 */
private fun cardEnc(value: String): String {
    val out = StringBuilder()
    for (byte in value.toByteArray(Charsets.UTF_8)) {
        val code = byte.toInt() and 0xFF
        val char = code.toChar()
        if (code < 128 && (char.isLetterOrDigit() || char in "-_.!~*'()")) out.append(char)
        else out.append('%').append("%02X".format(code))
    }
    return out.toString()
}

private fun cardQuery(pairs: List<Pair<String, Any?>>): String {
    val out = StringBuilder()
    for ((key, value) in pairs) {
        if (value == null || value == "") continue
        out.append(cardEnc(key)).append('=').append(cardEnc(value.toString())).append('&')
    }
    return out.toString()
}

private fun cardSign(query: String): String {
    val joined = (query + "&MCKEY=" + cardMacSalt).split("&").sorted().joinToString("")
    return cardHex(MessageDigest.getInstance("MD5").digest(joined.toByteArray(Charsets.UTF_8)))
}

private fun cardMoney(value: Any?): String {
    val text = when (value) {
        is Number -> value.toString()
        is String -> value.trim()
        else -> return "0.00"
    }
    val number = text.toBigDecimalOrNull() ?: return "0.00"
    if (number.abs() >= BigDecimal("10000000000")) return "0.00"
    return number.setScale(2, RoundingMode.HALF_UP).toPlainString()
}

private fun cardPageOf(page: Int, pages: Int, rows: A) = J().apply {
    put("page", page)
    put("pageCount", pages.coerceAtLeast(0))
    put("rows", rows)
}

private fun cardEmptyPage(page: Int) = cardPageOf(page, 0, A())

private fun cardPost(url: String, form: Map<String, String>, raw: Boolean = false): J {
    val encoded = form.entries.joinToString("&") { "${cardEnc(it.key)}=${cardEnc(it.value)}" }
    val reply = http(url, RequestBody.create(cardForm, encoded), mapOf("User-Agent" to "uni-app"))
    val text = reply.ok()
    val outer = runCatching { A(text).getJSONObject(0) }.getOrNull()
        ?: runCatching { J(text) }.getOrNull()
        ?: throw Notice("校园一卡通服务返回的内容不完整，请稍后重试。")
    if (outer.s("IS_SUCCESS") != "T") {
        val message = outer.s("MSG")
        if (cardExpired.containsMatchIn(message)) throw Notice("一卡通登录已过期，请返回重新登录。")
        throw Notice(message.ifEmpty { "校园一卡通服务未完成请求，请稍后核对。" })
    }
    // 登录票据接口的 DATA 是明文，不做二次解密
    if (raw) return outer
    var data = outer.opt("DATA")
    if (data is String && data.isNotEmpty()) {
        data = runCatching { J(cardDecrypt(data, cardAppKey.toByteArray(Charsets.UTF_8))) }.getOrNull() ?: data
    }
    if (data is String) data = runCatching { J(data) }.getOrNull() ?: data
    return data as? J ?: throw Notice("校园一卡通服务返回的内容不完整，请稍后重试。")
}

internal class CardGateway {
    private var token = ""
    private var userId = ""
    private var empId = ""
    private var userNo = ""
    private var eaccountId = ""
    private val opened = mutableSetOf<String>()
    private val settled = mutableMapOf<String, Long>()

    fun reset() {
        token = ""
        userId = ""
        empId = ""
        userNo = ""
        eaccountId = ""
        opened.clear()
        settled.clear()
    }

    private fun call(type: String, extra: List<Pair<String, Any?>> = emptyList(),
                     way: String = "", uuid: String = ""): J {
        val pairs = mutableListOf<Pair<String, Any?>>(
            "TIMESTAMP" to System.currentTimeMillis(),
            "SERVICE_TYPE" to type,
            "WAY" to way,
        )
        if (empId.isNotEmpty()) pairs += "EMPID" to empId
        if (token.isNotEmpty()) pairs += "TOKEN" to token
        if (userId.isNotEmpty()) pairs += "USERID" to userId
        pairs += extra
        val plain = cardQuery(pairs).removeSuffix("&")
        val form = mutableMapOf("INFO" to cardEncrypt(plain + "&MAC=" + cardSign(plain) + "&",
            cardSessionKey(if (way == "uuid") uuid else token)))
        if (way != "uuid") form["USID"] = userId
        return cardPost(cardApi + "gateWay.action", form)
    }

    fun login(userno: String, password: String): J {
        reset()
        ensure(cardGatewayConfigured(), "当前构建未配置一卡通网关。")
        val account = userno.trim()
        val secret = password.trim()
        ensure(account.isNotEmpty() && secret.isNotEmpty(), "请填写校园卡号和一卡通密码。")
        val ticket = cardPost(cardApi + "newid.action", mapOf("TIMESTAMP" to "0"), raw = true)
        val uuid = ticket.s("DATA")
        ensure(uuid.isNotEmpty(), "校园一卡通服务未下发登录票据，请稍后重试。")
        val data = call("appLoginUser", listOf(
            "DEVICEID" to "android",
            "LOGINTYPE" to "false",
            "DATA" to "",
            "USERNO" to account,
            "PASSWORD" to secret,
        ), way = "uuid", uuid = uuid)
        val item = data.optJSONObject("item") ?: data
        val issued = item.s("tokenId")
        ensure(issued.isNotEmpty(), "一卡通登录失败，请核对账号和一卡通密码。")
        token = issued
        userId = item.s("userid")
        userNo = item.s("userno").ifEmpty { account }
        val employee = item.optJSONObject("empvo") ?: J()
        empId = employee.s("empId")
        eaccountId = employee.s("eAccountId")
        return J().apply {
            put("user", J().apply { put("userno", userNo) })
            put("sid", UUID.randomUUID().toString())
        }
    }

    fun balance(): J {
        val data = call("getEAcountNum", listOf("EACCOUNTID" to eaccountId))
        ensure(data.optInt("status", -1) == 0, "余额查询未成功，请稍后再试。")
        val item = data.optJSONObject("item") ?: J()
        return J().apply {
            put("status", 0)
            put("item", J().apply {
                put("accountAmount0", cardMoney(item.opt("accountAmount0")))
                put("accountStatusStr", item.s("accountStatusStr").ifEmpty { "未知" })
            })
        }
    }

    fun ledger(kind: String, page: Int, size: Int): J = when (kind) {
        "canteen" -> canteen(page, size)
        "water/history" -> water(page, size)
        else -> transactions(page, size)
    }

    private fun transactions(page: Int, size: Int): J {
        val data = call("getEAccountData", listOf(
            "STARTTIME" to "", "ENDTIME" to "", "PAGENO" to page, "PAGESIZE" to size))
        ensure(data.optInt("status", -1) == 0, "流水查询未成功，请稍后再试。")
        val item = data.optJSONObject("item") ?: J()
        val rows = A()
        if (item.optInt("pageNo", page) == page) {
            item.optJSONArray("list")?.objects()?.forEach { entry ->
                rows.put(J().apply {
                    put("title", entry.s("transname").ifEmpty { entry.s("marketName") })
                    put("time", entry.s("occurtime"))
                    put("scene", entry.s("marketName"))
                    put("transcode", entry.s("transcode"))
                    put("device", entry.s("deviceno"))
                    put("amount", cardMoney(entry.opt("amount")))
                    put("balance", cardMoney(entry.opt("accountvalue")))
                })
            }
        }
        return cardPageOf(page, item.optInt("pageCount", 0), rows)
    }

    private fun water(page: Int, size: Int): J {
        val today = LocalDate.now()
        val data = call("query4GWaterValvePage", listOf(
            "PAGE" to page,
            "PAGESIZE" to size,
            "STARTTIME" to today.minusDays(90).toString(),
            "ENDTIME" to today.toString(),
            "TRANSCODE" to "",
            "ACCOUNTTYPE" to "2",
        ))
        ensure(data.optInt("status", -1) == 0, "水控记录查询未成功，请稍后再试。")
        val outer = data.optJSONObject("item") ?: J()
        val body = outer.optJSONObject("data") ?: outer
        val rows = A()
        if (body.optInt("current", page) == page) {
            body.optJSONArray("records")?.objects()?.forEach { entry ->
                rows.put(J().apply {
                    put("title", entry.s("transCodeName").ifEmpty { "水控消费" })
                    put("time", entry.s("occurTime"))
                    put("scene", entry.s("marketName"))
                    put("transcode", entry.s("transCode"))
                    put("device", entry.s("deviceNo"))
                    put("amount", cardMoney(entry.opt("amount")))
                    put("balance", cardMoney(entry.opt("cardValue")))
                })
            }
        }
        return cardPageOf(page, body.optInt("pages", 0), rows)
    }

    private fun canteen(page: Int, size: Int): J {
        val today = LocalDate.now()
        val data = runCatching {
            call("getCardTransaction", listOf(
                "SDATE" to today.minusDays(180).toString(),
                "EDATE" to today.toString(),
                "PAGENO" to page,
                "PAGESIZE" to size,
            ))
        }.getOrElse { error ->
            if (error is Notice && error.message.orEmpty().contains("登录已过期")) throw error
            return cardEmptyPage(page)
        }
        if (data.optInt("status", -1) != 0) return cardEmptyPage(page)
        val item = data.optJSONObject("item") ?: J()
        val rows = A()
        if (item.optInt("pageNo", page) == page) {
            item.optJSONArray("list")?.objects()?.forEach { entry ->
                rows.put(J().apply {
                    put("title", entry.s("transname").ifEmpty { entry.s("marketName") }.ifEmpty { "食堂消费" })
                    put("time", entry.s("occurtime"))
                    put("scene", entry.s("marketName").ifEmpty { entry.s("deviceno") })
                    put("transcode", entry.s("transcode"))
                    put("device", entry.s("deviceno"))
                    put("amount", cardMoney(entry.opt("amount")))
                    put("balance", cardMoney(entry.opt("accountvalue") ?: entry.opt("cardvalue")))
                })
            }
        }
        return cardPageOf(page, item.optInt("pageCount", 0), rows)
    }

    /** 只有 orderingTips 能看到开阀失败留下的挂单，queryClosingOrder 看不到。 */
    private fun pending(): Set<String> {
        val data = runCatching { call("leadTo4G", listOf("METHOD" to "water/water4G/orderingTips")) }
            .getOrNull() ?: return emptySet()
        val list = data.optJSONObject("item")?.optJSONArray("data") ?: return emptySet()
        return list.objects().mapNotNull { it.s("ORDERSN", "ordersn", "orderno", "id").takeIf(::validOrder) }
            .toSet()
    }

    fun orders(): J {
        val now = System.currentTimeMillis()
        val list = pending().filter { serial ->
            val at = settled[serial]
            at == null || now - at > cardSettledTtl
        }
        val out = A()
        for (serial in list) out.put(J().apply { put("ordersn", serial) })
        return J().apply {
            put("status", 0)
            put("item", J().apply { put("data", out) })
        }
    }

    fun open(device: String): J {
        ensure(device.matches(Regex("[0-9]{6,20}")), "设备号应为 6 至 20 位数字。")
        val before = pending()
        val data = call("scanning4GWaterValve", listOf("DEVICENO" to device))
        val item = data.optJSONObject("item") ?: J()
        val detail = item.optJSONObject("data") ?: J()
        val serial = detail.s("id").ifEmpty { detail.s("ordersn") }
        if (!validOrder(serial)) {
            // 开阀失败会在服务端留下挂单并冻结余额，必须顺手结掉
            runCatching {
                for (orphan in pending() - before) {
                    call("activesetttleaccounts4GWaterValve", listOf("ORDERSN" to orphan))
                }
            }
            throw Notice(item.s("message").ifEmpty { "水控设备未响应，请核对设备号后重试。" })
        }
        opened += serial
        return J().apply {
            put("ordersn", serial)
            put("confirmed", confirm(serial))
        }
    }

    /** item.data 为 0 未就绪、1 已开阀、-1 订单不存在。 */
    private fun confirm(serial: String): Boolean {
        val deadline = System.currentTimeMillis() + cardConfirmBudget
        while (System.currentTimeMillis() < deadline) {
            val raw = call("createorderissuccess4GWaterValve", listOf("ORDERSN" to serial))
                .optJSONObject("item")?.opt("data")
            val state = when (raw) {
                is Number -> raw.toInt()
                is String -> raw.trim().toIntOrNull() ?: 0
                else -> 0
            }
            if (state == 1) return true
            if (state == -1) return false
            Thread.sleep(cardConfirmGap)
        }
        return false
    }

    fun settle(serial: String): J {
        ensure(validOrder(serial), "订单号格式不正确。")
        ensure(serial in opened || serial in pending(), "该订单不属于当前账号或已结算，请刷新后核对。")
        val data = call("activesetttleaccounts4GWaterValve", listOf("ORDERSN" to serial))
        val item = data.optJSONObject("item") ?: J()
        ensure(item.s("status") == "SUCCESS", item.s("message").ifEmpty { "关阀未确认，请稍后刷新订单再试。" })
        opened -= serial
        settled[serial] = System.currentTimeMillis()
        return J().apply { put("status", 0) }
    }
}

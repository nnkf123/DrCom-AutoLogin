package org.lightlink.portal

import java.net.URLEncoder
import java.security.MessageDigest
import java.time.*

val zone: ZoneId = ZoneId.of("Asia/Shanghai")
fun expiry(day:String) = LocalDate.parse(day).plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
fun wifiId(name:String)=MessageDigest.getInstance("SHA-256").digest(name.toByteArray())
    .joinToString("") { "%02x".format(it) }
fun campus(ssid:String, ip:String, expected:String, prefixes:Set<String>):Boolean {
    val name=ssid.removeSurrounding("\"")
    val parts=ip.split('.')
    return name.isNotEmpty() && name!="<unknown ssid>" && wifiId(name)==expected &&
        parts.size==4 && parts.all { it.toIntOrNull() in 0..255 && it.toInt().toString()==it } &&
        parts[0]=="10" && parts.take(2).joinToString(".") in prefixes
}
enum class Page { RESTRICTED, BAD, ONLINE, LOGIN, UNKNOWN }
fun classify(html:String):Page {
    val text = html.replace(Regex("""(?is)<(script|style)\b.*?</\1>|<[^>]+>"""),"") +
        Regex("""(?i)msga\s*=\s*'([^']*)'""").findAll(html).joinToString { it.groupValues[1] }
    return when {
        Regex("(?s)(时段|时间段|时间范围).{0,16}(禁止|不允许|不能|限制)|不在.{0,8}(上网|使用|允许).{0,6}(时间|时段)|禁止.{0,8}时段").containsMatchIn(text) -> Page.RESTRICTED
        Regex("密码错误|密码不正确|账号不存在|用户名错误|账户不存在|账号或密码|密码有误").containsMatchIn(text) -> Page.BAD
        "注销" in html -> Page.ONLINE
        "DDDDD" in html && Regex("""(?i)upass|Dr\.COM""").containsMatchIn(html) -> Page.LOGIN
        else -> Page.UNKNOWN
    }
}
fun form(account:String, password:String):ByteArray {
    require(account.isNotBlank() && password.isNotEmpty())
    val digest = MessageDigest.getInstance("MD5").digest(("2"+password+"12345678").toByteArray())
        .joinToString("") { "%02x".format(it) }
    return ("DDDDD="+URLEncoder.encode(account.trim(),"UTF-8")+"&upass="+digest+
        "123456782&R1=0&R2=1&para=00&0MKKey=123456&v6ip=").toByteArray()
}
fun eligible(times:List<Long>, now:Long) =
    times.count { now-it < 300000 } < 3 && times.all { now-it >= 30000 }

fun night(t:ZonedDateTime) = t.minusHours(12).toLocalDate().toString()
fun fast(t:ZonedDateTime, recovered:String?):Boolean {
    val m=t.hour*60+t.minute
    return recovered!=night(t) && (m in 1420..1430 || m>=1437 || m<=5 || m in 7..13)
}
fun maySubmit(enabled:Boolean, auto:Boolean, sameWifi:Boolean, page:Page, online:Boolean,
              now:Long, deadline:Long, blockedUntil:Long, attempts:List<Long>) =
    enabled && auto && sameWifi && page==Page.LOGIN && !online && now<deadline &&
        now>=blockedUntil && eligible(attempts,now)

fun validPrefixes(xs:Set<String>)=xs.isNotEmpty() && xs.size<=16 && xs.all {
    it.startsWith("10.") && it.substringAfter(".").let { n -> n.toIntOrNull() in 0..255 && n.toInt().toString()==n }
}
fun privateHost(s:String):Boolean {
    val parts=s.split(".")
    if(parts.size!=4 || !parts.all { it.toIntOrNull() in 0..255 && it.toInt().toString()==it }) return false
    return parts[0]=="10" || (parts[0]=="172" && parts[1].toInt() in 16..31) ||
        (parts[0]=="192" && parts[1]=="168")
}
fun intervalMs(nightMode:Boolean, awake:Boolean, matched:Boolean, offline:Boolean):Long = when {
    !matched -> 300000L
    nightMode -> 7000L
    offline -> 10000L
    !awake -> 180000L
    else -> 60000L
}

fun untilWindow(t:ZonedDateTime):Long {
    val base=t.toLocalDate().atStartOfDay(t.zone)
    return listOf(7L,1420L,1437L,1447L).map { base.plusMinutes(it) }
        .filter { it.isAfter(t) }.minOf { Duration.between(t,it).toMillis().coerceAtLeast(1) }
}

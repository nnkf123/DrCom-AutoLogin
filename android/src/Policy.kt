package org.lightlink.portal

import java.net.URLEncoder
import java.security.MessageDigest
import java.time.*

val zone: ZoneId = ZoneId.of("Asia/Shanghai")
fun expiry(day:String) = LocalDate.parse(day).plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
fun wifiId(name:String)=MessageDigest.getInstance("SHA-256").digest(name.toByteArray())
    .joinToString("") { "%02x".format(it) }
fun matchesRange(ip:String,prefixes:Set<String>):Boolean {
    val parts=ip.split('.')
    return parts.size==4 && parts.all { it.toIntOrNull() in 0..255 && it.toInt().toString()==it } &&
        parts[0]=="10" && parts.take(2).joinToString(".") in prefixes
}

fun campusSignals(ip:String,prefixes:Set<String>,gateway:String,dns:Set<String>,expectedDns:String):Boolean {
    val local=ip.split('.').take(2).joinToString(".")
    return matchesRange(ip,prefixes) && matchesRange(gateway,setOf(local)) && ip!=gateway &&
        privateHost(expectedDns) && expectedDns in dns
}
enum class Page { RESTRICTED, BAD, ONLINE, LOGIN, UNKNOWN }
fun classify(html:String):Page {
    val text = html.replace(Regex("""(?is)<(script|style)\b.*?</\1>|<[^>]+>"""),"") +
        Regex("""(?i)msga\s*=\s*'([^']*)'""").findAll(html).joinToString { it.groupValues[1] }
    return when {
        Regex("(?s)(时段|时间段|时间范围).{0,16}(禁止|不允许|不能|限制|不可用|无法使用)|不在.{0,8}(上网|使用|允许).{0,6}(时间|时段)|禁止.{0,8}时段").containsMatchIn(text) -> Page.RESTRICTED
        Regex("密码错误|密码不正确|账号不存在|用户名错误|账户不存在|账号或密码不匹配|密码有误").containsMatchIn(text) -> Page.BAD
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

// Optional daily school maintenance window; a null window means ordinary monitoring.
data class DailyWindow(val start:Int,val resume:Int) {
    init {require(start in 0..86399&&resume in 0..86399&&start!=resume)}
    fun quietAt(second:Int)=if(start<resume)second in start until resume else second>=start||second<resume
    fun secondsUntil(second:Int,target:Int):Long=((target-second+86400)%86400).let{if(it==0)86400L else it.toLong()}
}
val REFERENCE_WINDOW=DailyWindow(22*3600,22*3600+2*60+40)
fun night(t:ZonedDateTime,window:DailyWindow?=REFERENCE_WINDOW):String {
    if(window==REFERENCE_WINDOW)return t.minusHours(12).toLocalDate().toString()
    val resume=window?.resume?:0
    val day=t.toLocalDate()
    return (if(t.toLocalTime().toSecondOfDay()>=resume)day else day.minusDays(1)).toString()
}
fun quiet(t:ZonedDateTime,window:DailyWindow?=REFERENCE_WINDOW)=window?.quietAt(t.toLocalTime().toSecondOfDay())==true
fun fast(t:ZonedDateTime,recovered:String?,window:DailyWindow?=REFERENCE_WINDOW):Boolean {
    if(window==null||quiet(t,window)||recovered==night(t,window))return false
    val delta=(t.toLocalTime().toSecondOfDay()-window.resume+86400)%86400
    return delta<200
}
fun untilWindow(t:ZonedDateTime,window:DailyWindow?=REFERENCE_WINDOW):Long {
    if(window==null)return Long.MAX_VALUE
    val sec=t.toLocalTime().toSecondOfDay()
    return (minOf(window.secondsUntil(sec,window.start),window.secondsUntil(sec,window.resume))*1000-t.nano/1000000).coerceAtLeast(1)
}
fun nextWake(t:ZonedDateTime,window:DailyWindow?=REFERENCE_WINDOW):Long {
    if(window==null)return 0L
    val today=t.toLocalDate().atStartOfDay(t.zone).plusSeconds(window.resume.toLong())
    return (if(today.isAfter(t))today else today.plusDays(1)).toInstant().toEpochMilli()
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
const val ONLINE_AWAKE_MS=600000L
const val ONLINE_SLEEP_MS=1800000L
const val UNMATCHED_FALLBACK_MS=1800000L
const val RETRY_BASE_MS=20000L
const val RETRY_MAX_MS=300000L
const val FAST_CHECK_MS=12000L
const val RESTRICTED_RETRY_MS=90000L
const val NETWORK_EVENT_GAP_MS=5000L
const val EVENT_DEBOUNCE_MS=1200L
const val SWITCH_DEBOUNCE_MS=1500L
const val RECOVERY_WINDOW_MS=60000L
const val RECOVERY_CHECK_MS=8000L

// Non-extending window: event storms cannot keep fast polling enabled forever.
class WeakRecoveryWindow {
    private var until=0L
    private var armed=false
    fun connected(now:Long) {
        if(!armed || now>=until+RECOVERY_WINDOW_MS) { until=now+RECOVERY_WINDOW_MS;armed=true }
    }
    fun confirmedOnline() { until=0L;armed=false }
    fun abandoned() { until=0L;armed=false }
    fun remaining(now:Long)= (until-now).coerceAtLeast(0L)
}
class RecoveryTracker {
    private var knownOnline=false
    private var outageStart:Long?=null
    fun interrupted(now:Long):Boolean {
        if(!knownOnline || outageStart!=null) return false
        outageStart=now
        return true
    }
    fun recovered(now:Long):Long? {
        val elapsed=outageStart?.let { (now-it).coerceAtLeast(0L) }
        outageStart=null;knownOnline=true
        return elapsed
    }
    fun abandon() { knownOnline=false;outageStart=null }
}
fun recoveryDelayMs(normal:Long, remaining:Long, canCheck:Boolean, unrestricted:Boolean):Long =
    if(canCheck && unrestricted && remaining>=RECOVERY_CHECK_MS) minOf(normal,RECOVERY_CHECK_MS) else normal
enum class ProbeAction { STOP, ONLINE, PORTAL, WAIT, LOGIN, RESTRICTED, BAD }
fun probeAction(sameWifi:Boolean, online:Boolean, page:Page?=null):ProbeAction = when {
    !sameWifi -> ProbeAction.STOP
    online -> ProbeAction.ONLINE
    page==null -> ProbeAction.PORTAL
    page==Page.RESTRICTED -> ProbeAction.RESTRICTED
    page==Page.BAD -> ProbeAction.BAD
    page==Page.LOGIN -> ProbeAction.LOGIN
    else -> ProbeAction.WAIT
}

fun retryDelayMs(failures:Int):Long {
    if(failures<=0) return 0L
    return minOf(RETRY_MAX_MS,RETRY_BASE_MS shl (failures-1).coerceAtMost(4))
}

fun intervalMs(nightMode:Boolean, awake:Boolean, matched:Boolean, offline:Boolean, failures:Int=1):Long = when {
    !matched -> UNMATCHED_FALLBACK_MS
    nightMode -> FAST_CHECK_MS
    offline -> retryDelayMs(failures.coerceAtLeast(1))
    !awake -> ONLINE_SLEEP_MS
    else -> ONLINE_AWAKE_MS
}

fun authCooldownUntil(attempts:List<Long>, failures:Int):Long {
    if(failures<=0) return 0L
    val last=attempts.maxOrNull() ?: return 0L
    val delay=retryDelayMs(failures)
    val until=if(last>Long.MAX_VALUE-delay) Long.MAX_VALUE else last+delay
    return until.coerceAtLeast(0L)
}

fun nextCheckDelayMs(t:ZonedDateTime, awake:Boolean, matched:Boolean, offline:Boolean,
                     recovered:String?, failures:Int, blockedUntil:Long,window:DailyWindow?=REFERENCE_WINDOW):Long {
    if(quiet(t,window)) return untilWindow(t,window)
    val now=t.toInstant().toEpochMilli()
    val wait=if(blockedUntil>now) blockedUntil-now else 0L
    val interval=if(wait>0) minOf(RESTRICTED_RETRY_MS,wait) else
        intervalMs(fast(t,recovered,window),awake,matched,offline,failures)
    return minOf(interval,untilWindow(t,window))
}

// Exact duplicate callback signatures are ignored. Genuine changes are throttled by eventDelayMs().
class CallbackGate {
    private var lastKey:String?=null
    fun accept(key:String, force:Boolean=false):Boolean {
        if(!force && key==lastKey) return false
        lastKey=key
        return true
    }
}

class NetworkSwitchTracker {
    private val active=mutableSetOf<String>()
    private var current:String?=null
    fun available(key:String):Boolean {
        if(!active.add(key)) return false
        val changed=current!=key
        current=key
        return changed
    }
    fun lost(key:String):Boolean {
        if(!active.remove(key)) return false
        if(current!=key) return false
        current=active.lastOrNull()
        return current!=null
    }
}

fun eventDelayMs(now:Long, lastCheckAt:Long, minGapMs:Long, debounceMs:Long):Long {
    if(lastCheckAt==Long.MIN_VALUE) return debounceMs.coerceAtLeast(0L)
    val elapsed=if(now>lastCheckAt) now-lastCheckAt else 0L
    val remaining=(minGapMs-elapsed).coerceAtLeast(0L)
    return maxOf(debounceMs.coerceAtLeast(0L),remaining)
}

fun safeLogEvent(s:String):String = s.replace(Regex("[\\r\\n\\t]+")," ")
    .replace(Regex("(?i)(?:https?://\\S+|(?:DDDDD|upass|token|password|authorization|cookie|account)\\s*[:=]\\s*\\S+)"),"[已隐藏]")
    .replace(Regex("\\b(?:[0-9]{1,3}\\.){3}[0-9]{1,3}\\b"),"[IP]")
    .replace(Regex("\\b(?:[0-9a-fA-F]{2}:){5}[0-9a-fA-F]{2}\\b"),"[MAC]")
    .take(240)


// One best-effort backup wake per matched campus outage, never a polling alarm.
const val RECOVERY_BACKUP_MS=90000L
class RecoveryWakeGate {
    private var issued=false
    fun arm(needed:Boolean):Boolean {
        if(!needed) { issued=false;return false }
        if(issued) return false
        issued=true;return true
    }
}
fun screenCheckNeeded(now:Long,last:Long,due:Long,unresolved:Boolean):Boolean =
    (due!=Long.MAX_VALUE && now>=due) || (unresolved && (last==Long.MIN_VALUE || now-last>=NETWORK_EVENT_GAP_MS))
fun scheduleLateMs(now:Long,due:Long):Long = if(due==Long.MAX_VALUE) 0L else (now-due).coerceAtLeast(0L)
fun diagnosticKind(e:Throwable):String = when(e) {
    is java.net.SocketTimeoutException -> "连接超时"
    is java.net.UnknownHostException -> "DNS 解析失败"
    is java.net.ConnectException -> "连接失败"
    is javax.net.ssl.SSLException -> "TLS 校验或握手异常"
    is java.io.IOException -> "网络 I/O 异常"
    is SecurityException -> "权限不足"
    else -> "其他检测异常"
}

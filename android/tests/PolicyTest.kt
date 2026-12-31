package org.lightlink.portal
import java.time.*

fun main() {
    check(privateHost("172.16.0.1") && privateHost("192.168.0.1") && privateHost("10.0.0.1"))
    for(host in listOf("172.32.0.1","1.1.1.1","127.0.0.1","10.0.0.1@evil","10.0.0.01","10.0.0.1/","")) check(!privateHost(host))
    check(!validPrefixes(setOf("10.256")) && !validPrefixes(setOf("192.168")) && !validPrefixes(emptySet()))
    check(validPrefixes(setOf("10.41","10.42")))
    check(intervalMs(false,false,true,false)==180000L && intervalMs(true,false,true,false)==7000L)
    check(intervalMs(false,true,true,true)==10000L && intervalMs(true,true,false,true)==300000L)
    fun campus(name:String, ip:String)=campus(name,ip,wifiId("DemoNet"),setOf("10.41","10.42"))
    check(campus("DemoNet","10.41.0.1"))
    check(campus("\"DemoNet\"","10.42.255.254"))
    for(ip in listOf("192.168.1.9","10.410.1.2","10.42.300.1","10.9.2.1","::1","10.42.0")) check(!campus("DemoNet",ip))
    for(ssid in listOf("DemoNet ","demonet","<unknown ssid>","home")) check(!campus(ssid,"10.41.1.1"))
    check(classify("DDDDD upass")==Page.LOGIN)
    check(classify("<script>msga='此时间段禁止使用'</script>注销 DDDDD upass")==Page.RESTRICTED)
    check(classify("密码错误 DDDDD upass")==Page.BAD)
    check(classify("注销")==Page.ONLINE)
    check(classify("redirect")==Page.UNKNOWN)
    check(String(form("test+1","demo"))=="DDDDD=test%2B1&upass=64b8d64c0d95f9210bdb90c8960313e4123456782&R1=0&R2=1&para=00&0MKKey=123456&v6ip=")
    val t=ZonedDateTime.of(2027,1,9,23,40,0,0,zone)
    check(untilWindow(t.minusSeconds(13))==13000L)
    check(untilWindow(t.plusMinutes(26))==60000L)
    for(m in 0..35) {
        val time=t.plusMinutes(m.toLong())
        check(fast(time,null)==(m in 0..10 || m in 17..25 || m in 27..33))
        check(!fast(time,night(t)))
    }
    val end=expiry(t.toLocalDate().toString())
    check(end==t.plusMinutes(20).toInstant().toEpochMilli())
    check(!eligible(listOf(1000L),30999))
    check(eligible(listOf(1000L),31000))
    check(!eligible(listOf(0L,30000L,60000L),90000))
    check(eligible(listOf(0L,30000L,60000L),300000))
    var n=0
    for(i in 0..127) for(page in Page.entries) {
        fun bit(k:Int)=i and (1 shl k)!=0
        val yes=maySubmit(bit(0),bit(1),bit(2),page,bit(3),end-1,if(bit(4)) end-1 else end,
            if(bit(5)) end else 0,if(bit(6)) listOf(end-2) else emptyList())
        check(yes==(i==7 && page==Page.LOGIN))
        n++
    }
    println("Policy OK: $n submission combinations + network, portal, cooldown, schedule and expiry checks")
}

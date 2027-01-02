package org.lightlink.portal

import android.content.Context
import android.net.*

import android.security.keystore.*
import android.util.Base64
import java.net.*
import java.security.KeyStore
import javax.crypto.*
import javax.crypto.spec.GCMParameterSpec
import javax.net.ssl.*

val Context.p get() = getSharedPreferences("local",Context.MODE_PRIVATE)
fun Context.ensureDefaults(){
    if(p.getBoolean("defaults_v2",false))return
    synchronized(DefaultsLock){
        if(p.getBoolean("defaults_v2",false))return
        val existing=p.contains("host")||p.contains("blob")||p.contains("end")||p.contains("enabled")
        val e=p.edit()
        if(!p.contains("continuous"))e.putBoolean("continuous",!existing)
        if(!p.contains("end"))e.putString("end",java.time.LocalDate.now(zone).plusDays(30).toString())
        if(!p.contains("quiet_enabled"))e.putBoolean("quiet_enabled",false)
        // Public 3.1 profiles did not store the expected DNS. Require re-enrollment
        // before resuming any old automatic authentication, never guess the network.
        if(existing&&!privateHost(p.getString("campusDns","").orEmpty())){
            e.putBoolean("enabled",false).putBoolean("auto",false).putBoolean("setup_verified",false)
        }
        e.putBoolean("defaults_v2",true).commit()

    }
}
private object DefaultsLock
fun Context.lastDay():String {ensureDefaults();return p.getString("end",java.time.LocalDate.now(zone).plusDays(30).toString())!!}
fun Context.schoolWindow():DailyWindow? {
    ensureDefaults()
    if(!p.getBoolean("quiet_enabled",false))return null
    return runCatching{DailyWindow(p.getInt("quiet_start",-1),p.getInt("quiet_resume",-1))}.getOrNull()
}
fun Context.windowLabel():String {
    val window=schoolWindow()?:return "未设置"
    fun fmt(n:Int)=java.time.LocalTime.ofSecondOfDay(n.toLong()).toString()
    return fmt(window.start)+" – "+fmt(window.resume)
}
object Vault {
    private const val alias="campus.v1"
    private fun store()=KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    private fun key()=store().getKey(alias,null) as? SecretKey
    fun save(c:Context, data:ByteArray) {
        try {
            val k=key() ?: KeyGenerator.getInstance("AES","AndroidKeyStore").apply {
                init(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes("GCM").setEncryptionPaddings("NoPadding").setKeySize(256).build())
            }.generateKey()
            val cipher=Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE,k)
            require(cipher.iv.size==12)
            val blob=Base64.encodeToString(cipher.iv+cipher.doFinal(data),Base64.NO_WRAP)
            check(c.p.edit().putString("blob",blob).putBoolean("auto",false).commit())
        } finally { data.fill(0) }
    }
    fun read(c:Context):ByteArray {
        val b=Base64.decode(c.p.getString("blob",""),Base64.NO_WRAP)
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE,requireNotNull(key()),GCMParameterSpec(128,b,0,12))
        return cipher.doFinal(b,12,b.size-12)
    }
    fun clear(c:Context) {
        check(c.p.edit().remove("blob").putBoolean("auto",false).commit())
        store().deleteEntry(alias)
    }
}

data class Profile(val id:String,val prefixes:Set<String>,val host:String,val secure:Boolean,val bssid:String="",val dns:String="")
fun Context.profile():Profile? {
    migrateLegacyProfile()
    val host=p.getString("host","")!!
    val id=p.getString("wifi","")!!
    val prefixes=p.getString("ranges","")!!.split(",").toSet()
    if(!privateHost(host) || !validPrefixes(prefixes) || id.length!=64 || !privateHost(p.getString("campusDns","").orEmpty())) return null
    return Profile(id,prefixes,host,p.getBoolean("https",false),p.getString("ap","")!!,p.getString("campusDns","")!!)
}
data class Link(val network:Network,val ip:String,val profile:Profile)

enum class LinkState { READY, NOT_CONFIGURED, LEGACY_BSSID, NO_WIFI, PENDING, OTHER, AMBIGUOUS }
data class LinkDiagnosis(val state:LinkState,val link:Link?=null)
@Suppress("DEPRECATION")
fun Context.campusDiagnosis():LinkDiagnosis {
    val config=profile() ?: return LinkDiagnosis(LinkState.NOT_CONFIGURED)
    if(config.bssid.isNotBlank()) return LinkDiagnosis(LinkState.LEGACY_BSSID)
    val cm=getSystemService(ConnectivityManager::class.java)!!
    var wifiSeen=false
    var pending=false
    val links=cm.allNetworks.flatMap { n ->
        val caps=cm.getNetworkCapabilities(n) ?: return@flatMap emptyList<Link>()
        if(!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)) return@flatMap emptyList<Link>()
        wifiSeen=true
        val props=cm.getLinkProperties(n) ?: run { pending=true;return@flatMap emptyList<Link>() }
        val gateway=props.routes.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }?.gateway?.hostAddress
        val dns=props.dnsServers.mapNotNull { it.hostAddress }.toSet()
        if(gateway==null || dns.isEmpty() || props.linkAddresses.none { it.address is Inet4Address }) {
            pending=true;return@flatMap emptyList<Link>()
        }
        props.linkAddresses.mapNotNull { entry ->
            val ip=entry.address.hostAddress ?: return@mapNotNull null
            if(entry.address is Inet4Address && campusSignals(ip,config.prefixes,gateway,dns,config.dns)) Link(n,ip,config) else null
        }
    }
    return when {
        links.size==1 -> LinkDiagnosis(LinkState.READY,links.single())
        links.size>1 -> LinkDiagnosis(LinkState.AMBIGUOUS)
        !wifiSeen -> LinkDiagnosis(LinkState.NO_WIFI)
        pending -> LinkDiagnosis(LinkState.PENDING)
        else -> LinkDiagnosis(LinkState.OTHER)
    }
}
fun Context.campusLink():Link? = campusDiagnosis().link


fun Link.portal(data:ByteArray?=null, guard:()->Boolean={false}):Page {
    val path=if(data==null) "/" else "/0.htm"
    require(privateHost(profile.host))
    val scheme=if(profile.secure) "https" else "http"
    val conn=network.openConnection(URL(scheme,profile.host,path),java.net.Proxy.NO_PROXY) as HttpURLConnection
    try {
        conn.instanceFollowRedirects=false
        conn.useCaches=false
        conn.connectTimeout=4000
        conn.readTimeout=4000
        conn.setRequestProperty("Connection","close")
        conn.setRequestProperty("User-Agent","Mozilla/5.0")
        if(data!=null) {
            conn.requestMethod="POST"
            conn.doOutput=true
            conn.setFixedLengthStreamingMode(data.size)
            conn.setRequestProperty("Content-Type","application/x-www-form-urlencoded")
            conn.outputStream.use { check(guard()); it.write(data) }
        }
        check(conn.responseCode==200)
        val buf=ByteArray(131073)
        var len=0
        val start=android.os.SystemClock.elapsedRealtime()
        conn.inputStream.use {
            while(len<buf.size) {
                check(android.os.SystemClock.elapsedRealtime()-start<6000)
                val count=it.read(buf,len,buf.size-len)
                if(count<0) break
                len+=count
            }
        }
        check(len<buf.size)
        return classify(String(buf,0,len,charset("GB18030")))
    } finally { conn.disconnect() }
}

fun Link.internet():Boolean {
    for((addr,host) in listOf("223.5.5.5" to "dns.alidns.com","1.12.12.12" to "doh.pub")) {
        try {
            network.socketFactory.createSocket().use { raw ->
                raw.connect(InetSocketAddress(addr,443),3000)
                raw.soTimeout=3000
                val factory=SSLSocketFactory.getDefault() as SSLSocketFactory
                (factory.createSocket(raw,host,443,true) as SSLSocket).use { tls ->
                    tls.soTimeout=3000
                    tls.sslParameters=tls.sslParameters.apply { endpointIdentificationAlgorithm="HTTPS" }
                    tls.startHandshake()
                    return true
                }
            }
        } catch(_:Exception) { }
    }
    return false
}

package org.lightlink.portal

import android.content.Context
import android.net.*
import android.net.wifi.*
import android.security.keystore.*
import android.util.Base64
import java.net.*
import java.security.KeyStore
import javax.crypto.*
import javax.crypto.spec.GCMParameterSpec
import javax.net.ssl.*

val Context.p get() = getSharedPreferences("local",Context.MODE_PRIVATE)
fun Context.lastDay():String {
    p.getString("end",null)?.let { return it }
    val date=java.time.LocalDate.now(zone).toString()
    p.edit().putString("end",date).apply()
    return date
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

data class Profile(val id:String,val prefixes:Set<String>,val host:String,val secure:Boolean,val bssid:String="")
fun Context.profile():Profile? {
    val host=p.getString("host","")!!
    val id=p.getString("wifi","")!!
    val prefixes=p.getString("ranges","")!!.split(",").toSet()
    if(!privateHost(host) || !validPrefixes(prefixes) || id.length!=64) return null
    return Profile(id,prefixes,host,p.getBoolean("https",false),p.getString("ap","")!!)
}
data class Link(val network:Network,val ip:String,val profile:Profile)
@Suppress("DEPRECATION")
fun Context.campusLink():Link? {
    val config=profile() ?: return null
    val cm=getSystemService(ConnectivityManager::class.java)!!
    val wi=applicationContext.getSystemService(WifiManager::class.java)!!.connectionInfo ?: return null
    if(wi.supplicantState!=SupplicantState.COMPLETED) return null
    val ip=(0..3).joinToString(".") { ((wi.ipAddress ushr (it*8)) and 255).toString() }
    if(!campus(wi.ssid ?: return null,ip,config.id,config.prefixes)) return null
    if(config.bssid.isNotBlank() && !config.bssid.equals(wi.bssid,true)) return null
    for(n in cm.allNetworks) {
        val cap=cm.getNetworkCapabilities(n) ?: continue
        if(!cap.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || !cap.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)) continue
        if(cm.getLinkProperties(n)?.linkAddresses?.any { it.address.hostAddress==ip }==true) return Link(n,ip,config)
    }
    return null
}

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

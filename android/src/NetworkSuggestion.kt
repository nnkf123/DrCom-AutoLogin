package org.lightlink.portal
import android.content.Context
import android.net.*
import java.net.Inet4Address
data class NetworkSuggestion(val prefix:String,val dns:String)
fun Context.suggestNetwork():NetworkSuggestion? {
    val cm=getSystemService(ConnectivityManager::class.java)?:return null
    val suggestions=cm.allNetworks.flatMap{n->
        val cap=cm.getNetworkCapabilities(n)?:return@flatMap emptyList()
        if(!cap.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)||!cap.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN))return@flatMap emptyList()
        val lp=cm.getLinkProperties(n)?:return@flatMap emptyList()
        val gateway=lp.routes.firstOrNull{it.isDefaultRoute&&it.gateway is Inet4Address}?.gateway?.hostAddress?:return@flatMap emptyList()
        val dns=lp.dnsServers.mapNotNull{it.hostAddress}.filter{privateHost(it)}
        if(dns.size!=1)return@flatMap emptyList()
        lp.linkAddresses.mapNotNull{e->
            val ip=e.address.hostAddress?:return@mapNotNull null
            val prefix=ip.split('.').take(2).joinToString(".")
            if(e.address is Inet4Address&&campusSignals(ip,setOf(prefix),gateway,dns.toSet(),dns.single()))NetworkSuggestion(prefix,dns.single())else null
        }
    }.distinct()
    return suggestions.singleOrNull()
}

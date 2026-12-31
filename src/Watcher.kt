package io.github.nnkf123.lightlink

import android.app.*
import android.content.*
import android.net.*
import android.os.*
import java.time.*
import java.time.format.DateTimeFormatter

fun Context.endTime() = expiry(lastDay())
fun Context.active() = p.getBoolean("enabled",false) && System.currentTimeMillis()<endTime()
fun Context.record(s:String) {
    val now=ZonedDateTime.now(zone).format(DateTimeFormatter.ofPattern("MM-dd HH:mm:ss"))
    val history=(now+"  "+s+"\n"+p.getString("history","")).lines().take(60).joinToString("\n")
    p.edit().putString("history",history).putString("status",s).apply()
}
fun Context.launchMonitor() {
    try { startForegroundService(Intent(this,Watcher::class.java)) }
    catch(_:Exception) { record("系统限制后台启动，请打开应用重新启动") }
}
class Boot:BroadcastReceiver() {
    override fun onReceive(c:Context,i:Intent) {
        if(i.action !in listOf(Intent.ACTION_BOOT_COMPLETED,Intent.ACTION_MY_PACKAGE_REPLACED)) return
        if(c.active() && c.p.getBoolean("boot",true)) c.launchMonitor()
    }
}

class Watcher:Service() {
    companion object { @Volatile var running=false; private set }
    private val thread=HandlerThread("campus")
    private lateinit var work:Handler
    private val main=Handler(Looper.getMainLooper())
    private val cm by lazy { getSystemService(ConnectivityManager::class.java)!! }
    private val nm by lazy { getSystemService(NotificationManager::class.java)!! }
    @Volatile private var stopped=false
    private var previous=""
    @Volatile private var checks=0
    @Volatile private var responses=0
    @Volatile private var successes=0
    override fun dump(fd:java.io.FileDescriptor, writer:java.io.PrintWriter, args:Array<out String>?) {
        writer.println("running=$running auto="+p.getBoolean("auto",false)+" checks=$checks online=$successes portalReplies=$responses")
    }
    private val callback=object:ConnectivityManager.NetworkCallback() {
        override fun onAvailable(n:Network)=schedule(1200)
        override fun onLost(n:Network)=schedule(500)
        override fun onLinkPropertiesChanged(n:Network,l:LinkProperties)=schedule(1200)
    }
    private fun notification(s:String):Notification {
        val flags=PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open=PendingIntent.getActivity(this,0,Intent(this,Home::class.java),flags)
        fun act(label:String,id:Int,action:String)=Notification.Action.Builder(null as android.graphics.drawable.Icon?,label,
            PendingIntent.getService(this,id,Intent(this,Watcher::class.java).setAction(action),flags)).build()
        return Notification.Builder(this,"monitor").setSmallIcon(android.R.drawable.stat_notify_sync_noanim)
            .setContentTitle(if(p.getBoolean("auto",false)) "轻连 · 自动认证" else "轻连 · 只读监测")
            .setContentText(s).setOngoing(true).setOnlyAlertOnce(true).setContentIntent(open)
            .addAction(act("立即检测",1,"check")).addAction(act("停止",2,"stop")).build()
    }
    override fun onCreate() {
        super.onCreate()
        nm.createNotificationChannel(NotificationChannel("monitor","校园网监测",NotificationManager.IMPORTANCE_LOW))
        startForeground(21,notification("准备中"))
        thread.start()
        work=Handler(thread.looper)
        running=true
        runCatching { cm.registerNetworkCallback(NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(),callback,work) }
    }
    override fun onStartCommand(i:Intent?,flags:Int,id:Int):Int {
        if(i?.action=="stop" || !active()) {
            shutdown("监测已停止")
            return START_NOT_STICKY
        }
        schedule(0)
        return START_STICKY
    }
    private fun shutdown(msg:String) {
        stopped=true
        p.edit().putBoolean("enabled",false).apply()
        record(msg)
        stopSelf()
    }
    private fun schedule(ms:Long) {
        if(stopped) return
        work.removeCallbacks(task)
        work.postDelayed(task,ms)
    }
    private fun status(s:String) {
        if(stopped || !active()) return
        if(s!=previous) { record(s);previous=s }
        nm.notify(21,notification(s))
    }
    private fun handle(page:Page):Boolean {
        when(page) {
            Page.RESTRICTED -> {
                p.edit().putLong("block",System.currentTimeMillis()+90000).apply()
                status("校方限制时段 · 等待 90 秒")
            }
            Page.BAD -> {
                p.edit().putBoolean("auto",false).apply()
                status("账号或密码异常 · 已关闭认证")
            }
            else -> return false
        }
        return true
    }
    private fun checkNow() {
        checks++
        val link=campusLink()
        if(link==null) { status("等待 轻连 · 请确认定位与权限");return }
        val time=ZonedDateTime.now(zone)
        val page=link.portal()
        if(handle(page)) {
            if(page==Page.RESTRICTED && fast(time,null)) p.edit().putString("outage",night(time)).apply()
            return
        }
        if(link.internet()) {
            successes++
            if(p.getString("outage",null)==night(time))
                p.edit().putString("recovered",night(time)).remove("outage").apply()
            status("轻连 · 互联网可用")
            return
        }
        if(campusLink()!=link) return
        if(fast(time,null) && page in listOf(Page.ONLINE,Page.LOGIN))
            p.edit().putString("outage",night(time)).apply()
        if(page!=Page.LOGIN) { status("外网未确认 · 未见登录页");return }
        if(!p.getBoolean("auto",false)) { status("需要认证 · 只读监测");return }
        val attempts=p.getString("attempts","")!!.split(",").filter { it.isNotEmpty() }.map { it.toLong() }
        fun allowed(now:Long)=maySubmit(!stopped && active(),p.getBoolean("auto",false),campusLink()==link,
            page,false,now,endTime(),p.getLong("block",0),attempts)
        if(!allowed(System.currentTimeMillis())) { status("等待认证冷却");return }
        val data=try { Vault.read(this) } catch(_:Exception) {
            p.edit().putBoolean("auto",false).apply()
            status("凭据不可用 · 请重新录入");return
        }
        try {
            val result=link.portal(data) {
                val now=System.currentTimeMillis()
                allowed(now) && p.edit().putString("attempts",(attempts.filter { now-it<300000 }+now).joinToString(",")).commit()
                    && !stopped && active() && p.getBoolean("auto",false) && now<endTime() && campusLink()==link
            }
            responses++
            if(!handle(result)) status(if(link.internet()) "认证后外网可用" else "已提交 · 等待网络恢复")
        } finally { data.fill(0) }
    }
    private val task=object:Runnable {
        override fun run() {
            if(stopped) return
            val now=System.currentTimeMillis()
            if(!active()) {
                main.post { if(!stopped && !active()) shutdown("已停用或到期") }
                return
            }
            try {
                if(now>=p.getLong("block",0)) checkNow() else status("校方限制时段 · 等待恢复")
            } catch(_:SecurityException) { status("权限不足 · 请检查定位和本地网络") }
            catch(_:Exception) { status("网络或门户未确认 · 稍后复查") }
            val t=ZonedDateTime.now(zone)
            val wait=p.getLong("block",0)-System.currentTimeMillis()
            val interval=if(wait>0) minOf(90000L,wait) else if(fast(t,p.getString("recovered",null))) 7000L else 60000L
            schedule(minOf(interval,(endTime()-System.currentTimeMillis()).coerceAtLeast(0)))
        }
    }
    override fun onDestroy() {
        stopped=true
        running=false
        runCatching { cm.unregisterNetworkCallback(callback) }
        work.removeCallbacksAndMessages(null)
        thread.quitSafely()
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
    override fun onBind(i:Intent?)=null
}

package org.lightlink.portal

import android.app.*
import android.content.*
import android.net.*
import android.os.*
import java.time.*
import java.time.format.DateTimeFormatter

fun Context.endTime():Long {ensureDefaults();return if(p.getBoolean("continuous",false))Long.MAX_VALUE else expiry(lastDay())}
fun Context.active() = p.getBoolean("enabled",false) && System.currentTimeMillis()<endTime()
fun Context.record(s:String) {
    val now=ZonedDateTime.now(zone).format(DateTimeFormatter.ofPattern("MM-dd HH:mm:ss"))
    val history=(now+"  "+s+"\n"+p.getString("history","")).lines().take(60).joinToString("\n")
    p.edit().putString("history",history).putString("status",s).apply()
    LogArchive.append(this,s)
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
    companion object {
        @Volatile var running=false; private set
        @Volatile var lastCompletedCheckWallMs=0L; private set
        @Volatile private var checkTotal=0
        @Volatile private var onlineTotal=0
        val checkCount:Int get()=checkTotal
        val onlineCount:Int get()=onlineTotal
        @Volatile var nextCheckWallMs=0L; private set
        @Volatile var nightWakeWallMs=0L; private set
        @Volatile var nightWakeMode="off"; private set
    }
    private val thread=HandlerThread("campus")
    private lateinit var work:Handler
    private val alarms by lazy { getSystemService(AlarmManager::class.java)!! }
    private val wake by lazy {
        PendingIntent.getForegroundService(this,42,Intent(this,Watcher::class.java).setAction("restore"),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }
    @Volatile private var alarmMode="off"
    @Volatile private var scheduledElapsed=Long.MAX_VALUE
    private val recoveryAlarm by lazy {
        PendingIntent.getForegroundService(this,43,Intent(this,Watcher::class.java).setAction("recovery-wake"),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }
    private val backupGate=RecoveryWakeGate()
    private var recoveryAlarmPending=false
    private fun planWake() {
        val at=nextWake(ZonedDateTime.now(zone),schoolWindow())
        if(at<=0L||at>=endTime()) {
            alarms.cancel(wake);alarmMode="off";nightWakeMode="off";nightWakeWallMs=0L;return
        }
        if(runCatching { alarms.canScheduleExactAlarms() }.getOrDefault(false) &&
            runCatching { alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,at,wake) }.isSuccess) {
            alarmMode="exact"
        } else alarmMode=if(runCatching { alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,at,wake) }.isSuccess) "approx" else "handler"
        nightWakeMode=alarmMode;nightWakeWallMs=at
        LogArchive.append(this,"夜间唤醒安排："+if(alarmMode=="exact") "精确" else if(alarmMode=="approx") "近似" else "仅进程内")
    }
    private fun backupWake(needed:Boolean) {
        val arm=backupGate.arm(needed)
        if(!needed) {
            if(recoveryAlarmPending) runCatching { alarms.cancel(recoveryAlarm) }
            recoveryAlarmPending=false;return
        }
        if(!arm || System.currentTimeMillis()+RECOVERY_BACKUP_MS>=endTime()) return
        recoveryAlarmPending=runCatching {
            alarms.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP,SystemClock.elapsedRealtime()+RECOVERY_BACKUP_MS,recoveryAlarm)
        }.isSuccess
        if(recoveryAlarmPending) LogArchive.append(this,"校园网异常 · 已安排一次省电补唤醒")
    }
    private val main=Handler(Looper.getMainLooper())
    private val cm by lazy { getSystemService(ConnectivityManager::class.java)!! }
    private val nm by lazy { getSystemService(NotificationManager::class.java)!! }
    @Volatile private var stopped=false
    private var previous=""
    private var matched=false
    @Volatile private var offline=false
    @Volatile private var retryCount=0
    private var failureCounted=false
    @Volatile private var pendingLink=false
    private val recoveryWindow=WeakRecoveryWindow()
    private val recoveryTracker=RecoveryTracker()
    private var lastCheckAt=Long.MIN_VALUE
    private var eventDueAt=Long.MAX_VALUE
    private val callbackGate=CallbackGate()
    private val networkSwitch=NetworkSwitchTracker()
    @Volatile private var nextIntervalMs=0L
    @Volatile private var failureBackoffMs=0L
    @Volatile private var responses=0
    override fun dump(fd:java.io.FileDescriptor, writer:java.io.PrintWriter, args:Array<out String>?) {
        writer.println("running=$running auto="+p.getBoolean("auto",false)+" checks=$checkCount online=$onlineCount portalReplies=$responses matched=$matched alarm=$alarmMode nextIntervalMs=$nextIntervalMs failures="+p.getInt("failures",0)+" retryCount=$retryCount failureBackoffMs=$failureBackoffMs")
    }
    private fun persistedFailures()=p.getInt("failures",0)
    private fun effectiveFailures()=maxOf(persistedFailures(),retryCount)
    private fun resetRetry() {
        retryCount=0
        if(persistedFailures()!=0) p.edit().putInt("failures",0).apply()
    }
    private fun stats(edit:(SharedPreferences.Editor,Boolean)->Unit) {
        val day=LocalDate.now(zone).toString()
        val same=p.getString("monitor_day","")==day
        val e=p.edit()
        if(!same) {
            e.putString("monitor_day",day)
            for(k in listOf("monitor_checks","monitor_online","monitor_interrupts","monitor_recoveries")) e.putInt(k,0)
            for(k in listOf("monitor_recovery_sum","monitor_recovery_max")) e.putLong(k,0)
        }
        edit(e,same)
        e.apply()
    }
    private fun markChecked()=stats { e,same->e.putInt("monitor_checks",(if(same)p.getInt("monitor_checks",0) else 0)+1) }
    private fun markInterrupted() {
        if(recoveryTracker.interrupted(SystemClock.elapsedRealtime())) {
            recoveryWindow.connected(SystemClock.elapsedRealtime())
            stats { e,same->e.putInt("monitor_interrupts",(if(same)p.getInt("monitor_interrupts",0) else 0)+1) }
        }
    }
    private fun confirmOnline(afterAuth:Boolean=false,authMs:Long=-1L) {
        offline=false
        resetRetry()
        onlineTotal++
        recoveryWindow.confirmedOnline()
        val recovered=recoveryTracker.recovered(SystemClock.elapsedRealtime())
        stats { e,same->
            e.putInt("monitor_online",(if(same)p.getInt("monitor_online",0) else 0)+1)
            if(recovered!=null) {
                e.putInt("monitor_recoveries",(if(same)p.getInt("monitor_recoveries",0) else 0)+1)
                e.putLong("monitor_recovery_sum",(if(same)p.getLong("monitor_recovery_sum",0) else 0)+recovered)
                e.putLong("monitor_recovery_max",maxOf(if(same)p.getLong("monitor_recovery_max",0) else 0,recovered))
            }
            if(afterAuth) {
                e.putLong("monitor_last_auth",System.currentTimeMillis())
                if(authMs>=0) e.putLong("monitor_last_auth_ms",authMs)
            }
        }
        if(recovered!=null) record("网络恢复 · 观测耗时 "+(recovered/1000)+" 秒")
        if(afterAuth && authMs>=0) record("认证处理耗时 "+authMs+" 毫秒")
    }
    private fun noteOffline() {
        offline=true
        markInterrupted()
        if(!failureCounted) {
            failureCounted=true
            retryCount=(retryCount+1).coerceAtMost(16)
        }
    }
    private fun scheduleEvent(key:String, debounceMs:Long, force:Boolean=false) {
        if(!callbackGate.accept(key,force)) return
        val now=SystemClock.elapsedRealtime()
        val delay=eventDelayMs(now,lastCheckAt,NETWORK_EVENT_GAP_MS,debounceMs)
        val due=now+delay
        if(eventDueAt!=Long.MAX_VALUE && due>=eventDueAt) return
        eventDueAt=due
        schedule(delay)
    }
    private val screenReceiver=object:BroadcastReceiver() {
        override fun onReceive(c:Context,i:Intent) {
            if(i.action==Intent.ACTION_SCREEN_ON && !stopped && active() &&
                screenCheckNeeded(SystemClock.elapsedRealtime(),lastCheckAt,scheduledElapsed,offline || pendingLink)) {
                scheduleEvent("screen-on",EVENT_DEBOUNCE_MS,true)
            }
        }
    }
    private val callback=object:ConnectivityManager.NetworkCallback() {
        override fun onAvailable(n:Network) {
            val key=n.networkHandle.toString()
            if(!networkSwitch.available(key)) return
            retryCount=0 // Never clear persisted authentication cooldown on reconnect.
            recoveryWindow.connected(SystemClock.elapsedRealtime())
            scheduleEvent("available:$key",SWITCH_DEBOUNCE_MS,true)
        }
        override fun onLost(n:Network) {
            state.remove(n)
            val key=n.networkHandle.toString()
            if(networkSwitch.lost(key)) retryCount=0
            scheduleEvent("lost:$key",SWITCH_DEBOUNCE_MS)
        }
        private val state=mutableMapOf<Network,Pair<Boolean,Boolean>>()
        override fun onCapabilitiesChanged(n:Network,c:NetworkCapabilities) {
            val flags=c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) to
                c.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL)
            if(state.put(n,flags)!=flags)
                scheduleEvent("caps:${n.networkHandle}:${flags.first}:${flags.second}",EVENT_DEBOUNCE_MS)
        }
        override fun onLinkPropertiesChanged(n:Network,l:LinkProperties) {
            scheduleEvent("links:${n.networkHandle}:$l",EVENT_DEBOUNCE_MS)
        }
    }
    private fun notification(s:String):Notification {
        val flags=PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open=PendingIntent.getActivity(this,0,Intent(this,Home::class.java),flags)
        fun act(label:String,id:Int,action:String)=Notification.Action.Builder(null as android.graphics.drawable.Icon?,label,
            PendingIntent.getService(this,id,Intent(this,Watcher::class.java).setAction(action),flags)).build()
        return Notification.Builder(this,"quiet_v3").setSmallIcon(android.R.drawable.stat_notify_sync_noanim)
            .setContentTitle(if(p.getBoolean("auto",false)) "轻连 · 自动认证" else "轻连 · 只读监测")
            .setContentText(s).setOngoing(true).setOnlyAlertOnce(true).setContentIntent(open)
            .addAction(act("检查并按设置处理",1,"check")).addAction(act("停止",2,"stop")).build()
    }
    override fun onCreate() {
        super.onCreate()
        checkTotal=0
        onlineTotal=0
        lastCompletedCheckWallMs=0L
        nm.createNotificationChannel(NotificationChannel("quiet_v3","静默监测",NotificationManager.IMPORTANCE_LOW).apply { setSound(null,null);enableVibration(false);setShowBadge(false) })
        startForeground(21,notification("准备中"))
        thread.start()
        work=Handler(thread.looper)
        running=true
        runCatching {
            if(Build.VERSION.SDK_INT>=33) registerReceiver(screenReceiver,IntentFilter(Intent.ACTION_SCREEN_ON),null,work,Context.RECEIVER_NOT_EXPORTED)
            else registerReceiver(screenReceiver,IntentFilter(Intent.ACTION_SCREEN_ON),null,work)
        }
        runCatching { cm.registerNetworkCallback(NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(),callback,work) }
    }
    override fun onStartCommand(i:Intent?,flags:Int,id:Int):Int {
        if(i?.action=="stop" || !active()) {
            shutdown("监测已停止")
            return START_NOT_STICKY
        }
        if(i?.action=="recovery-wake") LogArchive.append(this,"省电补唤醒触发 · 复查网络")
        if(nightWakeWallMs!=nextWake(ZonedDateTime.now(zone),schoolWindow()) || alarmMode=="off") planWake()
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
        val delay=ms.coerceAtLeast(0L)
        scheduledElapsed=SystemClock.elapsedRealtime()+delay
        nextCheckWallMs=System.currentTimeMillis()+delay
        nextIntervalMs=delay
        work.postDelayed(task,delay)
    }
    private fun status(s:String) {
        if(stopped || !active()) return
        if(s==previous && p.getString("status","")==s) return
        record(s);previous=s
        nm.notify(21,notification(s))
    }
    private fun handle(page:Page):Boolean {
        when(page) {
            Page.RESTRICTED -> {
                val t=ZonedDateTime.now(zone)
                val delay=when { quiet(t,schoolWindow())->untilWindow(t,schoolWindow());fast(t,null,schoolWindow())->20000L;else->90000L }
                p.edit().putLong("block",System.currentTimeMillis()+delay).apply()
                status("校方限制时段 · 稍后自动重试")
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
        checkTotal++
        val diagnosis=campusDiagnosis()
        val link=diagnosis.link
        matched=link!=null
        pendingLink=diagnosis.state==LinkState.PENDING
        if(link==null) {
            offline=false
            when(diagnosis.state) {
                LinkState.NO_WIFI,LinkState.PENDING -> markInterrupted()
                else -> { recoveryTracker.abandon();recoveryWindow.abandoned() }
            }
            status(when(diagnosis.state) {
                LinkState.LEGACY_BSSID -> "旧配置绑定了 BSSID，免定位模式暂停认证"
                LinkState.NOT_CONFIGURED -> "待配置可信校园网络"
                LinkState.NO_WIFI -> "Wi-Fi 已断开 · 等待连接"
                LinkState.PENDING -> "Wi-Fi 参数尚未就绪 · 等待网关及 DNS"
                LinkState.OTHER -> "非匹配校园网 · 不探测门户"
                LinkState.AMBIGUOUS -> "多条候选网络 · 停止认证"
                else -> "等待校园 Wi-Fi · 无需开启定位"
            })
            return
        }
        val time=ZonedDateTime.now(zone)
        if(quiet(time,schoolWindow())) { status("等待校园网开放 · 校方限制时段");return }
        // Internet probe is bound to this exact Wi-Fi. Do not contact the portal if already online.
        markChecked()
        val internet=link.internet()
        when(probeAction(campusLink()==link,internet)) {
            ProbeAction.STOP -> { status("Wi-Fi 已变化 · 等待新网络");return }
            ProbeAction.ONLINE -> {
                confirmOnline()
                if(fast(time,null,schoolWindow()) || p.getString("outage",null)==night(time,schoolWindow()))
                    p.edit().putString("recovered",night(time,schoolWindow())).remove("outage").apply()
                status("轻连 · 互联网可用")
                return
            }
            else -> Unit
        }
        val page=try { link.portal() } catch(e:SecurityException) { throw e }
            catch(e:Exception) {
                if(campusLink()==link) {
                    noteOffline()
                    status("外网未确认 · 认证门户无法访问")
                    LogArchive.append(this,"门户检查异常："+diagnosticKind(e))
                } else status("Wi-Fi 已变化 · 等待新网络")
                return
            }
        val decision=probeAction(campusLink()==link,false,page)
        if(decision==ProbeAction.STOP) { status("Wi-Fi 已变化 · 不提交认证");return }
        if(handle(page)) {
            if(page==Page.RESTRICTED && fast(time,null,schoolWindow())) p.edit().putString("outage",night(time,schoolWindow())).apply()
            return
        }
        noteOffline()
        if(fast(time,null,schoolWindow()) && page in listOf(Page.ONLINE,Page.LOGIN))
            p.edit().putString("outage",night(time,schoolWindow())).apply()
        if(decision!=ProbeAction.LOGIN) { status("外网检测失败 · 未确认登录页");return }
        if(!p.getBoolean("auto",false)) { status("需要认证 · 只读监测");return }
        val attempts=p.getString("attempts","")!!.split(",").filter { it.isNotEmpty() }.map { it.toLong() }
        val cooldown=authCooldownUntil(attempts,p.getInt("failures",0))
        fun allowed(now:Long)=!quiet(ZonedDateTime.now(zone),schoolWindow()) && maySubmit(!stopped && active(),p.getBoolean("auto",false),campusLink()==link,
            page,false,now,endTime(),maxOf(p.getLong("block",0),cooldown),attempts)
        if(!allowed(System.currentTimeMillis())) { status("等待认证冷却");return }
        // Portal/network may have recovered while we were reading the login page.
        markChecked()
        val alreadyOnline=link.internet()
        if(campusLink()!=link) { status("Wi-Fi 已变化 · 不提交认证");return }
        if(alreadyOnline) { confirmOnline();status("网络已自行恢复 · 不提交认证");return }
        if(!allowed(System.currentTimeMillis())) { status("等待认证冷却");return }
        val data=try { Vault.read(this) } catch(_:Exception) {
            p.edit().putBoolean("auto",false).apply()
            status("凭据不可用 · 请重新录入");return
        }
        val authStarted=SystemClock.elapsedRealtime()
        try {
            val result=link.portal(data) {
                val now=System.currentTimeMillis()
                val day=ZonedDateTime.now(zone).toLocalDate().toString()
                val count=if(p.getString("day","")==day) p.getInt("today",0) else 0
                allowed(now) && p.edit().putInt("failures",p.getInt("failures",0)+1)
                    .putString("day",day).putInt("today",count+1).putInt("total",p.getInt("total",0)+1)
                    .putString("attempts",(attempts.filter { now-it<300000 }+now).joinToString(",")).commit()
                    && !stopped && active() && p.getBoolean("auto",false) && System.currentTimeMillis()<endTime() && campusLink()==link
            }
            responses++
            if(result==Page.RESTRICTED) retryCount=0
            if(!handle(result)) {
                val confirmed=if(campusLink()==link) {
                    markChecked()
                    link.internet() && campusLink()==link
                } else false
                if(confirmed) {
                    confirmOnline(afterAuth=true,authMs=SystemClock.elapsedRealtime()-authStarted)
                    status("认证后外网可用")
                } else {
                    noteOffline()
                    status("已提交 · 等待网络恢复")
                }
            }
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
            lastCheckAt=SystemClock.elapsedRealtime()
            val start=lastCheckAt
            val late=scheduleLateMs(start,scheduledElapsed)
            eventDueAt=Long.MAX_VALUE
            failureCounted=false
            try {
                if(quiet(ZonedDateTime.now(zone),schoolWindow())) status("等待校园网开放 · 校方限制时段")
                else if(now>=p.getLong("block",0)) checkNow() else status("校方限制时段 · 等待恢复")
            } catch(_:SecurityException) { status("权限不足 · 请检查本地网络权限") }
            catch(e:Exception) { if(matched) noteOffline(); status("检测异常 · 稍后复查"); LogArchive.append(this@Watcher,"检测异常分类："+diagnosticKind(e)) }
            val t=ZonedDateTime.now(zone)
            val failures=effectiveFailures()
            val delay=nextCheckDelayMs(t,getSystemService(PowerManager::class.java)!!.isInteractive,matched,offline,
                p.getString("recovered",null),failures,p.getLong("block",0),schoolWindow())
            val recoveryDelay=recoveryDelayMs(delay,recoveryWindow.remaining(SystemClock.elapsedRealtime()),
                pendingLink || (matched && offline),!quiet(t,schoolWindow()) && System.currentTimeMillis()>=p.getLong("block",0))
            val scheduled=minOf(recoveryDelay,(endTime()-System.currentTimeMillis()).coerceAtLeast(0L))
            if(nightWakeWallMs!=nextWake(t,schoolWindow())) planWake()
            backupWake(matched && offline && !quiet(t,schoolWindow()) && System.currentTimeMillis()>=p.getLong("block",0))
            nextIntervalMs=scheduled
            failureBackoffMs=if(offline || failures>0) retryDelayMs(maxOf(1,failures)) else 0L
            LogArchive.append(this@Watcher,"本轮检测耗时 "+(SystemClock.elapsedRealtime()-start)+" 毫秒 · 调度延迟 "+(late/1000)+" 秒")
            LogArchive.append(this@Watcher,"监测结果："+p.getString("status","等待检查")+" · 下次检查 "+(scheduled/1000)+" 秒")
            lastCompletedCheckWallMs=System.currentTimeMillis()
            schedule(scheduled)
        }
    }
    override fun onDestroy() {
        stopped=true
        runCatching { alarms.cancel(wake) }
        runCatching { alarms.cancel(recoveryAlarm) }
        runCatching { unregisterReceiver(screenReceiver) }
        nextCheckWallMs=0L;nightWakeWallMs=0L;nightWakeMode="off"
        running=false
        lastCompletedCheckWallMs=0L
        runCatching { cm.unregisterNetworkCallback(callback) }
        work.removeCallbacksAndMessages(null)
        thread.quitSafely()
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
    override fun onBind(i:Intent?)=null
}

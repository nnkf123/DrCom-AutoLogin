package org.lightlink.portal

import android.Manifest.permission.*
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.text.*
import android.view.*
import android.widget.*
import java.time.LocalDate

class Home:Activity() {
    private val green=Color.rgb(7,86,74)
    private val mint=Color.rgb(174,248,198)
    private val ink=Color.rgb(21,46,43)
    private val muted=Color.rgb(83,108,102)
    private val white=Color.WHITE
    private lateinit var root:LinearLayout
    private lateinit var title:TextView
    private lateinit var info:TextView
    private lateinit var start:Button
    private lateinit var account:Button
    private lateinit var auto:Button
    private lateinit var end:Button
    private lateinit var log:TextView
    private lateinit var stats:TextView
    private var pendingProbe=false
    @Volatile private var testing=false
    private fun dp(v:Int)=(resources.displayMetrics.density*v).toInt()
    private fun shape(c:Int,r:Int)=GradientDrawable().apply { setColor(c);cornerRadius=dp(r).toFloat() }
    private fun panel(bg:Int)=LinearLayout(this).apply {
        orientation=LinearLayout.VERTICAL
        setPadding(dp(18),dp(16),dp(18),dp(16))
        background=shape(bg,22)
        root.addView(this,LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=dp(14) })
    }
    private fun LinearLayout.label(s:String,size:Int,color:Int=ink,bold:Boolean=false)=TextView(this@Home).apply {
        text=s;textSize=size.toFloat();setTextColor(color)
        setPadding(0,dp(4),0,dp(5))
        if(bold) typeface=Typeface.DEFAULT_BOLD
        this@label.addView(this)
    }
    private fun LinearLayout.button(s:String,bg:Int=Color.rgb(231,244,239),fg:Int=green,action:()->Unit)=Button(this@Home).apply {
        text=s;isAllCaps=false;textSize=15f;setTextColor(fg)
        background=shape(bg,15);stateListAnimator=null
        setOnClickListener { action() }
        this@button.addView(this,LinearLayout.LayoutParams(-1,dp(49)).apply { topMargin=dp(9) })
    }
    private fun settings()=startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+packageName)))
    private fun say(s:String)=Toast.makeText(this,s,Toast.LENGTH_LONG).show()
    private fun granted(name:String)=checkSelfPermission(name)==PackageManager.PERMISSION_GRANTED
    private fun missing()=buildList {
        if(!granted(ACCESS_FINE_LOCATION)) { add(ACCESS_COARSE_LOCATION);add(ACCESS_FINE_LOCATION) }
        if(Build.VERSION.SDK_INT>=33 && !granted(POST_NOTIFICATIONS)) add(POST_NOTIFICATIONS)
        if(Build.VERSION.SDK_INT>=37 && !granted(ACCESS_LOCAL_NETWORK)) add(ACCESS_LOCAL_NETWORK)
    }
    private fun networkForm() {
        val fields=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            setPadding(dp(22),0,dp(22),0)
            importantForAutofill=View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        }
        fun field(label:String,initial:String="")=EditText(this).apply {
            isSingleLine=true;isSaveEnabled=false;hint=label
            inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions=android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            setText(initial);fields.addView(this)
        }
        val name=field("Wi-Fi 名称（精确匹配）")
        fields.button("填入当前 Wi-Fi 名称") {
            if(!granted(ACCESS_FINE_LOCATION)) { say("请先允许精确定位");settings();return@button }
            @Suppress("DEPRECATION")
            val wifi=runCatching { applicationContext.getSystemService(android.net.wifi.WifiManager::class.java)?.connectionInfo?.ssid }.getOrNull()
            if(wifi.isNullOrBlank() || wifi=="<unknown ssid>") say("未识别 Wi-Fi，请检查系统定位")
            else name.setText(wifi.removeSurrounding("\""))
        }
        val ranges=field("网段前两段，用逗号分隔",p.getString("ranges","")!!)
        val host=field("门户内网 IPv4，不含协议与路径",p.getString("host","")!!)
        val ap=field("可选 · 固定 BSSID",p.getString("ap","")!!)
        val tls=CheckBox(this).apply { text="HTTPS（证书须匹配 IP）";isChecked=p.getBoolean("https",true);fields.addView(this) }
        val dialog=AlertDialog.Builder(this).setTitle("可信网络")
            .setMessage("仅支持 10.x 的 /16 网段。修改网络后会停用自动认证并清除旧凭据，请先做只读验证。")
            .setView(ScrollView(this).apply { addView(fields) }).setNegativeButton("取消",null)
            .setPositiveButton("保存",null).create()
        dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        dialog.show()
        dialog.getButton(-1).setOnClickListener {
            val ssid=name.text.toString()
            val ip=host.text.toString().trim()
            val prefixes=ranges.text.toString().replace('，',',').split(",").map { it.trim() }.toSet()
            val mac=ap.text.toString().trim().lowercase()
            if(ssid.isBlank() || ssid=="<unknown ssid>" || ssid.toByteArray().size>32 ||
                !privateHost(ip) || !validPrefixes(prefixes) ||
                (mac.isNotEmpty() && (!Regex("([a-f0-9]{2}:){5}[a-f0-9]{2}").matches(mac) || mac=="02:00:00:00:00:00"))) {
                say("请检查 Wi-Fi、内网 IP、网段及 BSSID 格式");return@setOnClickListener
            }
            val next=Profile(wifiId(ssid),prefixes,ip,tls.isChecked,mac)
            if(next==profile()) { dialog.dismiss();return@setOnClickListener }
            confirm("确认更换可信网络？原认证信息将从本应用清除，需要重新录入。") {
                halt()
                if(runCatching { Vault.clear(this) }.isFailure) { say("清除失败，未更改网络");return@confirm }
                p.edit().putString("host",ip).putString("wifi",next.id).putString("ranges",prefixes.joinToString(","))
                    .putBoolean("https",tls.isChecked).putString("ap",mac).apply()
                dialog.dismiss();say("已保存，请先仅检测一次")
            }
        }
    }
    private fun probe() {
        if(testing) return
        if(profile()==null) { networkForm();return }
        val needs=missing().filterNot { it==POST_NOTIFICATIONS }
        if(needs.isNotEmpty()) { pendingProbe=true;requestPermissions(needs.toTypedArray(),10);return }
        testing=true
        say("只读检测中，不会提交账号")
        Thread {
            val msg=try {
                val link=campusLink()
                if(link==null) "未匹配可信网络，请检查定位与网络配置"
                else {
                    val page=link.portal()
                    when {
                        page==Page.RESTRICTED -> "当前时段受限"
                        link.internet() -> "互联网可用"
                        page==Page.LOGIN -> "已识别登录表单，未提交"
                        else -> "未能确认门户或外网"
                    }
                }
            } catch(_:Exception) { "门户不可用，请检查本地网络权限或配置" }
            testing=false
            runOnUiThread { if(!isFinishing && !isDestroyed) say(msg) }
        }.start()
    }
    private fun begin() {
        if(profile()==null) { networkForm();return }
        if(System.currentTimeMillis()>=endTime()) { say("已到期，请先修改截止日");return }
        val permissions=missing()
        if(permissions.isNotEmpty()) { requestPermissions(permissions.toTypedArray(),9);return }
        p.edit().putBoolean("enabled",true).apply()
        launchMonitor()
        refresh()
    }
    override fun onRequestPermissionsResult(code:Int,names:Array<out String>,results:IntArray) {
        super.onRequestPermissionsResult(code,names,results)
        if(code==10) {
            if(pendingProbe && missing().none { it!=POST_NOTIFICATIONS }) probe() else say("缺少检测权限")
            pendingProbe=false
            return
        }
        if(code==9 && missing().isEmpty()) begin() else say("请在应用设置中开启精确位置、通知和本地网络权限")
    }
    private fun halt() {
        p.edit().putBoolean("enabled",false).apply()
        stopService(Intent(this,Watcher::class.java))
        record("已手动停止")
        refresh()
    }
    private fun configure() {
        if(profile()==null) { networkForm();return }
        val fields=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            setPadding(dp(22),0,dp(22),0)
            importantForAutofill=View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        }
        fun secret(s:String)=EditText(this).apply {
            hint=s;isSingleLine=true;isSaveEnabled=false
            inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions=android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            fields.addView(this)
        }
        val id=secret("学号或账号")
        val pass=secret("校园网密码")
        val dialog=AlertDialog.Builder(this).setTitle("仅保存在此设备")
            .setMessage("本地加密保存等效认证信息。若使用 HTTP，存在伪造热点和重放风险。请只在可信校园网启用。")
            .setView(fields).setNegativeButton("取消",null).setPositiveButton("加密保存",null).create()
        dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        dialog.setOnDismissListener { id.text.clear();pass.text.clear() }
        dialog.show()
        dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        dialog.getButton(-1).setOnClickListener {
            if(id.text.isBlank() || pass.text.isEmpty()) { say("两项均需填写");return@setOnClickListener }
            runCatching { Vault.save(this,form(id.text.toString(),pass.text.toString())) }
                .onSuccess { dialog.dismiss();refresh();say("已保存，自动认证仍关闭") }
                .onFailure { say("无法保存，请检查系统密钥库") }
        }
    }
    private fun confirm(s:String,action:()->Unit) {
        AlertDialog.Builder(this).setMessage(s).setNegativeButton("取消",null)
            .setPositiveButton("确认") { _,_->action();refresh() }.show()
    }
    private fun switchAuto() {
        if(p.getBoolean("auto",false)) {
            p.edit().putBoolean("auto",false).apply()
            if(Watcher.running) launchMonitor()
            refresh()
        } else if(System.currentTimeMillis()>=endTime()) say("已到期，请先修改截止日")
        else if(!p.contains("blob")) configure()
        else confirm("确认已停用其他自动认证工具，并接受明文 HTTP 门户可能存在的风险？只在指定 Wi-Fi 和授权网段内提交。") {
            p.edit().putInt("failures",0).putBoolean("auto",true).apply()
            begin()
        }
    }
    private fun date() {
        val d=LocalDate.parse(lastDay())
        DatePickerDialog(this,{_,y,m,day->
            p.edit().putString("end",LocalDate.of(y,m+1,day).toString()).apply()
            if(System.currentTimeMillis()>=endTime()) halt() else if(Watcher.running) launchMonitor()
            refresh()
        },d.year,d.monthValue-1,d.dayOfMonth).show()
    }
    override fun onCreate(saved:Bundle?) {
        super.onCreate(saved)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val scroll=ScrollView(this).apply {
            setBackgroundColor(Color.rgb(241,246,243))
            setOnApplyWindowInsetsListener { view,insets->
                val bars=insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                view.setPadding(bars.left,bars.top,bars.right,bars.bottom);insets
            }
        }
        root=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            setPadding(dp(18),dp(16),dp(18),dp(30))
        }
        scroll.addView(root)
        root.label("轻连  /  LIGHTLINK",14,green,true).setPadding(dp(3),dp(6),0,dp(18))
        panel(green).apply {
            title=label("",27,white,true)
            info=label("",15,mint)
            start=button("",mint,green) { if(Watcher.running) halt() else begin() }
            button("仅检测一次",Color.rgb(27,110,94),white) { probe() }
            stats=label("",13,mint)
        }
        panel(white).apply {
            label("校园认证",19,ink,true)
            label("仅在指定 Wi-Fi 与网段内生效\n手机热点和家庭网络自动跳过",14,muted)
            button("配置可信网络") { networkForm() }
            account=button("") { configure() }
            auto=button("") { switchAuto() }
            button("清除本机凭据",white,Color.rgb(157,64,41)) {
                confirm("清除后将停止自动认证，保留只读检测。") {
                    runCatching { Vault.clear(this@Home) }.onFailure { say("清除失败，请重试") }
                    if(Watcher.running) launchMonitor()
                }
            }
        }
        panel(white).apply {
            label("后台运行",19,ink,true)
            addView(Switch(this@Home).apply {
                text="重启解锁后恢复监测";setTextColor(ink);minHeight=dp(50)
                isChecked=p.getBoolean("boot",true)
                setOnCheckedChangeListener { _,b->p.edit().putBoolean("boot",b).apply() }
            })
            end=button("") { date() }
            addView(Switch(this@Home).apply {
                text="持续运行（忽略截止日）";setTextColor(ink);minHeight=dp(50)
                isChecked=p.getBoolean("continuous",false)
                setOnCheckedChangeListener { _,b->
                    p.edit().putBoolean("continuous",b).apply()
                    if(System.currentTimeMillis()>=endTime()) halt() else if(Watcher.running) launchMonitor()
                    refresh()
                }
            })
            label("定位仅用于识别 Wi-Fi 名称。请开启系统定位，在权限中允许始终访问精确位置。小米系统请允许自启动并将省电策略设为无限制。",14,muted)
            button("打开应用设置") { settings() }
            button("关闭界面 · 保留当前监测",white) { finishAndRemoveTask() }
        }
        panel(white).apply {
            label("最近记录  ·  北京时间",17,ink,true)
            log=label("",13,muted)
            button("清空记录") { p.edit().remove("history").apply();refresh() }
        }
        root.label("3.1.0 beta 01    /    非官方校园网助手",12,muted)
        setContentView(scroll)
    }
    private fun refresh() {
        val on=Watcher.running
        val enabled=p.getBoolean("auto",false)
        val day=LocalDate.now(zone).toString()
        val today=if(p.getString("day","")==day) p.getInt("today",0) else 0
        stats.text="认证尝试   今日 $today 次   ·   累计 "+p.getInt("total",0)+" 次"
        title.text=when { profile()==null->"待配置网络"; System.currentTimeMillis()>=endTime()->"已到期"; !on->"监测已停止";enabled->"自动认证中";else->"只读监测中" }
        info.text=if(on) p.getString("status","等待网络状态") else if(enabled) "启动后将自动检测并认证" else "未开启认证 · 不会提交账号"
        start.text=if(on) "停止监测" else if(enabled) "开始自动监测" else "启动只读监测"
        account.text=if(p.contains("blob")) "更新本机凭据" else "录入校园网凭据"
        auto.text=if(enabled) "关闭自动认证" else "启用自动认证"
        end.isEnabled=!p.getBoolean("continuous",false)
        end.text="截止日   "+lastDay()+"  ·  含当天"
        log.text=p.getString("history","暂无记录")
    }
    private val ui=Handler(Looper.getMainLooper())
    private val update=object:Runnable {
        override fun run() { refresh();ui.postDelayed(this,1500) }
    }
    override fun onResume() { super.onResume();update.run() }
    override fun onPause() { ui.removeCallbacks(update);super.onPause() }
}

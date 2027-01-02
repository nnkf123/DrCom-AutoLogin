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
    private val blue=Color.rgb(52,93,175)
    private val green=Color.rgb(32,118,75)
    private val mint=Color.rgb(230,237,249)
    private val ink=Color.rgb(23,40,58)
    private val muted=Color.rgb(102,117,133)
    private val white=Color.WHITE
    private val background=Color.rgb(244,246,248)
    private val line=Color.rgb(224,229,235)
    private val danger=Color.rgb(176,65,53)
    private lateinit var root:LinearLayout
    private lateinit var title:TextView
    private lateinit var info:TextView
    private lateinit var pill:TextView
    private lateinit var start:TextView
    private lateinit var account:TextView
    private lateinit var end:TextView
    private lateinit var homeAuto:Switch
    private lateinit var settingsAuto:Switch
    private lateinit var boot:Switch
    private lateinit var continuous:Switch
    private lateinit var meta:TextView
    private lateinit var autoSub:TextView
    private lateinit var next:TextView
    private lateinit var night:TextView
    private lateinit var nightSub:TextView
    private lateinit var average:TextView
    private lateinit var countChecks:TextView
    private lateinit var countOnline:TextView
    private lateinit var countRecover:TextView
    private lateinit var logRows:LinearLayout
    private lateinit var savedLog:TextView
    private lateinit var pages:FrameLayout
    private lateinit var pageViews:Array<ScrollView>
    private lateinit var navViews:Array<LinearLayout>
    private lateinit var navIcons:Array<Glyph>
    private lateinit var navTexts:Array<TextView>
    private val filterButtons=mutableListOf<TextView>()
    private var currentPage=0
    private var backRegistered=false
    private val pageBack by lazy { android.window.OnBackInvokedCallback { selectPage(0) } }
    private var logFilter=0
    private var renderedLog=""
    private var archiveDay:LocalDate?=null
    private var archiveEntries:List<String> = emptyList()
    private var archiveLoading=false
    private var archiveNotice=""
    private var archiveRequest=0
    private var displayLimit=60
    private var startupAt=SystemClock.elapsedRealtime()
    private lateinit var dateLabel:TextView
    private lateinit var logSummary:TextView
    private lateinit var showMore:TextView
    private lateinit var probeButton:View
    private lateinit var monitorButton:LinearLayout
    private lateinit var monitorHint:TextView
    private lateinit var setupProgress:TextView
    private lateinit var windowSetting:TextView
    private lateinit var networkSetting:TextView
    private var guideAfterProbe=false
    private var probeResult=""
    private var probeResultAt=0L
    private var rendering=false
    private var pendingProbe=false
    @Volatile private var testing=false
    private fun dp(v:Int)=(resources.displayMetrics.density*v).toInt()
    private fun shape(c:Int,r:Int,stroke:Int?=null)=GradientDrawable().apply {
        setColor(c);cornerRadius=dp(r).toFloat(); if(stroke!=null) setStroke(dp(1),stroke)
    }
    private fun vertical()=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
    private fun horizontal()=LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL }
    private fun txt(s:String,size:Int,color:Int=ink,bold:Boolean=false)=TextView(this).apply {
        text=s;textSize=size.toFloat();setTextColor(color);includeFontPadding=false
        if(bold) typeface=Typeface.DEFAULT_BOLD
    }
    private fun space(parent:LinearLayout,h:Int){parent.addView(View(this),LinearLayout.LayoutParams(1,dp(h)))}
    private fun separator(parent:LinearLayout){parent.addView(View(this).apply { setBackgroundColor(line) },LinearLayout.LayoutParams(-1,dp(1)))}
    private fun heading(parent:LinearLayout,s:String,action:String?=null,onAction:(()->Unit)?=null){
        val row=horizontal()
        row.addView(txt(s,14,ink,true),LinearLayout.LayoutParams(0,-2,1f))
        if(action!=null&&onAction!=null) row.addView(txt(action,12,blue,true).apply { gravity=Gravity.CENTER;setPadding(dp(6),0,0,0);minHeight=dp(44);setOnClickListener { onAction() } })
        parent.addView(row,LinearLayout.LayoutParams(-1,dp(39)))
    }
    private fun card(parent:LinearLayout,pad:Int=14,r:Int=17)=vertical().apply {
        background=shape(white,r,line);setPadding(dp(pad),dp(pad),dp(pad),dp(pad))
        parent.addView(this,LinearLayout.LayoutParams(-1,-2))
    }
    private fun glyph(name:String,color:Int=muted,size:Int=24)=Glyph(this,name,color).apply {
        importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
        layoutParams=LinearLayout.LayoutParams(dp(size),dp(size))
    }
    private fun buttonView(s:String,icon:String?,primary:Boolean,action:()->Unit)=horizontal().apply {
        gravity=Gravity.CENTER;isClickable=true;isFocusable=true;contentDescription=s
        background=if(primary)shape(blue,13) else shape(white,13,line)
        if(icon!=null) addView(glyph(icon,if(primary)white else muted,20),LinearLayout.LayoutParams(dp(20),dp(20)).apply { rightMargin=dp(7) })
        addView(txt(s,14,if(primary)white else ink,true))
        setOnClickListener { action() }
        minimumHeight=dp(48)
    }
    private fun switchControl()=Switch(this).apply {
        showText=false;minWidth=dp(48);minHeight=dp(48)
        thumbTintList=null;trackTintList=null;splitTrack=false
        thumbDrawable=shape(white,16,Color.rgb(208,215,224)).apply{setSize(dp(21),dp(21))}
        trackDrawable=android.graphics.drawable.StateListDrawable().apply{
            addState(intArrayOf(android.R.attr.state_checked),shape(blue,16).apply{setSize(dp(42),dp(25))})
            addState(intArrayOf(),shape(Color.rgb(163,173,185),16).apply{setSize(dp(42),dp(25))})
        }
        switchMinWidth=dp(42)
    }
    private fun pairRow(parent:LinearLayout,icon:String,label:String,sub:String):Pair<TextView,TextView> {
        val row=horizontal();row.addView(glyph(icon,muted,19),LinearLayout.LayoutParams(dp(19),dp(19)).apply { rightMargin=dp(11) })
        val v=vertical();v.addView(txt(label,14,ink,true));val desc=txt(sub,11,muted);space(v,4);v.addView(desc)
        row.addView(v,LinearLayout.LayoutParams(0,-2,1f));val value=txt("",13,ink,true).apply { gravity=Gravity.END }
        row.addView(value,LinearLayout.LayoutParams(-2,-2));row.setPadding(0,dp(9),0,dp(9));row.minimumHeight=dp(53)
        parent.addView(row,LinearLayout.LayoutParams(-1,-2));return value to desc
    }
    private fun settingRow(parent:LinearLayout,label:String,subtitle:String,action:()->Unit,color:Int=ink):TextView {
        val row=horizontal();val v=vertical();val text=txt(label,14,color,false);v.addView(text)
        if(subtitle.isNotEmpty()){space(v,4);v.addView(txt(subtitle,11,muted))}
        row.addView(v,LinearLayout.LayoutParams(0,-2,1f));row.addView(glyph("chev",muted,19),LinearLayout.LayoutParams(dp(19),dp(19)))
        row.minimumHeight=dp(56);row.setPadding(0,dp(10),0,dp(10));row.isClickable=true;row.isFocusable=true
        row.setOnClickListener { action() };parent.addView(row,LinearLayout.LayoutParams(-1,-2));return text
    }
    private fun switchRow(parent:LinearLayout,label:String,subtitle:String,control:Switch) {
        val row=horizontal();val v=vertical();v.addView(txt(label,14))
        if(subtitle.isNotEmpty()){space(v,4);v.addView(txt(subtitle,11,muted))}
        row.addView(v,LinearLayout.LayoutParams(0,-2,1f));control.contentDescription=label
        row.addView(control,LinearLayout.LayoutParams(-2,-2));row.minimumHeight=dp(56);row.setPadding(0,dp(3),0,dp(3));parent.addView(row,LinearLayout.LayoutParams(-1,-2))
    }
    private fun metric(parent:LinearLayout,label:String,first:Boolean=false):TextView {
        val item=vertical().apply{setPadding(if(first)0 else dp(12),0,dp(5),0)}
        val value=txt("0",25,ink,true);item.addView(value);space(item,5);item.addView(txt(label,11,muted))
        parent.addView(item,LinearLayout.LayoutParams(0,-2,1f));return value
    }
    private fun settings()=startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+packageName)))
    private fun say(s:String)=Toast.makeText(this,s,Toast.LENGTH_LONG).show()
    private fun granted(name:String)=checkSelfPermission(name)==PackageManager.PERMISSION_GRANTED
    private fun missing()=buildList {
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
        val prior=profile()
        fun label(text:String){fields.addView(txt(text,13,ink,true).apply{setPadding(0,dp(13),0,dp(3))})}
        fields.addView(txt("先连接学校 Wi-Fi。下列信息用于防止在其他网络提交密码，不会自动发送认证。",13,muted))
        label("网络备注（可选）")
        val name=field("例如：我的校园网",p.getString("network_label","")!!)
        label("校园网段")
        val ranges=field("例如 10.1,10.2（仅 10.x /16）",p.getString("ranges","")!!)
        label("校园 DNS")
        val dns=field("学校分配的内网 DNS IPv4",prior?.dns.orEmpty())
        fields.addView(buttonView("读取当前 Wi-Fi 参数",null,false){
            if(missing().isNotEmpty()){say("请先在设置引导中授予本地网络权限")}
            else {
                val suggestion=runCatching{suggestNetwork()}.getOrNull()
                if(suggestion==null)say("当前网络无法唯一识别，请核对学校网络资料")
                else {
                    ranges.setText(suggestion.prefix);dns.setText(suggestion.dns)
                    say("已填入当前网段与 DNS，请核对；没有自动保存")
                }
            }
        },LinearLayout.LayoutParams(-1,dp(48)))
        label("认证门户")
        val host=field("学校提供的内网登录页 IPv4",p.getString("host","")!!)
        val tls=CheckBox(this).apply { text="使用 HTTPS（推荐，证书须匹配门户 IP）";isChecked=p.getBoolean("https",true);fields.addView(this) }
        fields.addView(txt("仅支持兼容 Dr.COM DDDDD/upass 表单的门户，不是所有校园网均可使用。",12,muted))
        val dialog=AlertDialog.Builder(this).setTitle("可信网络")
            .setMessage("第 1 步：核对可信网络。若已有配置，修改关键网络信息后必须重新验证。")
            .setView(ScrollView(this).apply { addView(fields) }).setNegativeButton("取消",null)
            .setPositiveButton("保存",null).create()
        dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        dialog.show()
        dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        dialog.getButton(-1).setOnClickListener {
            val label=name.text.toString().trim()
            val ip=host.text.toString().trim()
            val prefixes=ranges.text.toString().replace('，',',').split(",").map { it.trim() }.toSet()
            val dnsValue=dns.text.toString().trim()
            if(label.length>32||!privateHost(ip)||!validPrefixes(prefixes)||!privateHost(dnsValue)){
                say("请检查门户 IPv4、校园 DNS 及网段格式");return@setOnClickListener
            }
            val old=profile()
            val next=Profile(old?.id?:wifiId(label.ifBlank{"campus"}),prefixes,ip,tls.isChecked,"",dnsValue)
            if(next==old){
                p.edit().putString("network_label",label).apply();dialog.dismiss();refresh();showSetupGuide();return@setOnClickListener
            }
            fun saveNetwork(){
                if(old!=null||p.contains("blob")){
                    halt()
                    if(runCatching{Vault.clear(this)}.isFailure){say("清除失败，未更改网络");return}
                }
                p.edit().putString("host",ip).putString("wifi",next.id).putString("ranges",prefixes.joinToString(","))
                    .putBoolean("https",tls.isChecked).putString("ap","").putString("campusDns",next.dns)
                    .putString("network_label",label).putBoolean("setup_verified",false).apply()
                dialog.dismiss();refresh();showSetupGuide()
            }
            if(old!=null||p.contains("blob"))confirm("更换关键网络信息会暂停监测并清除该网络的旧凭据。确定更换？"){saveNetwork()}
            else saveNetwork()

        }
    }
    private fun probe() {
        if(testing) return
        if(profile()==null) { showSetupGuide();return }
        val needs=missing().filterNot { it==POST_NOTIFICATIONS }
        if(needs.isNotEmpty()) { pendingProbe=true;requestPermissions(needs.toTypedArray(),10);return }
        testing=true
        refresh()
        say("只读检测中，不会提交账号")
        Thread {
            val msg=try {
                val link=campusLink()
                if(link==null) "未匹配校园网特征，未提交"
                else if(quiet(java.time.ZonedDateTime.now(zone),schoolWindow())) "校方限制时段，未探测门户"
                else {
                    val online=link.internet()
                    if(campusLink()!=link) "Wi-Fi 已变化，未提交"
                    else if(online) "互联网可用"
                    else {
                        val page=link.portal()
                        when {
                            campusLink()!=link -> "Wi-Fi 已变化，未提交"
                            page==Page.RESTRICTED -> "当前时段受限"
                            page==Page.LOGIN -> "已识别登录表单，未提交"
                            else -> "未能确认门户或外网"
                        }
                    }
                }
            } catch(_:Exception) { "门户不可用，请检查本地网络权限或配置" }
            testing=false
            runOnUiThread { if(!isFinishing && !isDestroyed){
                val verified=msg=="互联网可用"||msg=="已识别登录表单，未提交"
                if(verified)p.edit().putBoolean("setup_verified",true).apply()
                probeResult=msg;probeResultAt=SystemClock.elapsedRealtime();refresh()
                if(guideAfterProbe){guideAfterProbe=false;AlertDialog.Builder(this).setTitle(if(verified)"只读检测通过" else "只读检测未通过").setMessage(msg+"。本次没有提交账号。").setPositiveButton("返回设置引导"){_,_->showSetupGuide()}.show()}
                else say(msg)
            } }
        }.start()
    }
    private fun begin() {
        if(profile()==null) { showSetupGuide();return }
        if(System.currentTimeMillis()>=endTime()) { date();return }
        val permissions=missing()
        if(permissions.isNotEmpty()) { requestPermissions(permissions.toTypedArray(),9);return }
        p.edit().putBoolean("enabled",true).apply()
        startupAt=SystemClock.elapsedRealtime()
        launchMonitor()
        refresh()
    }
    override fun onRequestPermissionsResult(code:Int,names:Array<out String>,results:IntArray) {
        super.onRequestPermissionsResult(code,names,results)
        if(code==10) {
            if(pendingProbe && missing().none { it!=POST_NOTIFICATIONS }) probe() else {guideAfterProbe=false;say("缺少检测权限")}
            pendingProbe=false
            return
        }
        if(code==11){showSetupGuide();return}
        if(code==9 && missing().isEmpty()) begin() else say("请在应用设置中开启本地网络权限")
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
                .onSuccess { dialog.dismiss();refresh();showSetupGuide() }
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
        else if(!p.contains("blob")||!verifiedSetup())showSetupGuide()
        else confirm("确认开启自动认证？仅在匹配可信网段、网关、校园 DNS、登录表单时提交。请关闭其他认证工具。"+if(profile()?.secure==true)"使用 HTTPS 校验门户证书。" else "HTTP 无法验证学校身份，存在伪造热点及重放风险。") {
            p.edit().putInt("failures",0).putBoolean("auto",true).apply()
            begin()
        }
    }
    private fun verifiedSetup()=p.getBoolean("setup_verified",p.contains("blob")&&profile()!=null)
    private fun showSetupGuide(){
        val configured=profile()!=null
        val permission=missing().isEmpty()
        val verified=configured&&verifiedSetup()
        val credentials=p.contains("blob")
        val running=Watcher.running
        val body=vertical().apply{setPadding(dp(20),dp(4),dp(20),dp(12))}
        val guide=AlertDialog.Builder(this).setTitle("设置引导").setView(ScrollView(this).apply{addView(body)}).setNegativeButton("关闭",null).create()
        fun go(action:()->Unit){guide.dismiss();action()}
        fun permissionAction(){if(missing().isNotEmpty())requestPermissions(missing().toTypedArray(),11) else settings()}
        fun validateAction(){guideAfterProbe=true;probe()}
        fun startAction(){
            val options=if(credentials)arrayOf("自动认证", "仅只读监测") else arrayOf("仅只读监测")
            AlertDialog.Builder(this).setTitle("选择运行方式").setItems(options){_,ix->
                if(credentials&&ix==0){if(p.getBoolean("auto",false))begin()else switchAuto()}
                else {p.edit().putBoolean("auto",false).apply();begin()}
            }.setNegativeButton("取消",null).show()
        }
        val next=when{!permission->1;!configured->2;!verified->3;!running->5;else->0}
        body.addView(txt(if(next==0)"已可正常使用" else "请按顺序完成以下设置",16,ink,true))
        space(body,5);body.addView(txt(if(next==0)"网络与监测均已就绪，可按需修改。" else "先连接学校 Wi-Fi，确认可信网络，再决定是否录入账号。",12,muted))
        space(body,12);separator(body)
        fun step(number:Int,title:String,description:String,ok:Boolean,allowed:Boolean,actionLabel:String,action:()->Unit){
            val row=horizontal().apply{setPadding(0,dp(11),0,dp(11));minimumHeight=dp(68)}
            val mark=txt(if(ok)"✓" else number.toString(),13,if(ok)green else blue,true).apply{gravity=Gravity.CENTER;background=shape(if(ok)Color.rgb(233,245,237)else mint,20)}
            row.addView(mark,LinearLayout.LayoutParams(dp(28),dp(28)).apply{rightMargin=dp(10)})
            val v=vertical();v.addView(txt(title,14,ink,true));space(v,4);v.addView(txt(description,11,muted));row.addView(v,LinearLayout.LayoutParams(0,-2,1f))
            val actionText=txt(actionLabel,12,if(allowed)blue else muted,true).apply{gravity=Gravity.CENTER;setPadding(dp(9),0,0,0)}
            row.addView(actionText,LinearLayout.LayoutParams(dp(64),dp(48)))
            row.isEnabled=allowed;row.isClickable=allowed;row.isFocusable=allowed;row.alpha=if(allowed)1f else 0.65f
            row.setOnClickListener{if(allowed)go(action)}
            body.addView(row,LinearLayout.LayoutParams(-1,-2));separator(body)
        }
        step(1,"本地网络权限","读取 Wi-Fi 网关和 DNS，不要求定位。",permission,true,if(permission)"已授权" else "授权"){permissionAction()}
        step(2,"可信校园网络","填写网段、DNS 和兼容 Dr.COM 的门户地址。",configured,permission,if(configured)"编辑" else "配置"){networkForm()}
        step(3,"只读验证","检查网络匹配与外网/登录表单，不提交账号。",verified,permission&&configured,if(verified)"重测" else "检测"){validateAction()}
        step(4,"账号与密码（可选）","若只需要监测，可跳过；凭据在本机加密。",credentials,permission&&configured&&verified,if(credentials)"修改" else "录入"){configure()}
        step(5,"启动监测","可选只读或自动认证，运行后可在首页暂停。",running,permission&&configured&&verified,if(running)"模式" else "启动"){startAction()}
        space(body,10)
        if(next!=0){
            val title=when(next){1->"授权本地网络";2->"配置可信网络";3->"开始只读验证";else->"选择运行方式"}
            body.addView(buttonView(title,null,true){go{
                when(next){1->permissionAction();2->networkForm();3->validateAction();else->startAction()}
            }},LinearLayout.LayoutParams(-1,dp(48)))
        }else body.addView(txt("设置完成，可直接关闭。",12,green).apply{gravity=Gravity.CENTER})
        guide.show()
    }
    private fun monitorAction(){
        when{
            profile()==null -> showSetupGuide()
            System.currentTimeMillis()>=endTime() -> date()
            Watcher.running -> confirm("暂停后不会自动检查或认证，配置会保留。确定暂停监测？"){halt()}
            else -> begin()
        }
    }
    private fun editWindow(){
        val items=vertical().apply{setPadding(dp(22),dp(12),dp(22),dp(8))}
        items.addView(txt("普通校园网无需设置。仅在学校明确限制时间段时启用；结束后尝试恢复，不绕过校方限制。",13,muted))
        val enabled=CheckBox(this).apply{text="启用每日限制时段";isChecked=schoolWindow()!=null;items.addView(this)}
        fun input(label:String,value:Int?)=EditText(this).apply{
            hint=label;isSingleLine=true;setText(value?.let{java.time.LocalTime.ofSecondOfDay(it.toLong()).toString()}.orEmpty());items.addView(this)
        }
        items.addView(txt("开始时间（北京时间，HH:mm[:ss]）",12,muted))
        val a=input("例如 22:00",p.getInt("quiet_start",-1).takeIf{it>=0})
        items.addView(txt("结束时间（北京时间，HH:mm[:ss]）",12,muted))
        val b=input("例如 22:05",p.getInt("quiet_resume",-1).takeIf{it>=0})
        val dlg=AlertDialog.Builder(this).setTitle("校方限制时段").setView(items).setNegativeButton("取消",null).setPositiveButton("保存",null).create()
        dlg.show();dlg.getButton(-1).setOnClickListener{
            val window=runCatching{DailyWindow(java.time.LocalTime.parse(a.text.toString().trim()).toSecondOfDay(),java.time.LocalTime.parse(b.text.toString().trim()).toSecondOfDay())}.getOrNull()
            if(enabled.isChecked&&window==null){say("时刻格式有误，或开始与结束相同");return@setOnClickListener}
            val e=p.edit().putBoolean("quiet_enabled",enabled.isChecked)
            if(window!=null)e.putInt("quiet_start",window.start).putInt("quiet_resume",window.resume)
            e.remove("recovered").remove("outage").apply()
            if(Watcher.running)launchMonitor()
            dlg.dismiss();refresh()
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
    private inner class Glyph(c:Context,private val name:String,var color:Int):View(c) {
        override fun onDraw(canvas:Canvas) {
            super.onDraw(canvas);canvas.save()
            val scale=minOf(width,height)/24f;canvas.translate((width-24f*scale)/2,(height-24f*scale)/2);canvas.scale(scale,scale)
            val p=Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color=this@Glyph.color;style=Paint.Style.STROKE;strokeWidth=1.8f;strokeCap=Paint.Cap.ROUND;strokeJoin=Paint.Join.ROUND }
            fun path(vararg xy:Float){val guide=Path();guide.moveTo(xy[0],xy[1]);for(i in 2 until xy.size step 2)guide.lineTo(xy[i],xy[i+1]);canvas.drawPath(guide,p)}
            fun circle(x:Float,y:Float,r:Float){canvas.drawCircle(x,y,r,p)}
            fun rect(l:Float,t:Float,r:Float,b:Float){canvas.drawRoundRect(l,t,r,b,1.5f,1.5f,p)}
            when(name){
                "wifi"->{
                    // Standard circular, concentric arcs with a centered dot; no stretched ellipse.
                    canvas.drawArc(-1f,4f,25f,30f,225f,90f,false,p)
                    canvas.drawArc(3f,8f,21f,26f,225f,90f,false,p)
                    canvas.drawArc(7f,12f,17f,22f,225f,90f,false,p)
                    p.style=Paint.Style.FILL;circle(12f,18.5f,1.35f)
                }
                "home"->{path(3f,11f,12f,3f,21f,11f);path(5f,10f,5f,21f,10f,21f,10f,15f,14f,15f,14f,21f,19f,21f,19f,10f)}
                "logs"->{rect(5f,3f,20f,21f);path(8f,7f,17f,7f);path(8f,11f,17f,11f);path(8f,15f,14f,15f)}
                "gear"->{circle(12f,12f,7f);circle(12f,12f,2.5f);for(i in 0..7){val angle=i*Math.PI/4;path((12+7*kotlin.math.cos(angle)).toFloat(),(12+7*kotlin.math.sin(angle)).toFloat(),(12+9.5*kotlin.math.cos(angle)).toFloat(),(12+9.5*kotlin.math.sin(angle)).toFloat())}}
                "refresh"->{canvas.drawArc(4f,4f,20f,20f,45f,290f,false,p);path(20f,4f,20f,10f,14f,10f)}
                "clock"->{circle(12f,12f,9f);path(12f,6f,12f,12f,16f,15f)}
                "moon"->{val q=Path().apply { moveTo(19.5f,15f);cubicTo(9f,19f,5f,9f,9f,3f);cubicTo(1f,5f,1f,16f,8f,20f);cubicTo(13f,23f,18f,20f,19.5f,15f) };canvas.drawPath(q,p)}
                "shield"->{path(12f,3f,20f,6f,20f,12f,18f,17f,12f,21f,6f,17f,4f,12f,4f,6f,12f,3f);path(8.5f,12f,11f,14.5f,16f,9f)}
                "chev"->path(9f,6f,15f,12f,9f,18f)
                "pulse"->path(3f,12f,7f,12f,10f,5f,14f,19f,17f,12f,21f,12f)
                else->circle(12f,12f,8f)
            }
            canvas.restore()
        }
        fun recolor(c:Int){color=c;invalidate()}
    }
    override fun onCreate(saved:Bundle?) {
        super.onCreate(saved)
        ensureDefaults()
        window.statusBarColor=background;window.navigationBarColor=background
        root=vertical().apply{
            setBackgroundColor(this@Home.background)
            setOnApplyWindowInsetsListener{v,i->val bars=i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout());v.setPadding(bars.left,bars.top,bars.right,bars.bottom);i}
        }
        val top=horizontal().apply{setPadding(dp(18),0,dp(12),0)}
        top.addView(txt("轻连",23,ink,true),LinearLayout.LayoutParams(0,-2,1f))
        val settingsIcon=glyph("gear",muted,24)
        val gearButton=FrameLayout(this).apply{
            addView(settingsIcon,FrameLayout.LayoutParams(dp(24),dp(24),Gravity.CENTER))
            contentDescription="设置";importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_YES;isClickable=true;isFocusable=true
            setOnClickListener{selectPage(2)}
        }
        top.addView(gearButton,LinearLayout.LayoutParams(dp(48),dp(48)));root.addView(top,LinearLayout.LayoutParams(-1,dp(58)))
        pages=FrameLayout(this);root.addView(pages,LinearLayout.LayoutParams(-1,0,1f))
        val bodies=Array(3){vertical().apply{setPadding(dp(18),dp(4),dp(18),dp(22))}}
        pageViews=Array(3){i->ScrollView(this).apply{isFillViewport=false;clipToPadding=false;addView(bodies[i],FrameLayout.LayoutParams(-1,-2));pages.addView(this,FrameLayout.LayoutParams(-1,-1))}}
        buildHome(bodies[0]);buildLogPage(bodies[1]);buildSettings(bodies[2])
        separator(root)
        val nav=horizontal().apply{setBackgroundColor(Color.rgb(250,251,252));gravity=Gravity.CENTER;setPadding(dp(4),0,dp(4),0)}
        val names=arrayOf("首页","日志","设置");val icons=arrayOf("home","logs","gear")
        navIcons=Array(3){i->glyph(icons[i],muted,23)}
        navTexts=Array(3){i->txt(names[i],11,muted,true).apply{gravity=Gravity.CENTER}}
        navViews=Array(3){i->vertical().apply{gravity=Gravity.CENTER;minimumHeight=dp(55);addView(navIcons[i],LinearLayout.LayoutParams(dp(23),dp(23)));space(this,5);addView(navTexts[i]);contentDescription=names[i];isFocusable=true;isClickable=true;setOnClickListener{selectPage(i)};nav.addView(this,LinearLayout.LayoutParams(0,-1,1f))}}
        root.addView(nav,LinearLayout.LayoutParams(-1,dp(61)))
        setContentView(root)
        // DecorView is created by setContentView; before this, HyperOS PhoneWindow can throw.
        window.decorView.windowInsetsController?.setSystemBarsAppearance(
            WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
            WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS)
        selectPage(saved?.getInt("page",0)?.coerceIn(0,2)?:0)
        refresh()
    }
    override fun onSaveInstanceState(out:Bundle){out.putInt("page",currentPage);super.onSaveInstanceState(out)}
    private fun selectPage(i:Int) {
        currentPage=i
        pageViews.forEachIndexed{j,v->v.visibility=if(i==j) View.VISIBLE else View.GONE}
        if(::navViews.isInitialized)for(j in 0..2){
            navViews[j].isSelected=i==j;navIcons[j].recolor(if(i==j)blue else muted);navTexts[j].setTextColor(if(i==j)blue else muted)
        }
        if(Build.VERSION.SDK_INT>=33){
            if(i!=0&&!backRegistered){onBackInvokedDispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,pageBack);backRegistered=true}
            else if(i==0&&backRegistered){onBackInvokedDispatcher.unregisterOnBackInvokedCallback(pageBack);backRegistered=false}
        }
        if(i==1) renderLogs()
    }
    private fun buildHome(body:LinearLayout){
        val hero=card(body,17,21)
        val headingRow=horizontal();val l=vertical()
        pill=txt("正常运行",11,green,true).apply{setPadding(dp(10),dp(6),dp(10),dp(6));background=shape(Color.rgb(234,245,238),20)}
        l.addView(pill,LinearLayout.LayoutParams(-2,-2))
        space(l,14);title=txt("校园网已连接",25,ink,true);l.addView(title);space(l,5);info=txt("等待网络状态",12,muted);l.addView(info)
        headingRow.addView(l,LinearLayout.LayoutParams(0,-2,1f))
        val badge=FrameLayout(this).apply{background=shape(mint,17);addView(glyph("wifi",blue,32),FrameLayout.LayoutParams(dp(32),dp(32),Gravity.CENTER))}
        headingRow.addView(badge,LinearLayout.LayoutParams(dp(56),dp(56)).apply{gravity=Gravity.TOP;leftMargin=dp(6)})
        hero.addView(headingRow);space(hero,16);separator(hero)
        val mode=horizontal();val modeText=vertical();modeText.addView(txt("自动认证",14,ink,true));space(modeText,4);autoSub=txt("",11,muted);modeText.addView(autoSub)
        mode.addView(modeText,LinearLayout.LayoutParams(0,-2,1f));homeAuto=switchControl();homeAuto.contentDescription="自动认证";mode.addView(homeAuto);hero.addView(mode)
        homeAuto.setOnCheckedChangeListener{_,_->if(!rendering) { switchAuto();refresh() }}
        space(hero,12)
        monitorButton=buttonView("启动监测",null,true){monitorAction()}
        hero.addView(monitorButton,LinearLayout.LayoutParams(-1,dp(48)))
        monitorHint=txt("",11,muted).apply{gravity=Gravity.CENTER;setPadding(0,dp(7),0,0)}
        hero.addView(monitorHint,LinearLayout.LayoutParams(-1,-2))
        space(body,11);val actions=horizontal()
        probeButton=buttonView("仅检测一次","refresh",false){probe()}
        actions.addView(probeButton,LinearLayout.LayoutParams(0,dp(48),1f).apply{rightMargin=dp(8)})
        actions.addView(buttonView("查看日志","logs",false){selectPage(1)},LinearLayout.LayoutParams(0,dp(48),1f));body.addView(actions)
        space(body,15);heading(body,"今日概况","运行详情  ›"){showMetrics()};separator(body)
        val metrics=horizontal().apply { setPadding(0,dp(14),0,dp(14)) }
        countChecks=metric(metrics,"检测次数",true);metrics.addView(View(this).apply{setBackgroundColor(line)},LinearLayout.LayoutParams(dp(1),dp(38)))
        countOnline=metric(metrics,"确认在线");metrics.addView(View(this).apply{setBackgroundColor(line)},LinearLayout.LayoutParams(dp(1),dp(38)))
        countRecover=metric(metrics,"网络恢复");body.addView(metrics);separator(body)
        val avgRow=horizontal().apply{setPadding(0,dp(10),0,dp(5))};avgRow.addView(glyph("pulse",muted,17),LinearLayout.LayoutParams(dp(17),dp(17)).apply{rightMargin=dp(6)})
        avgRow.addView(txt("平均观测恢复耗时",12,muted),LinearLayout.LayoutParams(0,-2,1f));average=txt("暂无样本",13,ink,true);avgRow.addView(average);body.addView(avgRow)
        space(body,10);heading(body,"运行计划");val plan=card(body,12,16);next=pairRow(plan,"clock","下次检查","预计 · 低频省电").first;separator(plan)
        val nw=pairRow(plan,"moon","限制时段后恢复","未设置");night=nw.first;nightSub=nw.second
        space(body,11);val hint=horizontal();hint.addView(glyph("shield",muted,18),LinearLayout.LayoutParams(dp(18),dp(18)).apply{rightMargin=dp(5)});hint.addView(txt("仅在可信校园网进行自动认证",11,muted));body.addView(hint)
        meta=txt("",11,muted) // Detailed metrics are available from the overview action.
    }
    private fun buildLogPage(body:LinearLayout) {
        body.addView(txt("运行日志",24,ink,true));space(body,7);body.addView(txt("按时间排列，仅显示脱敏记录。",12,muted));space(body,15)
        val box=card(body,13,16).apply{background=shape(mint,16,line)}
        val lineRow=horizontal();lineRow.addView(glyph("logs",blue,20),LinearLayout.LayoutParams(dp(20),dp(20)).apply{rightMargin=dp(7)});lineRow.addView(txt("今日日志自动保存",14,ink,true));box.addView(lineRow)
        space(box,7);savedLog=txt("下载 / LightLink",12,muted);box.addView(savedLog)
        space(body,8)
        val selector=horizontal()
        dateLabel=txt("选择日期  ▾",13,blue,true).apply{gravity=Gravity.CENTER_VERTICAL;setPadding(dp(8),0,dp(8),0);minimumHeight=dp(48);setOnClickListener{chooseLogDate()}}
        selector.addView(dateLabel,LinearLayout.LayoutParams(0,dp(48),1f))
        selector.addView(txt("实时",12,muted,true).apply{gravity=Gravity.CENTER;minimumWidth=dp(64);setOnClickListener{recentLogs()}},LinearLayout.LayoutParams(-2,dp(48)))
        body.addView(selector)
        val filters=horizontal();listOf("全部","异常","恢复 / 在线").forEachIndexed{ix,name->
            val b=txt(name,12,muted,true).apply{gravity=Gravity.CENTER;setPadding(dp(12),0,dp(12),0);minHeight=dp(44);setOnClickListener{logFilter=ix;displayLimit=60;renderedLog="";renderLogs()}}
            filterButtons.add(b);filters.addView(b,LinearLayout.LayoutParams(-2,dp(44)).apply{rightMargin=dp(6)})
        };body.addView(filters)
        val row=horizontal()
        logSummary=txt("最近记录",13,ink,true);row.addView(logSummary,LinearLayout.LayoutParams(0,-2,1f))
        row.addView(txt("弹窗查看  ›",12,blue,true).apply{gravity=Gravity.CENTER;minimumHeight=dp(48);setOnClickListener{showLogs()}},LinearLayout.LayoutParams(-2,dp(48)))
        body.addView(row);separator(body)
        logRows=vertical();body.addView(logRows)
        showMore=txt("加载更多",13,blue,true).apply{gravity=Gravity.CENTER;minimumHeight=dp(48);setOnClickListener{displayLimit+=60;renderedLog="";renderLogs()}}
        body.addView(showMore)
        space(body,12);body.addView(txt("日志不包含认证账号、密码或请求内容。",11,muted))
    }
    private fun recentLogs(){
        archiveRequest++;archiveDay=null;archiveLoading=false;archiveEntries=emptyList();archiveNotice="";displayLimit=60;renderedLog="";renderLogs()
    }
    private fun chooseLogDate(){
        val today=LocalDate.now(zone);val selected=archiveDay?:today
        val picker=DatePickerDialog(this,{_,y,m,d->loadDay(LocalDate.of(y,m+1,d))},selected.year,selected.monthValue-1,selected.dayOfMonth)
        picker.datePicker.maxDate=System.currentTimeMillis();picker.show()
    }
    private fun loadDay(day:LocalDate){
        val request=++archiveRequest;archiveDay=day;archiveLoading=true;archiveEntries=emptyList();archiveNotice="";displayLimit=60;renderedLog="";renderLogs()
        Thread{
            val result=runCatching{readOwnLogDay(applicationContext,day)}.getOrElse{ArchiveResult(emptyList(),"读取失败，请重试")}
            runOnUiThread{
                if(!isFinishing&&!isDestroyed&&request==archiveRequest){
                    archiveLoading=false;archiveEntries=result.entries;archiveNotice=result.notice;renderedLog="";renderLogs()
                }
            }
        }.start()
    }
    private fun visibleLogs():List<String>{
        val entries=if(archiveDay!=null)archiveEntries else p.getString("history","").orEmpty().lines().filter{it.isNotBlank()}
        return entries.filter{logFilter==0||logKind(it.substringAfter("  ",it))==logFilter}
    }
    private fun renderLogs() {
        if(!::logRows.isInitialized)return
        val selected=visibleLogs()
        val key="${archiveDay}:${archiveLoading}:${archiveNotice}:${logFilter}:${displayLimit}:"+selected.take(displayLimit).joinToString("\n")
        filterButtons.forEachIndexed{ix,b->b.background=shape(if(ix==logFilter)mint else white,22,line);b.setTextColor(if(ix==logFilter)blue else muted);b.isSelected=ix==logFilter}
        savedLog.render(p.getString("log_state","文件尚未写入")?:"文件尚未写入")
        dateLabel.render((archiveDay?.toString()?:"选择日期")+"  ▾")
        logSummary.render(if(archiveLoading)"读取中…" else (if(archiveDay==null)"实时 · " else "快照 · ")+"${selected.size} 条")
        showMore.visibility=if(selected.size>displayLimit)View.VISIBLE else View.GONE
        if(renderedLog==key)return
        renderedLog=key;logRows.removeAllViews()
        if(archiveLoading||selected.isEmpty()){
            val empty=txt(if(archiveLoading)"正在读取本机日志…" else if(archiveNotice.isNotEmpty())archiveNotice else "暂无符合条件的日志",13,muted)
            empty.setPadding(0,dp(22),0,dp(22));logRows.addView(empty);return
        }
        selected.take(displayLimit).forEach{entry->
            val pair=entry.split("  ",limit=2);val message=if(pair.size==2)pair[1]else entry
            val kind=logKind(message)
            val r=horizontal().apply{gravity=Gravity.TOP;setPadding(0,dp(12),0,dp(12));minimumHeight=dp(48)}
            val dot=View(this).apply{background=shape(when(kind){1->Color.rgb(183,118,37);2->green;else->Color.rgb(125,156,210)},9)}
            r.addView(dot,LinearLayout.LayoutParams(dp(7),dp(7)).apply{topMargin=dp(5);rightMargin=dp(11)})
            val content=vertical();content.addView(txt(message,13,ink,kind!=0));if(pair.size==2){space(content,4);content.addView(txt(pair[0],11,muted))}
            r.addView(content,LinearLayout.LayoutParams(0,-2,1f));logRows.addView(r);separator(logRows)
        }
        if(archiveNotice.isNotEmpty())logRows.addView(txt(archiveNotice,11,muted))
    }
    private fun showMetrics(){
        AlertDialog.Builder(this).setTitle("今日运行详情").setMessage(
            "检测次数：${countChecks.text}（包含认证前的重复外网确认）\n确认在线：${countOnline.text}\n网络恢复：${countRecover.text}\n平均观测恢复：${average.text}\n\n${meta.text}\n\n恢复耗时从程序发现异常开始计算，并非实际断网的精确时长。").setPositiveButton("关闭",null).show()
    }
    private fun buildSettings(body:LinearLayout) {
        body.addView(txt("设置",24,ink,true));space(body,7);body.addView(txt("管理认证、后台与隐私。",12,muted));space(body,15)
        val guide=card(body,13,16)
        guide.addView(txt("设置引导",16,ink,true))
        setupProgress=txt("",12,muted);space(guide,5);guide.addView(setupProgress)
        space(guide,9);guide.addView(buttonView("打开设置引导",null,false){showSetupGuide()},LinearLayout.LayoutParams(-1,dp(46)))
        space(body,13)
        heading(body,"监测管理");val monitor=card(body,13,16)
        start=settingRow(monitor,"启动监测","可以在首页直接恢复",{monitorAction()})
        separator(monitor);settingRow(monitor,"关闭界面","后台继续运行，不等于暂停监测",{finishAndRemoveTask()})
        space(body,13)
        heading(body,"校园认证");val campus=card(body,13,16)
        networkSetting=settingRow(campus,"可信校园网络","网段、DNS、认证门户等高级信息",{ networkForm() })
        separator(campus);account=settingRow(campus,"本机凭据","本地加密保存，不显示密码",{ configure() })
        separator(campus);settingsAuto=switchControl();switchRow(campus,"自动认证","仅在可信校园网络生效",settingsAuto)
        settingsAuto.setOnCheckedChangeListener{_,_->if(!rendering){switchAuto();refresh()}}
        space(body,13);heading(body,"后台运行");val bg=card(body,13,16)
        boot=switchControl();switchRow(bg,"重启解锁后恢复监测","",boot);boot.setOnCheckedChangeListener{_,b->if(!rendering)p.edit().putBoolean("boot",b).apply()}
        separator(bg);continuous=switchControl();switchRow(bg,"持续运行","关闭后按截止日期停止",continuous)
        separator(bg);end=settingRow(bg,"截止日期","含当天",{date()})
        continuous.setOnCheckedChangeListener{_,b->if(!rendering){p.edit().putBoolean("continuous",b).apply();if(System.currentTimeMillis()>=endTime())halt()else if(Watcher.running)launchMonitor();refresh()}}
        separator(bg);settingRow(bg,"应用系统设置","管理通知、后台运行权限",{settings()})
        if(!getSystemService(AlarmManager::class.java)!!.canScheduleExactAlarms()){
            separator(bg);settingRow(bg,"设置准时唤醒（可选）","深度休眠可能推迟补登",{runCatching{startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,Uri.parse("package:"+packageName)))}.onFailure{settings()}})
        }
        separator(bg);windowSetting=settingRow(bg,"校方限制时段","可选；普通网络无须配置",{editWindow()})
        space(body,13);heading(body,"高级操作");val advanced=card(body,13,16)
        settingRow(advanced,"清除本机凭据","需再次确认",{confirm("清除后将停止自动认证，保留只读检测。"){runCatching{Vault.clear(this@Home)}.onFailure{say("清除失败，请重试")};if(Watcher.running)launchMonitor()}},danger)
        space(body,15);body.addView(txt("${packageManager.getPackageInfo(packageName,0).versionName}  ·  非官方校园网助手",11,muted));space(body,10)
    }
    private fun showLogs() {
        val dialog=Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setCancelable(true)
        dialog.setCanceledOnTouchOutside(true)
        val metrics=windowManager.currentWindowMetrics
        val insets=metrics.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        val availableWidth=(metrics.bounds.width()-insets.left-insets.right).coerceAtLeast(dp(240))
        val availableHeight=(metrics.bounds.height()-insets.top-insets.bottom).coerceAtLeast(dp(220))
        // Keep a generous exterior tap area and a permanently visible close action.
        val width=minOf((availableWidth*0.88f).toInt(),dp(450))
        val height=minOf((availableHeight*0.64f).toInt(),dp(430)).coerceAtLeast(dp(200))
        val card=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            setPadding(dp(18),dp(14),dp(18),dp(12))
            background=shape(white,22)
        }
        card.addView(TextView(this).apply {
            text=(archiveDay?.toString()?:"最近记录")+" · 北京时间";textSize=18f;typeface=Typeface.DEFAULT_BOLD;setTextColor(ink)
            setPadding(0,0,0,dp(6))
        })
        card.addView(TextView(this).apply {
            text=if(archiveDay==null)"实时记录 · 当前筛选结果" else "日期快照 · 当前筛选结果";textSize=12f;setTextColor(muted)
            maxLines=2;ellipsize=TextUtils.TruncateAt.END;setPadding(0,0,0,dp(8))
        })
        val body=ScrollView(this).apply {
            isFillViewport=false
            background=shape(Color.rgb(241,246,243),12)
            clipToPadding=true;isVerticalScrollBarEnabled=true
            addView(TextView(this@Home).apply {
                text=if(archiveLoading)"正在读取…" else visibleLogs().take(displayLimit).joinToString("\n").ifEmpty{archiveNotice.ifEmpty{"暂无符合条件的日志"}};textSize=13f;setTextColor(ink);setTextIsSelectable(true)
                setPadding(dp(10),dp(9),dp(10),dp(9));setLineSpacing(dp(2).toFloat(),1f)
            },FrameLayout.LayoutParams(-1,-2))
        }
        card.addView(body,LinearLayout.LayoutParams(-1,0,1f))
        card.addView(Button(this).apply {
            text="关闭";textSize=15f;isAllCaps=false;setTextColor(blue);background=shape(mint,14)
            stateListAnimator=null;setOnClickListener { dialog.dismiss() }
        },LinearLayout.LayoutParams(-1,dp(44)).apply { topMargin=dp(10) })
        dialog.setContentView(card)
        dialog.window?.apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(0.45f)
            setGravity(Gravity.CENTER)
        }
        dialog.show()
        dialog.window?.setLayout(width,height)
    }
    private fun refresh() {
        if(!::homeAuto.isInitialized || !::settingsAuto.isInitialized)return
        val on=Watcher.running;val enabled=p.getBoolean("auto",false)
        val day=LocalDate.now(zone).toString()
        val today=if(p.getString("day","")==day)p.getInt("today",0)else 0
        val same=p.getString("monitor_day","")==day
        fun count(k:String)=if(same)p.getInt(k,0)else 0
        val rec=count("monitor_recoveries")
        val avg=if(rec>0)p.getLong("monitor_recovery_sum",0)/rec/1000 else 0L
        val max=if(rec>0)p.getLong("monitor_recovery_max",0)/1000 else 0L
        fun duration(sec:Long)=if(sec>=60)"${sec/60}分${sec%60}秒" else "${sec}秒"
        countChecks.render(count("monitor_checks").toString());countOnline.render(count("monitor_online").toString());countRecover.render(rec.toString())
        average.render(if(rec>0)duration(avg)else "暂无样本")
        val authMs=p.getLong("monitor_last_auth_ms",-1L)
        val last=p.getLong("monitor_last_auth",0L)
        fun clockText(ms:Long,withDay:Boolean=false)=if(ms>0)java.time.Instant.ofEpochMilli(ms).atZone(zone).format(java.time.format.DateTimeFormatter.ofPattern(if(withDay)"MM-dd HH:mm:ss" else "HH:mm:ss"))else "未安排"
        val lastStr=if(last>0)clockText(last,true)else "暂无记录"
        meta.render("今日认证尝试 $today 次 · 累计 "+p.getInt("total",0)+" 次\n最近成功认证："+lastStr+"\n最长观测恢复："+(if(rec>0)duration(max)else "暂无样本")+" · 最近认证处理："+(if(authMs>=0)"${authMs/1000}.${(authMs%1000)/100}s" else "暂无样本"))
        next.render(if(on)clockText(Watcher.nextCheckWallMs)else "未运行")
        val window=schoolWindow()
        night.render(if(window==null)"未设置" else if(on)clockText(Watcher.nightWakeWallMs)else "未安排")
        nightSub.render(if(window==null)"普通监测模式" else if(!on||Watcher.nightWakeWallMs<=0)"已设置，监测暂停" else when(Watcher.nightWakeMode){"exact"->"精确唤醒已安排";"approx"->"近似唤醒已安排";else->"仅进程内"})
        val st=p.getString("status","等待网络状态").orEmpty()
        val expired=System.currentTimeMillis()>=endTime()
        val ready=Watcher.lastCompletedCheckWallMs>0L
        val state=monitorDisplay(profile()!=null,expired,active(),on,ready,SystemClock.elapsedRealtime()-startupAt<8000,st)
        val online=state.online
        title.render(state.title)
        val checkedAt=Watcher.lastCompletedCheckWallMs
        val stateInfo=if(online&&checkedAt>0)state.info+" · "+clockText(checkedAt) else state.info
        info.render(stateInfo)
        val badge=if(online)"正常运行" else if(state.starting)"启动中" else if(on)"正在监测" else "未运行"
        pill.render(badge)
        val badgeColor=if(online)green else if(on)blue else muted
        pill.setTextColor(badgeColor);pill.background=shape(if(online)Color.rgb(234,245,238)else if(on)mint else Color.rgb(230,234,238),20)
        autoSub.render(if(state.starting&&enabled)"已开启 · 正在启动检测" else if(on&&enabled)"已开启 · 按需认证" else if(on)"已关闭 · 只读监测" else if(enabled)"已开启配置 · 监测暂停时不认证" else "未开启认证")
        val action=when{profile()==null->"开始设置";expired->"修改截止日期";state.starting->"正在启动…";on->"暂停监测";else->"启动监测"}
        if(::monitorButton.isInitialized){
            val label=monitorButton.getChildAt(0) as TextView;label.render(action)
            val primary=!on||state.starting
            label.setTextColor(if(primary)white else blue)
            monitorButton.background=if(primary)shape(blue,13)else shape(white,13,line)
            monitorButton.contentDescription=action;monitorButton.isEnabled=!state.starting;monitorButton.alpha=if(state.starting)0.65f else 1f
            monitorHint.render(if(on)"暂停不会清除账号或网络配置" else if(enabled)"启动后会按已保存设置自动认证" else "启动后仅检测网络，不提交账号")
        }
        setupProgress.render(if(profile()==null)"尚未配置 · 从第 1 步开始" else if(!verifiedSetup())"网络已保存 · 请先只读检测" else if(!p.contains("blob"))"网络验证通过 · 可只读运行" else "核心配置已完成 · 随时检查")
        networkSetting.render(if(profile()!=null)"可信校园网络 · 已配置" else "配置可信校园网络")
        windowSetting.render("校方限制时段  "+windowLabel())
        if(::probeButton.isInitialized){
            probeButton.isEnabled=!testing;probeButton.alpha=if(testing)0.65f else 1f
            val label=(probeButton as? LinearLayout)?.getChildAt(1) as? TextView
            label?.render(if(testing)"检测中…" else "仅检测一次")
            if(!testing&&probeResultAt>0&&SystemClock.elapsedRealtime()-probeResultAt<12000)info.render(stateInfo+"\n只读检测："+probeResult)
        }
        rendering=true
        try {
            homeAuto.isChecked=enabled;settingsAuto.isChecked=enabled
            boot.isChecked=p.getBoolean("boot",true);continuous.isChecked=p.getBoolean("continuous",false)
            end.render("截止日期  "+lastDay());(end.parent?.parent as? View)?.isEnabled=!continuous.isChecked
            start.render(if(on)"暂停监测" else "启动监测")
            account.render(if(p.contains("blob"))"本机凭据" else "录入校园网凭据")
        }finally{rendering=false}
        if(currentPage==1)renderLogs()
    }
    private fun TextView.render(value:CharSequence?) {
        if (!TextUtils.equals(text,value)) text=value
    }
    private val ui=Handler(Looper.getMainLooper())
    private val update=object:Runnable {
        override fun run() { refresh();ui.postDelayed(this,3000) }
    }
    override fun onResume() { super.onResume();ui.removeCallbacks(update);update.run() }
    override fun onPause() { ui.removeCallbacks(update);super.onPause() }
    override fun onDestroy(){
        if(Build.VERSION.SDK_INT>=33&&backRegistered) { onBackInvokedDispatcher.unregisterOnBackInvokedCallback(pageBack);backRegistered=false }
        archiveRequest++
        super.onDestroy()
    }
    @Deprecated("Legacy Android back dispatch") override fun onBackPressed() { if(currentPage!=0)selectPage(0)else super.onBackPressed() }
}

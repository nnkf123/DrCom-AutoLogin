package org.lightlink.portal

data class MonitorDisplay(val title:String,val info:String,val online:Boolean=false,val starting:Boolean=false)
fun monitorDisplay(configured:Boolean,expired:Boolean,active:Boolean,running:Boolean,ready:Boolean,grace:Boolean,status:String):MonitorDisplay {
    if(!configured)return MonitorDisplay("待配置网络","请在设置中配置可信校园网")
    if(expired)return MonitorDisplay("已到期","请修改截止日期")
    if(!active)return MonitorDisplay("监测已停止","点击下方「启动监测」")
    if(!running)return if(grace&&!status.contains("系统限制后台启动"))MonitorDisplay("正在启动监测","等待后台服务启动",starting=true)
        else MonitorDisplay("监测未运行","点击下方「启动监测」")
    if(!ready)return MonitorDisplay("正在检测网络","正在确认校园网状态",starting=true)
    if(status.contains("互联网可用")||status.contains("认证后外网可用")||status.contains("网络已自行恢复"))
        return MonitorDisplay("校园网已连接",status,true)
    return MonitorDisplay(when{
        status.contains("非匹配") -> "非校园网"
        status.contains("Wi-Fi 已断开") -> "Wi-Fi 已断开"
        status.contains("校方限制")||status.contains("等待校园网 23") -> "等待校园网开放"
        status.contains("需要认证") -> "校园网需要认证"
        status.contains("账号或密码异常")||status.contains("凭据不可用") -> "认证信息异常"
        status.contains("权限不足") -> "缺少本地网络权限"
        else -> "正在等待网络"
    },status)
}
fun logKind(message:String):Int=when{
    listOf("异常","失败","无法访问","断开","未确认","权限不足","冷却","停止认证","尚未就绪","凭据不可用","需要认证","系统限制","校方限制","等待网络恢复").any{message.contains(it)} -> 1
    listOf("网络恢复 · 观测耗时","网络已自行恢复","互联网可用","认证后外网可用","认证处理耗时").any{message.contains(it)} -> 2
    else -> 0
}
fun parseArchiveLine(line:String,date:String):String? {
    if(!line.startsWith(date+" ")||line.length<23||line.substring(19,21)!="  ")return null
    if(runCatching{java.time.LocalDateTime.parse(line.substring(0,19).replace(' ','T'))}.isFailure)return null
    val event=safeLogEvent(line.substring(21)).trim()
    return if(event.isEmpty())null else line.substring(0,19)+"  "+event
}

@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class,androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
package app.luma.vpn

import android.content.Intent
import android.net.*
import android.os.*
import android.provider.Settings
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.*
import java.text.SimpleDateFormat
import java.util.*

@Composable fun Preferences(a:MainActivity,s:State,v:Live) {
    @Composable fun section(title:String) {Text(title,Modifier.padding(start=14.dp,top=19.dp,bottom=6.dp),color=blue,fontSize=14.sp,fontWeight=FontWeight.SemiBold)}
    @Composable fun toggle(icon:ImageVector,title:String,value:Boolean,restart:Boolean=false,edit:(State)->State) {
        Entry(icon,title,end={Switch(value,{a.modify(restart,edit)})}){a.modify(restart,edit)}
    }
    var advanced by remember {mutableStateOf(false)}
    PairedContent(Modifier.fillMaxSize().padding(horizontal=10.dp),first={
        section(tr("连接","Connection"))
        toggle(Icons.Outlined.PowerSettingsNew,tr("打开应用自动连接","Connect on launch"),s.launch){it.copy(launch=!it.launch)}
        toggle(Icons.Outlined.RestartAlt,tr("开机自动连接","Connect on boot"),s.boot){it.copy(boot=!it.boot)}
        toggle(Icons.Outlined.Sync,tr("自动重连","Reconnect"),s.reconnect,true){it.copy(reconnect=!it.reconnect)}
        toggle(Icons.Outlined.SwapHoriz,tr("故障时仅切换同国节点","Same-country failover"),s.failover,true){it.copy(failover=!it.failover)}
        if(s.failover) Small(if(s.reconnect) "    仅用同一订阅内国旗相同且检测通过的节点。国旗不明或没有备用时，重试原节点。实际出口由服务商决定。" else "    需要开启自动重连才能切换。")
        toggle(Icons.Outlined.History,tr("记住上次成功节点","Remember last node"),s.remember){it.copy(remember=!it.remember)}
        Entry(Icons.Outlined.Language,tr("优先地区","Preferred region"),s.prefer){a.dialog="prefer"}
        section(tr("网络 · 变更将重建隧道","Network · reconnects on change"))
        Entry(Icons.Outlined.Tune,tr("代理模式","Mode"),modes[s.mode]){a.dialog="mode"}
        Entry(Icons.Outlined.Apps,tr("应用分流","Applications"),if(s.strict) "严格保护中" else splits[s.split]){a.dialog="apps"}
        Entry(Icons.Outlined.SettingsEthernet,tr("高级网络设置","Advanced network"),"DNS  ·  IPv6  ·  MTU"){advanced=!advanced}
        if(advanced) {
            Entry(Icons.Outlined.Dns,"DNS",s.dns){a.dialog="dns"}
            toggle(Icons.Outlined.Language,"IPv6",s.ipv6,true){it.copy(ipv6=!it.ipv6,checks=it.checks.mapValues { entry->entry.value.copy(ipv4At=0) })}
            if(!s.strict) toggle(Icons.Outlined.Wifi,tr("局域网访问","Local network"),s.lan,true){it.copy(lan=!it.lan)}
            Entry(Icons.Outlined.SettingsEthernet,"MTU",if(s.mtu==0) "默认 1400" else s.mtu.toString()){a.dialog="mtu"}
        }
        section(tr("订阅","Subscriptions"))
        Entry(Icons.Outlined.Update,tr("自动更新周期","Auto update"),if(s.hours==0) "已关闭" else "每 "+s.hours+" 小时"){a.dialog="interval"}
        toggle(Icons.Outlined.Wifi,tr("仅非计费 Wi-Fi 更新","Unmetered Wi-Fi only"),s.wifi){it.copy(wifi=!it.wifi)}
        toggle(Icons.Outlined.Notifications,tr("流量、到期及更新提醒","Profile alerts"),s.alert){it.copy(alert=!it.alert)}
    }) {
        section(tr("外观","Appearance"))
        Entry(Icons.Outlined.Brightness6,tr("主题","Theme"),listOf("浅色","深色","跟随系统")[s.theme]){a.modify {it.copy(theme=(it.theme+1)%3)}}
        Entry(Icons.Outlined.Translate,"简体中文 / English",if(s.english) "English · primary controls" else "简体中文"){a.modify {it.copy(english=!it.english)}}
        toggle(Icons.Outlined.Animation,tr("连接动画","Animation"),s.motion){it.copy(motion=!it.motion)}
        toggle(Icons.Outlined.Speed,tr("实时网速","Live speed"),s.speed){it.copy(speed=!it.speed)}
        section(tr("隐私与安全","Privacy"))
        toggle(Icons.Outlined.VisibilityOff,tr("隐藏通知节点并防截屏","Hide node and block screenshots"),s.hide){it.copy(hide=!it.hide)}
        toggle(Icons.Outlined.Shield,tr("严格保护","Strict protection"),s.strict,true){it.copy(strict=!it.strict,mode=0)}
        Small("    严格模式关闭分流。系统级断网保护需在 VPN 设置开启。")
        Entry(Icons.Outlined.Lock,tr("加密备份","Encrypted backup")){a.dialog="save"}
        Entry(Icons.Outlined.Restore,tr("合并恢复","Restore")){a.dialog="restore"}
        section(tr("帮助与关于","Help"))
        Entry(Icons.Outlined.NetworkCheck,tr("网络诊断","Diagnostics")){a.dialog="diagnose"}
        Entry(Icons.Outlined.Info,tr("使用说明与开源许可","Help & licenses"),"Luma VPN  "+BuildConfig.VERSION_NAME+"   ·   Hiddify Core 5.9.15"){a.dialog="help"}
        Spacer(Modifier.height(20.dp))
    }
}
val splits=listOf("所有应用","仅选中应用","排除选中应用")
@Composable fun Apps(a:MainActivity,s:State,close:()->Unit) {
    val available by produceState<List<Pair<String,String>>>(emptyList()) {
        value=withContext(Dispatchers.IO){
            val pm=a.packageManager
            pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),0)
                .filter {it.activityInfo.packageName!=a.packageName}.map {it.activityInfo.packageName to it.loadLabel(pm).toString()}.distinctBy {it.first}.sortedBy {it.second}
        }
    }
    var query by remember {mutableStateOf("")}
    var mode by remember {mutableIntStateOf(s.split)}
    var selected by remember {mutableStateOf(s.apps.toSet())}
    Pop("应用分流",close) {
        Small("列出有启动图标的应用。保存时重建 VPN，轻连自身参与联网验证。")
        FlowRow {splits.forEachIndexed {i,t->FilterChip(mode==i,{mode=i},{Text(t)})}}
        if(mode!=0) {
            Field(query,"应用名称或包名"){query=it}
            Row {
                TextButton({selected=available.map {it.first}.toSet()}){Text("全选")}
                TextButton({selected=emptySet()}){Text("取消选择")}
            }
            LazyColumn(Modifier.height(280.dp)) {
                items(available.filter {it.first.contains(query,true) || it.second.contains(query,true)}) {(id,name)->
                    Row(Modifier.fillMaxWidth().clickable {selected=if(id in selected) selected-id else selected+id}.padding(vertical=9.dp),verticalAlignment=Alignment.CenterVertically) {
                        Title(name,id); Checkbox(id in selected,null)
                    }
                }
            }
        }
        if(s.strict) Small("严格保护已开启，分流列表不会生效。")
        Ok("保存并应用",mode!=1 || selected.isNotEmpty()){a.modify(true){it.copy(split=mode,apps=selected.toList())};close()}
    }
}
@Composable fun Diagnostics(a:MainActivity,s:State,v:Live,close:()->Unit) {
    var report by remember {mutableStateOf("")}
    val scope=rememberCoroutineScope()
    Pop("网络诊断",close) {
        Small("只在此页保留本次报告，网络检测会访问 Cloudflare 或 Google。")
        if(report.isNotEmpty()) Text(report,fontSize=14.sp)
        Ok("开始检测"){scope.launch {
            report="检测中…"
            report=withContext(Dispatchers.IO) {
                val cm=a.getSystemService(ConnectivityManager::class.java)
                val vpn=cm.tunnel()
                val net=cm.physical()
                val transport=when {
                    cm.getNetworkCapabilities(net)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)==true->"Wi-Fi"
                    cm.getNetworkCapabilities(net)?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)==true->"移动数据"
                    else->"其他"
                }
                val endpoint=v.node?:s.pick()
                val resolved=if(endpoint==null || net==null) "未检查" else
                    if(runCatching {net.getAllByName(endpoint.host).isNotEmpty()}.getOrDefault(false)) "通过" else "失败"
                val dns=runCatching {(vpn?:cm.physical())?.getByName("cp.cloudflare.com")!=null}.getOrDefault(false)
                val ms=if(v.active) probe(vpn) else -1
                listOf("Luma "+BuildConfig.VERSION_NAME+" · Android "+Build.VERSION.SDK_INT,"基础网络 "+if(cm.physical()!=null) "可用" else "不可用",
                    "接入网络 "+transport,"节点解析 "+resolved,"协议 "+(endpoint?.type?:"无"),
                    "DNS "+if(dns) "可解析" else "失败","服务 "+v.phase.title,"内核 "+if(v.node!=null) "已启动" else "未运行",
                    "VPN 接口 "+if(vpn!=null) "存在" else "未找到","代理 HTTPS "+if(ms>0) "$ms ms" else if(v.active) "不可用" else "未连接",
                    "IPv6 "+if(v.ipv4Only) "不可用，已限制为 IPv4" else if(s.ipv6) "开启" else "关闭",
                    "节点上次检测 "+delayText(v.node?.let {s.stats[it.id]}),"订阅更新 "+date(s.current()?.updated),
                    "启动至内核 / 隧道 "+v.initMs+" / "+v.tunMs+" ms","隧道至可用 "+v.okMs+" ms","本轮连接含重建 "+v.totalMs+" ms").joinToString("\n")
            }
        }}
        TextButton({a.copy(report)},enabled=report.isNotBlank()){Text("复制脱敏报告")}
        TextButton({report=""}){Text("清除诊断记录")}
    }
}

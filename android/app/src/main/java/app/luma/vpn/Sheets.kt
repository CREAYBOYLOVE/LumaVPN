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

import android.hardware.Camera
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.google.zxing.PlanarYUVLuminanceSource
import java.util.concurrent.atomic.AtomicBoolean

@Composable fun Sheets(a:MainActivity,s:State,v:Live) {
    val close={a.dialog=""}
    val d=a.dialog
    key(d) {
        var text by remember {mutableStateOf("")}
        when(d) {
            "connect"->Pop("允许使用当前节点连接？",close){ Ok("连接"){close();a.connect()} }
            "add"->ModalBottomSheet(onDismissRequest=close,containerColor=MaterialTheme.colorScheme.surface,sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true)) {
                Column(Modifier.navigationBarsPadding().padding(horizontal=12.dp,vertical=10.dp).verticalScroll(rememberScrollState())) {
                    Text(tr("添加订阅","Add profile"),Modifier.padding(horizontal=14.dp,vertical=6.dp),fontSize=21.sp,fontWeight=FontWeight.Bold)
                    Entry(Icons.Outlined.Link,tr("粘贴订阅链接","Paste a link")){a.dialog="link"}
                    Entry(Icons.Outlined.QrCodeScanner,tr("扫描二维码","Scan QR")){a.scan()}
                    Entry(Icons.Outlined.Photo,tr("从相册识别二维码","QR from photo")){a.gallery()}
                    Entry(Icons.Outlined.ContentPaste,tr("从剪贴板导入","Clipboard")){a.clipboard()}
                    Entry(Icons.Outlined.FolderOpen,tr("从本地文件导入","Local file")){a.openFile()}
                    Entry(Icons.Outlined.AddCircleOutline,tr("手动添加节点","Manual entry")){a.dialog="manual"}
                }
            }
            "scan"->Scan(a)
            "link","manual"->Pop(if(d=="link") tr("粘贴订阅链接","Paste a link") else tr("手动添加节点","Add node"),close) {
                if(d=="manual") Small("输入节点分享链接、单个 sing-box 出站 JSON，或填写下方 SOCKS5 节点。")
                Field(text,if(d=="manual") "分享链接 / JSON" else "URL / Base64 / 节点链接"){text=it}
                if(d=="manual" && text.isBlank()) {
                    var host by remember {mutableStateOf("")}
                    var port by remember {mutableStateOf("")}
                    var user by remember {mutableStateOf("")}
                    var pass by remember {mutableStateOf("")}
                    Field(host,"服务器"){host=it}
                    Field(port,"端口"){port=it}
                    Field(user,"用户名（可选）"){user=it}
                    Field(pass,"密码（可选）"){pass=it}
                    Ok("解析",host.isNotBlank() && port.toIntOrNull() in 1..65535){
                        a.offer(obj("type" to "socks","server" to host,"server_port" to port.toInt(),"username" to user,"password" to pass).toString())
                    }
                } else Ok(tr("继续","Continue"),text.isNotBlank()){a.offer(text)}
            }
            "codes"->Pop("选择二维码",close){
                a.codes.forEachIndexed {i,code->TextButton({a.offer(code)}){Text("二维码 "+(i+1)+" · "+code.substringBefore("://","配置").take(12)+(if(isWeb(code)) " · "+Uri.parse(code).host else ""))}}
            }
            "fetch"->Pop("获取订阅",close) {
                Text(Uri.parse(a.input).host.orEmpty())
                Small("确认后将向此服务商请求配置，导入前可查看解析结果。")
                val insecure=a.input.startsWith("http:",true)
                if(insecure) Small("HTTP 未加密，订阅令牌和节点可能泄露或被篡改。确认后也将按你的设置使用此地址更新。",red)
                Ok(if(insecure) "了解风险，继续请求" else "获取并验证"){a.import(a.input)}
            }
            "preview"->a.pending?.let { p->
                var name by remember {mutableStateOf(p.name)}
                Pop(tr("确认导入","Confirm import"),close) {
                    Field(name,"订阅名称"){name=it}
                    Small(p.format+" · 有效 "+p.nodes.size+" · 重复 "+p.duplicates+" · 失败 "+p.failed)
                    Small(p.nodes.map {it.type}.distinct().joinToString("  /  ").uppercase())
                    if(p.failed>0) Small("部分节点参数不完整、证书验证已关闭或协议不支持，仅导入有效节点。",red)
                    Small("仅导入节点，不应用远程路由和脚本。请确认来源可信。")
                    Ok("导入 "+p.nodes.size+" 个节点",name.isNotBlank()){a.accept(p.copy(name=name.trim()))}
                }
            }
            "mode"->Pop(tr("代理模式","Mode"),close) {
                modes.forEachIndexed {i,t->
                    Entry(Icons.Outlined.Tune,t,listOf("设备流量通过当前节点","按选定地区的域名后缀直连","停止 VPN，使用本地网络")[i]) {
                        if(s.strict && i!=0) a.message("请先关闭严格保护") else {a.modify(true){it.copy(mode=i)};close()}
                    }
                }
                Small("智能分流仅匹配可识别的域名，未命中仍走代理。")
                FlowRow(horizontalArrangement=Arrangement.spacedBy(5.dp)) {
                    listOf("","cn","hk","tw","jp","kr","uk","de","fr","us").forEach {value->
                        FilterChip(s.region==value,{a.modify(s.mode==1){it.copy(region=value)}},{Text(value.ifEmpty {"无"})})
                    }
                }
            }
            "apps"->Apps(a,s,close)
            "dns","mtu","prefer"-> {
                var value by remember {mutableStateOf(when(d) {"dns"->s.dns;"mtu"->s.mtu.takeIf {it>0}?.toString().orEmpty();else->s.prefer})}
                Pop(when(d){"dns"->"DNS";"mtu"->"MTU";else->"地区偏好"},close) {
                    Small(when(d){"dns"->"自动使用 https://1.1.1.1/dns-query，支持 IP、https:// 或 tls://。节点域名由当前物理网络解析。";"mtu"->"留空使用默认 1400，可输入 1280 到 1500。";else->"名称含此关键词的节点优先，例如 🇯🇵 或 东京。"})
                    Field(value,"留空恢复默认"){value=it}
                    Ok("保存"){
                        val dns=value.trim().ifBlank {State().dns}
                        if(d=="mtu" && value.isNotBlank() && value.toIntOrNull() !in 1280..1500) a.message("MTU 范围无效")
                        else if(d=="dns" && runCatching {dnsUri(dns)}.isFailure) a.message("DNS 地址无效")
                        else {a.modify(d!="prefer"){when(d){"dns"->it.copy(dns=dns);"mtu"->it.copy(mtu=value.toIntOrNull()?:0);else->it.copy(prefer=value.trim())}};close()}
                    }
                }
            }
            "interval"->Pop("更新周期",close) {
                Small("由 Android 按电量和网络条件调度，实际时间可能推迟。")
                listOf(0,6,12,24,72,168).forEach {h->TextButton({a.modify {it.copy(hours=h)};close()}) {Text(if(h==0) "关闭" else "每 $h 小时")}}
                Field(text,"自定义小时数"){text=it}
                Ok("保存",text.toIntOrNull() in 1..8760){a.modify {it.copy(hours=text.toInt())};close()}
            }
            "save","restore"->Pop(if(d=="save") "加密备份" else "恢复备份",close) {
                Small("备份含订阅令牌和认证信息。使用 AES 加密 ZIP，密码丢失无法恢复。恢复时合并订阅、收藏、别名，保留当前网络设置。")
                OutlinedTextField(text,{text=it},visualTransformation=PasswordVisualTransformation(),label={Text("密码，至少 10 位")})
                Ok("选择文件",text.length>=10){a.chooseBackup(text,d=="restore");close()}
            }
            "diagnose"->Diagnostics(a,s,v,close)
            "help"->Pop("使用说明与常见问题",close) {
                Text("通过 ＋ 导入服务商配置。核对节点数量后确认，点按电源授予 VPN 权限。")
                Small("长按节点查看详情。超过 24 小时的结果会标记为历史。若隧道已建立但联网失败，请检查订阅到期、DNS 和节点。")
                Small("小米等系统可在应用信息中允许后台运行、自启动，电池策略选无限制。开机连接需要已授权。")
                Small("严格保护会禁用分流与局域网。需在系统 VPN 设置里同时启用始终开启和阻止非 VPN 连接，才能防止服务退出时流量直连。")
                TextButton({runCatching {a.startActivity(Intent(Settings.ACTION_VPN_SETTINGS))}}){Text("打开系统 VPN 设置")}
                Small("节点测速通过各自代理访问 Cloudflare 或 Google 的 HTTPS 204 地址。显示的是上次实测延迟和时间，未通过不一定代表节点失效。")
                Head("Luma VPN "+BuildConfig.VERSION_NAME)
                Small("Hiddify Core v5.9.15 · Hiddify sing-box\nhttps://github.com/hiddify/hiddify-core\nGPL v3 及上游附加条款，非商业使用。独立界面、存储、订阅与 Android 集成。")
                Small("AndroidX、Kotlin、OkHttp、Gson、ZXing、SnakeYAML、Zip4j · Apache 2.0。完整许可证见随附源码。")
            }
        }
    }
}
@Suppress("DEPRECATION")
@Composable fun Scan(a:MainActivity) {
    val scope=rememberCoroutineScope()
    var cam by remember {mutableStateOf<Camera?>(null)}
    var torch by remember {mutableStateOf(false)}
    val reading=remember {AtomicBoolean()}
    fun release(){cam?.let {runCatching {it.setPreviewCallback(null);it.stopPreview()};it.release()};cam=null}
    DisposableEffect(Unit){onDispose {release()}}
    Pop("扫描二维码",{a.dialog=""}) {
        AndroidView(modifier=Modifier.fillMaxWidth().height(310.dp),factory={c->SurfaceView(c).apply {
            fun orient(camera:Camera) {
                val info=Camera.CameraInfo()
                Camera.getCameraInfo(0,info)
                val degrees=(display?.rotation?:0)*90
                camera.setDisplayOrientation((info.orientation-degrees+360)%360)
            }
            holder.addCallback(object:SurfaceHolder.Callback {
                override fun surfaceCreated(h:SurfaceHolder) {
                    runCatching {
                        val camera=Camera.open()
                        cam=camera
                        val p=camera.parameters
                        if("continuous-picture" in p.supportedFocusModes.orEmpty()) p.focusMode="continuous-picture"
                        camera.parameters=p
                        orient(camera)
                        camera.setPreviewDisplay(h)
                        val size=p.previewSize
                        camera.setPreviewCallback {data,_->
                            if(data!=null && reading.compareAndSet(false,true)) scope.launch {
                                val values=withContext(Dispatchers.Default){qr(PlanarYUVLuminanceSource(data,size.width,size.height,0,0,size.width,size.height,false))}
                                if(values.isNotEmpty()) {release();a.dialog="";a.decoded(values)}
                                else {delay(180);reading.set(false)}
                            }
                        }
                        camera.startPreview()
                    }.onFailure {release();a.message("摄像头不可用，请从相册选择")}
                }
                override fun surfaceChanged(h:SurfaceHolder,f:Int,w:Int,v:Int) {cam?.let {runCatching {orient(it)}}}
                override fun surfaceDestroyed(h:SurfaceHolder) {release()}
            })
        }})
        Row {
            TextButton({runCatching {cam?.let { c->val p=c.parameters;p.flashMode=if(torch) "off" else "torch";c.parameters=p;torch=!torch }}.onFailure {a.message("未能打开闪光灯")}}){Text(if(torch) "关闭手电筒" else "手电筒")}
            TextButton({release();a.gallery()}){Text("从相册选择")}
        }
    }
}

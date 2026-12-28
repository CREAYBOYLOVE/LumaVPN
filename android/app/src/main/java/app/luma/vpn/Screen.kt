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

val blue=Color(0xFF175DE5)
val scarlet=Color(0xFFE61B40)
val navy=Color(0xFF0A1F48)
val mint=Color(0xFF0B987B)
val ink=Color(0xFF0F2246)
val gray=Color(0xFF74839C)
val red=Color(0xFFE02A41)
val wash=Color(0xFFF0F5FF)
val line=Color(0xFFE1E9F6)
val round=RoundedCornerShape(20.dp)
internal fun Modifier.suitHeader()=drawBehind {
    val w=size.width
    val h=size.height
    drawRect(navy)
    fun stripe(x:Float,tint:Color) {
        drawPath(androidx.compose.ui.graphics.Path().apply {
            moveTo(x,0f);lineTo(w,0f);lineTo(w,h);lineTo(x-h*.78f,h);close()
        },tint)
    }
    stripe(w-h*2.05f,blue)
    stripe(w-h*1.68f,Color(0xFF103E9C))
    stripe(w-h*.97f,scarlet)
    for(i in 0..6) for(j in 0..4) {
        drawCircle(Color.White.copy(alpha=.16f),h*(.009f+i*.0014f),
            androidx.compose.ui.geometry.Offset(w-h*(3.25f-i*.145f+j*.1f),h*(.15f+j*.18f)))
    }
}
val neutral @Composable get()=MaterialTheme.colorScheme.surfaceVariant
val english=compositionLocalOf {false}
@Composable fun tr(c:String,e:String)=if(english.current) e else c
fun bytes(n:Long?):String {
    if(n==null) return "未提供"
    var value=n.toDouble()
    var i=0
    while(value>=1024 && i<4) {value/=1024;i++}
    return (if(i==0) n.toString() else "%.1f".format(value))+" "+listOf("B","KB","MB","GB","TB")[i]
}
fun date(value:Long?)=value?.let {SimpleDateFormat("yyyy-MM-dd HH:mm",Locale.getDefault()).format(Date(it))}?:"未提供"
fun delayText(m:Measure?)=when(m?.ms) {null,0->"未测速";-1->"未通过";-2->"检测异常";else->m.ms.toString()+" ms"}
fun testStamp(m:Measure,check:Measure?,fresh:Boolean=false):String {
    val label=if(!fresh && (!m.recentTest() || m.ms!=-2 && (m.last!=check?.last || m.ms!=check.ms))) "历史 " else ""
    val pattern=if(System.currentTimeMillis()-m.last in 0L..86399999L) "HH:mm:ss" else "MM-dd HH:mm"
    return label+(if(m.autoAlpn) "兼容 " else "")+SimpleDateFormat(pattern,Locale.getDefault()).format(Date(m.last))
}
fun region(n:Node)=Regex("[\\x{1F1E6}-\\x{1F1FF}]{2}").find(n.name)?.value?:""
@Composable fun Small(text:String,color:Color=gray)=Text(text,color=color,fontSize=13.sp,lineHeight=19.sp)
@Composable fun Head(text:String)=Text(text,fontWeight=FontWeight.SemiBold,fontSize=18.sp)
@Composable fun RowScope.Title(title:String,desc:String="") {
    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)) {
        Text(title,fontWeight=FontWeight.Medium,fontSize=16.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
        if(desc.isNotEmpty()) Small(desc)
    }
}
@Composable fun Action(icon:ImageVector,name:String,color:Color=blue,click:()->Unit) {
    IconButton(onClick=click){Icon(icon,name,tint=color)}
}
@Composable fun Entry(icon:ImageVector,title:String,desc:String="",end:@Composable (()->Unit)?=null,click:()->Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick=click).heightIn(min=56.dp).padding(horizontal=14.dp,vertical=9.dp),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(14.dp)) {
        Icon(icon,null,tint=blue,modifier=Modifier.size(22.dp))
        Title(title,desc)
        if(end!=null) end() else Icon(Icons.Outlined.ChevronRight,null,tint=gray)
    }
}
@Composable fun Screen(a:MainActivity) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        AppContent(a,wide=maxWidth>=840.dp && maxHeight>=440.dp)
    }
}
@Composable private fun AppContent(a:MainActivity,wide:Boolean) {
    val data by a.luma.state.collectAsStateWithLifecycle()
    val loadFailed by a.luma.loadFailed.collectAsStateWithLifecycle()
    val s=data?:State()
    val v by live.collectAsStateWithLifecycle()
    val note by a.luma.notice.collectAsStateWithLifecycle()
    val snackbar=remember {SnackbarHostState()}
    val dark=s.theme==1 || s.theme==2 && isSystemInDarkTheme()
    LaunchedEffect(note) { if(note.isNotEmpty()) {snackbar.showSnackbar(note);a.message("")} }
    LaunchedEffect(s.hours,s.wifi,s.profiles) {if(data!=null) schedule(a,s)}
    LaunchedEffect(s.hide) { if(s.hide) a.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE) else a.window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE) }
    val colors=if(dark) darkColorScheme(primary=Color(0xFF99BEFF),secondary=scarlet,surface=navy,background=Color(0xFF061631),surfaceVariant=Color(0xFF142F56))
        else lightColorScheme(primary=blue,secondary=scarlet,secondaryContainer=Color(0xFFDBE8FF),onSecondaryContainer=navy,surface=Color.White,background=Color.White,onBackground=ink,onSurface=ink,surfaceVariant=wash,outlineVariant=line,surfaceContainerLow=wash)
    CompositionLocalProvider(english provides s.english) {
        MaterialTheme(colorScheme=colors) {
            val titles=if(s.english) listOf("Home","Nodes","Profiles","Settings") else listOf("首页","节点","订阅","设置")
            val icons=listOf(Icons.Outlined.Home,Icons.Outlined.Hub,Icons.Outlined.Layers,Icons.Outlined.Settings)
            Scaffold(snackbarHost={SnackbarHost(snackbar)},bottomBar={
                if(!wide) Column {
                    HorizontalDivider(color=if(dark) neutral else line)
                    NavigationBar(containerColor=colors.surface,tonalElevation=0.dp) {
                        titles.forEachIndexed {i,t->
                            NavigationBarItem(a.page==i,{a.page=i},icon={Icon(icons[i],null)},label={Text(t,fontSize=12.sp)},
                                colors=NavigationBarItemDefaults.colors(selectedIconColor=Color.White,selectedTextColor=colors.primary,indicatorColor=scarlet,unselectedIconColor=gray,unselectedTextColor=gray))
                        }
                    }
                }
            }) { padding->
                Column(Modifier.padding(padding).fillMaxSize()) {
                    Row(Modifier.fillMaxWidth().height(66.dp).suitHeader().padding(start=20.dp,end=12.dp),verticalAlignment=Alignment.CenterVertically) {
                        Image(painterResource(R.drawable.logo),null,Modifier.size(36.dp))
                        Spacer(Modifier.width(11.dp))
                        Text(if(a.page==0) "Luma VPN" else titles[a.page],color=Color.White,fontSize=22.sp,fontWeight=FontWeight.ExtraBold,letterSpacing=(-.5).sp,modifier=Modifier.weight(1f))
                        if(a.page==2) Action(Icons.Outlined.Refresh,"更新全部",Color.White){refreshAll(a,s)}
                        if(data!=null && a.page!=3) Action(Icons.Outlined.Add,"添加订阅",Color.White){a.dialog="add"}
                    }
                    Box(Modifier.fillMaxWidth().height(3.dp)) {if(a.busy) LinearProgressIndicator(Modifier.fillMaxWidth())}
                    if(loadFailed) Column(Modifier.padding(24.dp)) {
                        Text("无法读取本地配置，原文件已保留。请确认手机已解锁后重试。")
                        TextButton({a.luma.load()}) {Text("重新读取")}
                    }
                    else if(data==null) Box(Modifier.fillMaxSize(),Alignment.Center) {CircularProgressIndicator()}
                    else Row(Modifier.fillMaxSize()) {
                        if(wide) {
                            NavigationRail(Modifier.width(104.dp),containerColor=colors.surface,windowInsets=WindowInsets(0)) {
                                Spacer(Modifier.height(12.dp))
                                titles.forEachIndexed {i,t->
                                    NavigationRailItem(a.page==i,{a.page=i},icon={Icon(icons[i],null)},label={Text(t,fontSize=13.sp)},
                                        colors=NavigationRailItemDefaults.colors(selectedIconColor=Color.White,selectedTextColor=colors.primary,indicatorColor=scarlet,unselectedIconColor=gray,unselectedTextColor=gray))
                                }
                            }
                            VerticalDivider()
                        }
                        Box(Modifier.weight(1f).fillMaxHeight(),contentAlignment=Alignment.TopCenter) {
                            Box(Modifier.widthIn(max=if(wide) 1100.dp else 680.dp).fillMaxSize().padding(top=if(wide && a.page!=0) 16.dp else 0.dp)) {
                                when(a.page) {
                                    0->Home(a,s,v)
                                    1->Nodes(a,s,v)
                                    2->Profiles(a,s)
                                    3->Preferences(a,s,v)
                                }
                            }
                        }
                    }
                }
            }
            Sheets(a,s,v)
        }
    }
}
// Measure the available window, including split-screen and freeform windows.
@Composable fun PairedContent(modifier:Modifier,center:Boolean=false,first:@Composable ()->Unit,second:@Composable ()->Unit) {
    BoxWithConstraints(modifier) {
        val scroll=rememberScrollState()
        if(maxWidth>=780.dp) {
            Row(Modifier.fillMaxWidth().verticalScroll(scroll).heightIn(min=maxHeight).padding(horizontal=20.dp),
                horizontalArrangement=Arrangement.spacedBy(32.dp),
                verticalAlignment=if(center) Alignment.CenterVertically else Alignment.Top) {
                Column(Modifier.weight(1f),horizontalAlignment=Alignment.CenterHorizontally) {first()}
                Column(Modifier.weight(1f),horizontalAlignment=Alignment.CenterHorizontally) {second()}
            }
        } else {
            Column(Modifier.fillMaxWidth().verticalScroll(scroll).heightIn(min=maxHeight),
                verticalArrangement=if(center && maxWidth>=540.dp) Arrangement.Center else Arrangement.Top,
                horizontalAlignment=if(center) Alignment.CenterHorizontally else Alignment.Start) {
                first()
                second()
            }
        }
    }
}
@Composable fun Home(a:MainActivity,s:State,v:Live) {
    val n=v.node?:remember(s){s.pick()}
    val connected=v.phase==Phase.ON
    val spinning=v.phase in listOf(Phase.STARTING,Phase.CHECK,Phase.RETRY,Phase.CHANGE,Phase.STOPPING)
    val warn=v.phase in listOf(Phase.BAD,Phase.LOST,Phase.FAIL)
    val color=if(connected) mint else if(warn) red else blue
    val plain=s.mode==2 && !v.active
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val tablet=maxWidth>=600.dp
        val diameter=when {
            tablet && maxHeight>=480.dp -> 246.dp
            maxHeight>=620.dp -> (maxWidth*.54f).coerceIn(192.dp,224.dp)
            else -> 192.dp
        }
        val top=if(tablet) 20.dp else ((maxHeight-460.dp)*.13f).coerceIn(10.dp,54.dp)
        PairedContent(Modifier.fillMaxSize().padding(horizontal=22.dp),center=true,first={
            Spacer(Modifier.height(top))
            Box(Modifier.fillMaxWidth().height(diameter+16.dp),Alignment.TopCenter) {
                Box(Modifier.size(diameter).shadow(14.dp,CircleShape,ambientColor=blue,spotColor=blue)
                    .background(navy,CircleShape).border(5.dp,color,CircleShape)
                    .clip(CircleShape).clickable {a.connect()},Alignment.Center) {
                    Image(painterResource(R.drawable.logo),"连接或断开",Modifier.size(diameter-24.dp).clip(CircleShape))
                }
                if(spinning && s.motion) CircularProgressIndicator(Modifier.size(diameter),color=Color.White,strokeWidth=4.dp)
                Box(Modifier.align(Alignment.BottomCenter).size(54.dp).shadow(4.dp,CircleShape)
                    .background(color,CircleShape).border(3.dp,Color.White,CircleShape).clip(CircleShape)
                    .clickable {a.connect()},Alignment.Center) {
                    Icon(Icons.Outlined.PowerSettingsNew,null,Modifier.size(29.dp),tint=Color.White)
                }
            }
            Spacer(Modifier.height(18.dp))
            val title=when {
                plain->tr("直连 · VPN 已关闭","Direct · VPN off")
                v.phase==Phase.OFF && n==null->tr("添加订阅","Add a profile")
                v.phase==Phase.OFF->tr("点击连接","Tap to connect")
                connected->tr("已连接","Connected")
                else->v.phase.title
            }
            Text(title,fontSize=if(title.length>12) 19.sp else 24.sp,fontWeight=FontWeight.SemiBold,color=if(connected||warn) color else MaterialTheme.colorScheme.onSurface)
            Spacer(Modifier.height(5.dp))
            LiveTime(v,when {
                v.error.isNotEmpty()->v.error
                plain->tr("当前使用本地网络","Using local network")
                n==null->tr("点按电源或右上角 ＋ 导入节点","Tap power or + to import")
                spinning->tr("点按电源取消","Tap power to cancel")
                else->tr("未连接","Disconnected")
            })
            if(connected && s.selected.isNotEmpty() && n!=null && s.selected!=n.id) Small("已切换到同国备用节点")
            if(v.phase==Phase.BAD && s.reconnect) Small(if(!s.failover || n?.countryFlag()==null) "正在重试原节点，不会自动换区" else "正在恢复连接，仅尝试同国备用节点")
            if(connected && v.autoAlpn) Small(tr("AnyTLS 兼容连接 · 证书校验已保留","AnyTLS compatibility · certificate checks retained"))
            if(connected && v.ipv4Only) Small(tr("当前线路 IPv6 不通，已使用 VPN 内的 IPv4","IPv6 unavailable · IPv4 over VPN"))
            if(warn) Row {
                TextButton({if(v.active) a.command(SWITCH) else a.connect()}) {Text("重试")}
                TextButton({a.page=1}){Text("切换节点")}
            }
            Spacer(Modifier.height(if(tablet && maxWidth<824.dp) 48.dp else top))
        }) {
            Surface(shape=round,color=neutral,modifier=Modifier.fillMaxWidth()) {
                Row(Modifier.clickable {if(n==null) a.dialog="add" else a.page=1}.padding(17.dp),horizontalArrangement=Arrangement.spacedBy(12.dp),verticalAlignment=Alignment.CenterVertically) {
                    Box(Modifier.size(42.dp).background(blue.copy(alpha=.09f),CircleShape),Alignment.Center) {
                        val flag=n?.let(::region).orEmpty()
                        if(flag.isEmpty()) Icon(Icons.Outlined.Language,null,tint=blue) else Text(flag,fontSize=22.sp)
                    }
                    Title(n?.let(s::label)?:tr("尚未导入订阅","No profiles"),if(n==null) tr("导入链接或二维码","Import a link or QR code") else
                        (if(s.selected.isBlank()) tr("自动优选","Automatic") else n.type.uppercase())+"  ·  "+delayText(s.stats[n.id])+(s.stats[n.id]?.let {"  "+testStamp(it,s.checks[n.id])}?:""))
                    Icon(Icons.Outlined.ChevronRight,null,tint=gray)
                }
            }
            Spacer(Modifier.height(14.dp))
            if(s.speed) Speed(a,v)
            TextButton({a.dialog="mode"}) {
                Icon(Icons.Outlined.Tune,null,Modifier.size(17.dp))
                Spacer(Modifier.width(6.dp))
                Text(if(s.english) listOf("Global","Smart routing","Direct")[s.mode] else modes[s.mode])
            }
        }
    }
}
@Composable fun LiveTime(v:Live,hint:String) {
    var ticks by remember {mutableLongStateOf(0L)}
    LaunchedEffect(v.since) { while(v.since>0) {ticks=(SystemClock.elapsedRealtime()-v.since)/1000; delay(1000)} }
    Small(if(v.since==0L) hint else "%02d:%02d:%02d".format(ticks/3600,ticks/60%60,ticks%60))
}
@Composable fun Speed(a:MainActivity,v:Live) {
    var totals by remember {mutableStateOf(false)}
    var tick by remember {mutableIntStateOf(0)}
    LaunchedEffect(v.since) {while(v.since>0){delay(1000);if(a.getSystemService(PowerManager::class.java).isInteractive) tick++}}
    Row(Modifier.fillMaxWidth().clip(round).clickable {totals=!totals}.padding(vertical=14.dp),verticalAlignment=Alignment.CenterVertically) {
        for(i in 0..1) {
            if(i==1) VerticalDivider(Modifier.height(36.dp),color=neutral)
            Column(Modifier.weight(1f),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Icon(if(i==0) Icons.Outlined.ArrowDownward else Icons.Outlined.ArrowUpward,null,Modifier.size(16.dp),tint=if(i==0) blue else scarlet)
                    Small(if(i==0) (if(totals) "累计下载" else tr("下载速度","Download")) else (if(totals) "累计上传" else tr("上传速度","Upload")))
                }
                val amount=remember(tick,totals,v){with(v.counters) {if(i==0) (if(totals) rx else down) else (if(totals) tx else up)}}
                Text(bytes(amount)+if(totals) "" else "/s",fontSize=18.sp,fontWeight=FontWeight.SemiBold)
            }
        }
    }
}
val modes=listOf("全局代理","智能分流","直连")
@Composable fun Pop(title:String,close:()->Unit,body:@Composable ColumnScope.()->Unit) {
    Dialog(onDismissRequest=close) {
        Surface(modifier=Modifier.widthIn(max=540.dp),shape=round,color=MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                Head(title);body()
                TextButton(close,Modifier.align(Alignment.End)){Text(tr("关闭","Close"))}
            }
        }
    }
}
@Composable fun Field(value:String,label:String,update:(String)->Unit) {
    OutlinedTextField(value,update,Modifier.fillMaxWidth(),label={Text(label)},shape=RoundedCornerShape(14.dp),maxLines=5)
}
@Composable fun Ok(label:String,enabled:Boolean=true,click:()->Unit) {
    Button(click,Modifier.fillMaxWidth().heightIn(min=46.dp),enabled=enabled){Text(label)}
}
fun refreshAll(a:MainActivity,s:State) =a.task {
    val targets=s.profiles.filter { it.url.isNotEmpty() && !it.paused }
    val count=targets.count {a.luma.refresh(it)}
    a.message("更新成功 $count / "+targets.size+"，失败时保留原节点")
}

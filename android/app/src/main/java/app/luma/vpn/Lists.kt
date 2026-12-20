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

import java.net.InetSocketAddress
import org.json.JSONObject

suspend fun measure(c:MainActivity,list:List<Node>)=withContext(Dispatchers.IO) {
    val net=c.getSystemService(ConnectivityManager::class.java).physical()?:throw InputError("没有可用网络")
    val queue=java.util.concurrent.ConcurrentLinkedQueue(list)
    val results=java.util.concurrent.ConcurrentHashMap<String,Int>()
    coroutineScope {
        repeat(5) {
            launch {
                while(isActive) {
                    val n=queue.poll()?:break
                    if(n.type in listOf("tuic","wireguard","hysteria","hysteria2") || JSONObject(n.config).optJSONObject("transport")?.optString("type")=="quic") continue
                    results[n.id]=runCatching {
                        val address=net.getByName(n.host)
                        val t=SystemClock.elapsedRealtime()
                        net.socketFactory.createSocket().use {it.connect(InetSocketAddress(address,n.port),3000)}
                        (SystemClock.elapsedRealtime()-t).toInt().coerceAtLeast(1)
                    }.getOrDefault(-1)
                }
            }
        }
    }
    c.luma.store.updateData { s->s.copy(stats=s.stats+results.mapValues { (id,value)->(s.stats[id]?:Measure()).record(value) }) }
    c.message("已测 "+results.size+" 个 TCP 端口，UDP 节点需连接验证")
}
fun MainActivity.modify(restart:Boolean=false,edit:(State)->State) {
    luma.scope.launch {
        runCatching {
            val next=luma.store.updateData { edit(it) }
            if(restart && live.value.active) command(if(next.mode==2 || next.current()==null) STOP else SWITCH)
        }.onFailure {message(it.hint())}
    }
}
@Composable fun Nodes(a:MainActivity,s:State,v:Live) {
    var search by remember {mutableStateOf("")}
    var group by remember {mutableStateOf("")}
    var filter by remember {mutableStateOf(0)}
    var sort by remember {mutableStateOf(0)}
    var proto by remember {mutableStateOf("")}
    var place by remember {mutableStateOf("")}
    var valid by remember {mutableStateOf(false)}
    var options by remember {mutableStateOf(false)}
    var detail by remember {mutableStateOf<Node?>(null)}
    var job by remember {mutableStateOf<Job?>(null)}
    val scope=rememberCoroutineScope()
    fun test(ns:List<Node>) {
        job=scope.launch {
            try { measure(a,ns) } catch(e:Exception) { if(e !is CancellationException) a.message(e.hint()) }
            finally {job=null}
        }
    }
    val all=remember(s.profiles){s.profiles.filterNot {it.paused}.flatMap {p->p.nodes.map { p to it } }}
    val shown=remember(s,search,group,filter,sort,proto,place,valid) {
        val matches=all.filter {(p,n)-> (group.isBlank() || p.id==group) &&
            (s.label(n).contains(search,true) || n.name.contains(search,true)) && (proto.isBlank() || n.type==proto) &&
            (place.isBlank() || region(n)==place) && (!valid || s.stats[n.id]?.ms!=-1) &&
            when(filter){1->n.id in s.favorites;2->n.id in s.recent;else->true} }
        when(sort) {
            1->matches.sortedBy {s.stats[it.second.id]?.ms?.takeIf {x->x>0}?:Int.MAX_VALUE}
            2->matches.sortedBy {s.rank(it.second)}
            else->if(filter==2) matches.sortedBy {s.recent.indexOf(it.second.id)} else matches
        }
    }
    Column(Modifier.padding(horizontal=18.dp)) {
        Row(verticalAlignment=Alignment.CenterVertically) {
            OutlinedTextField(search,{search=it},Modifier.weight(1f),singleLine=true,placeholder={Text(tr("搜索节点","Search"))},leadingIcon={Icon(Icons.Outlined.Search,null)},shape=round)
            Action(Icons.Outlined.Tune,"筛选"){options=true}
            Action(if(job!=null) Icons.Outlined.Close else Icons.Outlined.Speed,"测速"){if(job!=null) job?.cancel() else test(shown.map {it.second})}
        }
        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            listOf(tr("全部","All"),tr("收藏","Stars"),tr("最近","Recent")).forEachIndexed {i,t->FilterChip(filter==i,{filter=i},{Text(t)})}
            if(job!=null) TextButton({job?.cancel()}){Text("取消测速")}
        }
        Surface(color=neutral,shape=round) {
            Entry(Icons.Outlined.AutoAwesome,tr("自动优选","Automatic"),s.current()?.name?:tr("请先添加订阅","Import a profile"),end={if(s.selected=="") Icon(Icons.Outlined.Check,null,tint=blue)}) {
                a.modify(true){it.copy(selected="",group=group.ifBlank {it.group})}
            }
        }
        Small("  "+shown.size+" 个节点  ·  长按查看详情  ·  TCP 测速")
        LazyColumn {
            items(shown,key={it.first.id+it.second.id}) {(p,n)->
                val active=v.node?.id==n.id && v.group==p.id
                val selected=s.selected==n.id && s.current()?.id==p.id
                Row(Modifier.fillMaxWidth().combinedClickable(onClick={
                    a.modify(true){it.copy(selected=n.id,group=p.id)}
                    a.message(if(v.active) "正在切换节点" else "已选中节点")
                },onLongClick={detail=n}).padding(vertical=11.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    if(active||selected) Icon(Icons.Outlined.CheckCircle,null,tint=if(active) mint else blue,modifier=Modifier.size(18.dp))
                    Title(s.label(n),(if(active) "当前 · " else "")+p.name.take(14)+" · "+n.type.uppercase())
                    val m=s.stats[n.id]
                    Text(delayText(m),color=when {m==null->gray;m.ms<0->red;else->mint},fontSize=12.sp,modifier=Modifier.clickable {if(job==null) test(listOf(n))}.padding(vertical=12.dp))
                    Action(if(n.id in s.favorites) Icons.Outlined.Star else Icons.Outlined.StarBorder,"收藏",if(n.id in s.favorites) Color(0xFFF59E0B) else gray) {
                        a.modify {it.copy(favorites=if(n.id in it.favorites) it.favorites-n.id else it.favorites+n.id)}
                    }
                }
                HorizontalDivider()
            }
            if(shown.isEmpty()) item {Spacer(Modifier.height(30.dp));Small("没有匹配节点，请检查筛选条件或添加订阅")}
        }
    }
    if(options) Pop("筛选与排序",{options=false}) {
        @Composable fun choices(title:String,values:List<String>,index:Int,set:(Int)->Unit) {
            Small(title)
            FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                values.forEachIndexed {i,t->FilterChip(index==i,{set(i)},{Text(t)})}
            }
        }
        choices("排序",listOf("原始","延迟","可用性"),sort){sort=it}
        choices("订阅",listOf("全部")+s.profiles.map {it.name},s.profiles.indexOfFirst {it.id==group}+1){group=s.profiles.getOrNull(it-1)?.id.orEmpty()}
        val types=all.map {it.second.type}.distinct()
        choices("协议",listOf("全部")+types,types.indexOf(proto)+1){proto=types.getOrNull(it-1).orEmpty()}
        val places=all.map {region(it.second)}.filter {it.isNotBlank()}.distinct()
        choices("地区图标",listOf("全部")+places,places.indexOf(place)+1){place=places.getOrNull(it-1).orEmpty()}
        FilterChip(valid,{valid=!valid},{Text("隐藏不可达")})
        Ok("显示结果"){options=false}
    }
    detail?.let {n->
        var name by remember {mutableStateOf(s.label(n))}
        var confirm by remember {mutableStateOf(false)}
        Pop("节点详情",{detail=null}) {
            Small(n.type.uppercase()+"   ·   "+if(s.hide) "地址已隐藏" else n.host+":"+n.port)
            Small("上次检测 "+date(s.stats[n.id]?.last)+" · "+delayText(s.stats[n.id]))
            Field(name,"显示名称"){name=it}
            Ok("保存名称",name.isNotBlank()){a.modify {it.copy(names=it.names+(n.id to name.trim()))};detail=null}
            TextButton({test(listOf(n));detail=null}){Text("重新检测 TCP 端口")}
            if(n.link.isNotBlank()) {
                if(confirm) Small("链接包含密码或密钥，其他应用可能读取剪贴板。",red)
                TextButton({if(confirm){a.copy(n.link);detail=null}else confirm=true}) { Text(if(confirm) "确认复制" else "复制节点链接") }
            } else Small("该节点没有原始分享链接")
        }
    }
}
@Composable fun Profiles(a:MainActivity,s:State,v:Live) {
    var edit by remember {mutableStateOf<Profile?>(null)}
    LazyColumn(Modifier.fillMaxSize().padding(horizontal=20.dp),verticalArrangement=Arrangement.spacedBy(16.dp)) {
        if(s.profiles.isEmpty()) item {
            Spacer(Modifier.height(70.dp))
            Column(Modifier.fillMaxWidth(),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(14.dp)) {
                Icon(Icons.Outlined.Layers,null,Modifier.size(50.dp),tint=blue)
                Head(tr("尚未添加订阅","No profiles yet"))
                Small(tr("添加服务商提供的链接、二维码或文件","Import a link, QR code or file"))
                Button({a.dialog="add"}) {Text(tr("添加订阅","Add profile"))}
            }
        }
        items(s.profiles,key={it.id}) {p->
            Surface(shape=round,color=neutral,modifier=Modifier.fillMaxWidth().clickable {edit=p}) {
                Column(Modifier.padding(17.dp),verticalArrangement=Arrangement.spacedBy(9.dp)) {
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Title(p.name,(if(p.paused) "已暂停" else if(s.current()?.id==p.id) "当前订阅" else p.format)+" · "+p.nodes.size+" 个节点")
                        if(p.url.isNotBlank()) Action(Icons.Outlined.Refresh,"更新"){a.task { a.message(if(a.luma.refresh(p)) "更新成功" else "更新失败，原节点已保留") }}
                        Action(Icons.Outlined.MoreHoriz,"详情"){edit=p}
                    }
                    val total=p.total
                    val used=p.used
                    if(total!=null && total>0 && used!=null) LinearProgressIndicator({(used.toFloat()/total).coerceIn(0f,1f)},Modifier.fillMaxWidth())
                    Small("已用 "+bytes(used)+"  /  总量 "+bytes(total))
                    Small("剩余 "+bytes(if(total!=null && used!=null) (total-used).coerceAtLeast(0) else null))
                    Small("到期 "+date(p.expiry)+(p.expiry?.let {" · "+((it-System.currentTimeMillis())/86400000L).coerceAtLeast(0)+" 天" }?:""))
                    val tested=p.nodes.count {s.stats[it.id]!=null}
                    Small("检测可达 "+if(tested==0) "未测速" else ""+p.nodes.count {(s.stats[it.id]?.ms?:0)>0}+" / 已测 $tested")
                    Small("更新 "+date(p.updated))
                    p.warning()?.let {Small(it,red)}
                }
            }
        }
        if(s.profiles.isNotEmpty()) item {Ok(tr("添加订阅","Add profile")){a.dialog="add"};Spacer(Modifier.height(18.dp))}
    }
    edit?.let {p->
        var name by remember {mutableStateOf(p.name)}
        var url by remember {mutableStateOf("")}
        var deleting by remember {mutableStateOf(false)}
        Pop("订阅详情",{edit=null}) {
            Small(p.format+" · "+p.nodes.size+" 个节点")
            Field(name,"订阅名称"){name=it}
            Ok("保存名称",name.isNotBlank()) {a.modify {s0->s0.copy(profiles=s0.profiles.map {if(it.id==p.id) it.copy(name=name) else it})};edit=null}
            if(p.url.isNotEmpty()) {
                Small(if(s.hide) "原链接已隐藏" else Uri.parse(p.url).host.orEmpty())
                Field(url,"粘贴新的订阅地址"){url=it}
                TextButton({a.offer(url,p);edit=null},enabled=url.isNotBlank()){Text("验证并替换地址")}
            }
            TextButton({a.modify(v.group==p.id){s0->s0.copy(profiles=s0.profiles.map {if(it.id==p.id) it.copy(paused=!it.paused) else it})};edit=null}) {Text(if(p.paused) "恢复使用" else "暂停订阅")}
            TextButton({
                if(deleting){a.modify(v.group==p.id){s0->s0.copy(profiles=s0.profiles.filterNot {it.id==p.id})};edit=null}
                else deleting=true
            }) {Text(if(deleting) "确认删除订阅与节点" else "删除订阅",color=red)}
        }
    }
}

@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class,androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
package app.luma.vpn

import android.net.*
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*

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
    var sharing by remember {mutableStateOf<List<Node>?>(null)}
    var selecting by remember {mutableStateOf(false)}
    var picked by remember(search,group,filter,proto,place,valid,selecting) {mutableStateOf(emptySet<String>())}
    fun toggle(id:String) {picked=if(id in picked) picked-id else picked+id}
    BackHandler(selecting && sharing==null && !options){selecting=false}
    val test=a.latency
    val all=remember(s.profiles){s.profiles.filterNot {it.paused}.flatMap {p->p.nodes.map { p to it } }}
    val shown=remember(s,search,group,filter,sort,proto,place,valid) {
        val matches=all.filter {(p,n)-> (group.isBlank() || p.id==group) &&
            (s.label(n).contains(search,true) || n.name.contains(search,true)) && (proto.isBlank() || n.type==proto) &&
            (place.isBlank() || region(n)==place) && (filter==3 || !valid || (s.stats[n.id]?.ms?:0)>=0) &&
            when(filter){1->n.id in s.favorites;2->n.id in s.recent;3->(s.stats[n.id]?.ms?:0)<0;else->true} }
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
            Action(if(test.busy) Icons.Outlined.Close else Icons.Outlined.Speed,"测速"){if(test.busy) test.cancel() else test.start(shown.map {it.second})}
        }
        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            listOf(tr("全部","All"),tr("收藏","Stars"),tr("最近","Recent"),tr("未通过","Failed")).forEachIndexed {i,t->FilterChip(filter==i,{filter=i},{Text(t)})}
            if(test.busy) TextButton({test.cancel()}){Text("取消测速")}
        }
        if(selecting) {
            val visible=remember(shown){shown.map {it.second}.distinctBy {it.id}}
            val chosen=remember(visible,picked){visible.filter {it.id in picked}}
            val full=chosen.size==visible.size
            Surface(color=neutral,shape=round) {
                Row(Modifier.fillMaxWidth().padding(horizontal=6.dp),verticalAlignment=Alignment.CenterVertically,
                    horizontalArrangement=Arrangement.SpaceBetween) {
                    TextButton({selecting=false}){Text("取消")}
                    TextButton({picked=if(full) emptySet() else visible.map {it.id}.toSet()},enabled=visible.isNotEmpty()){Text(if(full) "清空" else "全选")}
                    Button({sharing=chosen},enabled=chosen.isNotEmpty()) {
                        Icon(Icons.Outlined.Share,null,Modifier.size(18.dp))
                        Text("  分享 ("+chosen.size+")")
                    }
                }
            }
        } else Surface(color=neutral,shape=round) {
            Entry(Icons.Outlined.AutoAwesome,tr("自动优选","Automatic"),s.current()?.name?:tr("请先添加订阅","Import a profile"),end={if(s.selected=="") Icon(Icons.Outlined.Check,null,tint=blue)}) {
                a.modify(true){it.copy(selected="",group=group.ifBlank {it.group})}
            }
        }
        if(test.busy) {
            Small("  检测中 ${test.running.size}  ·  完成 ${test.measured.size} / ${test.pending.size}  ·  通过 ${test.measured.values.count {it.ms>0}}")
            LinearProgressIndicator(progress={test.measured.size.toFloat()/test.pending.size.coerceAtLeast(1)},modifier=Modifier.fillMaxWidth())
        } else {
            val passed=remember(shown,s.stats,s.checks) {
                shown.count { (_,n)->(s.latestCheck(n.id)?.ms?:0)>0 }
            }
            Row(verticalAlignment=Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    Small("  "+shown.size+" 个节点  ·  HTTPS 通过 $passed"+if(selecting) "  ·  点按勾选" else "  ·  点按重测")
                }
                if(!selecting) TextButton({selecting=true},enabled=shown.isNotEmpty()){Text("多选")}
            }
        }
        LazyVerticalGrid(GridCells.Adaptive(396.dp),horizontalArrangement=Arrangement.spacedBy(24.dp)) {
            items(shown,key={it.first.id+it.second.id}) {(p,n)->
                val active=v.node?.id==n.id && v.group==p.id
                val selected=s.selected==n.id && s.current()?.id==p.id
                Column {
                    Row(Modifier.fillMaxWidth().combinedClickable(onClick={
                        if(selecting) {toggle(n.id);return@combinedClickable}
                        a.modify(true){it.copy(selected=n.id,group=p.id)}
                        a.message(if(v.active) "正在切换节点" else "已选中节点")
                    },onLongClick={if(selecting) toggle(n.id) else detail=n}).padding(vertical=11.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        if(selecting) Checkbox(n.id in picked,null)
                        else if(active||selected) Icon(Icons.Outlined.CheckCircle,null,tint=if(active) mint else blue,modifier=Modifier.size(18.dp))
                        Title(s.label(n),(if(active) "当前 · " else "")+p.name.take(14)+" · "+n.type.uppercase())
                        val m=test.measured[n.id]?.takeIf {test.busy}?:s.stats[n.id]
                        val waiting=n.id in test.pending && n.id !in test.measured
                        Column(Modifier.clickable {if(selecting) toggle(n.id) else if(!test.busy) test.start(listOf(n))}.heightIn(min=48.dp).widthIn(min=58.dp),
                            horizontalAlignment=Alignment.End,verticalArrangement=Arrangement.Center) {
                            if(waiting) Text(if(n.id in test.running) "检测中" else "排队中",color=blue,fontSize=12.sp)
                            else {
                                if(m!=null && m.reuseMs>0) Text("复用 "+m.reuseMs+" ms",color=mint,fontSize=13.sp,fontWeight=FontWeight.SemiBold)
                                Text((if(m!=null && m.ms>0) "首访 " else "")+delayText(m),color=when {m==null->gray;m.ms<0->red;m.reuseMs>0->gray;else->mint},fontSize=if(m!=null && m.reuseMs>0) 11.sp else 13.sp,fontWeight=FontWeight.SemiBold)
                                if(m!=null) Text(testStamp(m,s.checks[n.id],test.busy && n.id in test.measured),fontSize=10.sp,color=gray)
                            }
                        }
                        if(!selecting) Action(Icons.Outlined.Share,"分享节点"){sharing=listOf(n)}
                        if(!selecting) Action(if(n.id in s.favorites) Icons.Outlined.Star else Icons.Outlined.StarBorder,"收藏",if(n.id in s.favorites) Color(0xFFF59E0B) else gray) {
                            a.modify {it.copy(favorites=if(n.id in it.favorites) it.favorites-n.id else it.favorites+n.id)}
                        }
                    }
                    HorizontalDivider()
                }
            }
            if(shown.isEmpty()) item(span={GridItemSpan(maxLineSpan)}) {
                Box(Modifier.padding(top=30.dp),contentAlignment=Alignment.Center) {Small("没有匹配节点，请检查筛选条件或添加订阅")}
            }
        }
    }
    if(options) Pop("筛选与排序",{options=false}) {
        @Composable fun choices(title:String,values:List<String>,index:Int,set:(Int)->Unit) {
            Small(title)
            FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                values.forEachIndexed {i,t->FilterChip(index==i,{set(i)},{Text(t)})}
            }
        }
        choices("排序",listOf("原始","首访延迟","可用性"),sort){sort=it}
        choices("订阅",listOf("全部")+s.profiles.map {it.name},s.profiles.indexOfFirst {it.id==group}+1){group=s.profiles.getOrNull(it-1)?.id.orEmpty()}
        val types=all.map {it.second.type}.distinct()
        choices("协议",listOf("全部")+types,types.indexOf(proto)+1){proto=types.getOrNull(it-1).orEmpty()}
        val places=all.map {region(it.second)}.filter {it.isNotBlank()}.distinct()
        choices("地区图标",listOf("全部")+places,places.indexOf(place)+1){place=places.getOrNull(it-1).orEmpty()}
        FilterChip(valid,{valid=!valid},{Text("隐藏未通过")})
        Ok("显示结果"){options=false}
    }
    sharing?.let {ShareDialog(a,it){sharing=null}}
    detail?.let {n->
        var name by remember {mutableStateOf(s.label(n))}
        Pop("节点详情",{detail=null}) {
            Small(n.type.uppercase()+"   ·   "+if(s.hide) "地址已隐藏" else n.host+":"+n.port)
            val latest=s.stats[n.id]
            Small("上次检测 "+date(latest?.last)+" · "+delayText(latest))
            if(latest!=null && latest.ms>0) {
                Small("首访包含建连与 HTTPS 请求。复用只计同一连接的下一次请求。")
                Small("首访 "+latest.ms+" ms · 复用 "+if(latest.reuseMs>0) latest.reuseMs.toString()+" ms" else "未测得")
            }
            Small(when {
                latest==null->"点下方按钮，通过该线路检测 HTTPS 延迟。"
                latest.autoAlpn->"原配置仅指定 h3，改用默认 ALPN 后 HTTPS 检测通过。已保留证书校验和原始配置。"
                latest.ms==-2->"测速环境或配置载入失败，请重新检测。"
                latest.ms<0->"检测站点未返回有效响应。请检查网络后重试，单次失败不代表节点失效。"
                s.latestCheck(n.id)==null->"历史测速记录，建议重新检测 HTTPS 延迟。"
                else->"上次 HTTPS 检测结果。点下方按钮获取当前延迟。"
            })
            Field(name,"显示名称"){name=it}
            Ok("保存名称",name.isNotBlank()){a.modify {it.copy(names=it.names+(n.id to name.trim()))};detail=null}
            TextButton({test.start(listOf(n));detail=null},enabled=!test.busy){Text("重新检测 HTTPS 延迟")}
            TextButton({detail=null;sharing=listOf(n)}){Text("分享节点")}
        }
    }
}
@Composable fun Profiles(a:MainActivity,s:State) {
    var edit by remember {mutableStateOf<Profile?>(null)}
    LazyVerticalGrid(if(s.profiles.size<2) GridCells.Fixed(1) else GridCells.Adaptive(396.dp),
        Modifier.fillMaxSize().padding(horizontal=20.dp),horizontalArrangement=Arrangement.spacedBy(20.dp),verticalArrangement=Arrangement.spacedBy(16.dp)) {
        if(s.profiles.isEmpty()) item {
            Column(Modifier.fillMaxWidth().padding(top=70.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(14.dp)) {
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
                    val tested=p.nodes.count {s.latestCheck(it.id)!=null}
                    Small("近 24 小时 HTTPS 通过 "+if(tested==0) "暂无有效记录" else ""+p.nodes.count {(s.latestCheck(it.id)?.ms?:0)>0}+" / 已测 $tested")
                    Small("更新 "+date(p.updated))
                    p.warning()?.let {Small(it,red)}
                }
            }
        }
        if(s.profiles.isNotEmpty()) item(span={GridItemSpan(maxLineSpan)}) {
            Box(Modifier.padding(bottom=18.dp),contentAlignment=Alignment.Center) {
                Box(Modifier.widthIn(max=520.dp)) {Ok(tr("添加订阅","Add profile")){a.dialog="add"}}
            }
        }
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
            TextButton({a.modify {it.editProfile(p.id,delete=false)};edit=null}) {Text(if(p.paused) "恢复使用" else "暂停订阅")}
            TextButton({
                if(deleting){a.modify {it.editProfile(p.id,delete=true)};edit=null}
                else deleting=true
            }) {Text(if(deleting) "确认删除订阅与节点" else "删除订阅",color=red)}
        }
    }
}

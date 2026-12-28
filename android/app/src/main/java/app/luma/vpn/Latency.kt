package app.luma.vpn

import android.net.ConnectivityManager
import android.net.Network
import android.os.SystemClock
import androidx.compose.runtime.*
import androidx.lifecycle.lifecycleScope
import com.hiddify.core.libbox.Libbox
import com.hiddify.core.libbox.OverrideOptions
import kotlinx.coroutines.*
import okhttp3.Dispatcher
import okhttp3.Dns
import okhttp3.Protocol
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.InetAddress
import java.net.Proxy
import java.net.ServerSocket
import java.util.concurrent.TimeUnit

internal const val TEST_LIMIT=64
private val targets=listOf("cp.cloudflare.com","www.google.com")
private val loopback=InetAddress.getByName("127.0.0.1")

// Fixed-destination TCP forwards only. No TUN, command listener, or general-purpose proxy.
internal fun testConfig(nodes:List<Node>,ports:List<Int>,recovery:Boolean=false):String {
    val ins=JSONArray()
    val outs=JSONArray()
    val endpoints=JSONArray()
    val rules=JSONArray()
    nodes.forEachIndexed { i,n->
        val tag="path$i"
        val out=JSONObject(n.config).put("tag",tag)
        (if(n.type=="wireguard") endpoints else outs).put(out)
        targets.forEachIndexed { j,host->
            val k=i*targets.size+j
            ins.put(obj("type" to "direct","tag" to "probe$k","network" to "tcp","listen" to "127.0.0.1",
                "listen_port" to ports[k],"override_address" to host,"override_port" to 443))
            rules.put(obj("inbound" to "probe$k","outbound" to tag))
        }
    }
    return obj("log" to obj("disabled" to true),"inbounds" to ins,"outbounds" to outs,"endpoints" to endpoints,
        // libbox opens its cache even with logging off. Never lock the live VPN's cache.db.
        "experimental" to obj("cache_file" to obj("enabled" to true,"path" to if(recovery) "recovery.db" else "latency.db")),
        "dns" to obj("servers" to JSONArray().put(obj("type" to "local","tag" to "bootstrap"))),
        "route" to obj("auto_detect_interface" to true,"rules" to rules,"final" to "path0",
            "default_domain_resolver" to obj("server" to "bootstrap","strategy" to "prefer_ipv4"))).toString()
}

// Probes share two hostnames but run through independent loopback ports.
internal val tester=http.newBuilder().proxy(Proxy.NO_PROXY).protocols(listOf(Protocol.HTTP_1_1))
    .dispatcher(Dispatcher().apply {maxRequests=TEST_LIMIT;maxRequestsPerHost=TEST_LIMIT})
    .dns(object:Dns {override fun lookup(hostname:String)=listOf(loopback)})
    .retryOnConnectionFailure(false).callTimeout(5,TimeUnit.SECONDS).build()

private suspend fun delayVia(ports:List<Int>,index:Int):Int {
    for((j,host) in targets.withIndex()) {
        currentCoroutineContext().ensureActive()
        val port=ports[index*targets.size+j]
        val request=Request.Builder().url("https://$host:$port/generate_204")
            .header("Host",host).header("Connection","close").build()
        val start=SystemClock.elapsedRealtime()
        if(tester.newCall(request).is204()) return (SystemClock.elapsedRealtime()-start).toInt().coerceAtLeast(1)
    }
    return -1
}

internal suspend fun testPaths(app:Luma,net:Network,nodes:List<Node>,recovery:Boolean=false,
                               report:suspend (Node,Int)->Unit):Unit=withContext(Dispatchers.IO) {
    ensureActive()
    val cm=app.getSystemService(ConnectivityManager::class.java)
    if(cm.physical()!=net) throw InputError("接入网络已变化，请重新测速")
    val platform=object:AndroidPlatform(cm) {
        override fun autoDetectInterfaceControl(fd:Int) {
            app.activeTunnel?.let {check(it.protect(fd))}
            super.autoDetectInterfaceControl(fd)
        }
    }.apply {underlying=net}
    val slots=mutableListOf<ServerSocket>()
    val ports=try {
        repeat(nodes.size*targets.size){slots+=ServerSocket(0,1,loopback)}
        slots.map {it.localPort}
    } finally {slots.forEach {it.close()}}
    val server=Libbox.newCommandServer(platform,platform)
    var started=false
    try {
        try {
            server.startOrReloadService(testConfig(nodes,ports,recovery),OverrideOptions())
            started=true
        } catch(e:Exception) {ensureActive()}
        if(started) try {
            coroutineScope {
                nodes.forEachIndexed {i,node->
                    launch {
                        report(node,0)
                        val ms=delayVia(ports,i)
                        if(cm.physical()!=net) throw InputError("接入网络已变化，请重新测速")
                        report(node,ms)
                    }
                }
            }
        } finally {runCatching {server.closeService()}}
    } finally {server.close()}
    if(!started) {
        // Split a failed batch so one invalid configuration doesn't hide other results.
        if(nodes.size==1) report(nodes.single(),-2)
        else nodes.chunked((nodes.size+1)/2).forEach {testPaths(app,net,it,recovery,report)}
    }
}

internal suspend fun testBatch(app:Luma,net:Network,nodes:List<Node>,recovery:Boolean=false,
                               report:suspend (Node,Int,Boolean)->Unit) {
    val retry=java.util.concurrent.ConcurrentLinkedQueue<Node>()
    testPaths(app,net,nodes,recovery) {n,ms->
        val alt=if(ms==-1) n.autoAlpnVariant() else null
        if(alt==null) report(n,ms,false) else retry.add(alt)
    }
    if(retry.isNotEmpty()) testPaths(app,net,retry.toList(),recovery) {n,ms->
        if(ms!=0) report(n,ms,ms>0)
    }
}

class Latency(private val activity:MainActivity) {
    private var job:Job?=null
    var pending by mutableStateOf(emptySet<String>())
        private set
    val running=mutableStateMapOf<String,Boolean>()
    val measured=mutableStateMapOf<String,Measure>()
    val busy get()=pending.isNotEmpty()
    fun cancel() {job?.cancel()}
    fun start(list:List<Node>) {
        if(busy || list.isEmpty()) return
        val unique=list.distinctBy {it.id}
        pending=unique.map {it.id}.toSet()
        measured.clear()
        job=activity.lifecycleScope.launch {
            val app=activity.luma
            try {
                val cm=activity.getSystemService(ConnectivityManager::class.java)
                val net=cm.physical()?:throw InputError("没有可用网络")
                withContext(Dispatchers.IO){check(app.ready)}
                for(batch in unique.chunked(TEST_LIMIT)) {
                    testBatch(app,net,batch) {n,ms,compat->withContext(Dispatchers.Main) {
                        if(ms==0) running[n.id]=true else {
                            val old=app.state.value?.checks?.get(n.id)?:Measure()
                            measured[n.id]=old.record(ms).copy(ipv4At=old.ipv4At,autoAlpn=compat)
                            running.remove(n.id)
                        }
                    }}
                }
                val ok=measured.values.count {it.ms>0}
                activity.message("HTTPS 测速完成 · 成功 $ok · 未通过 ${measured.size-ok}")
            } catch(e:CancellationException) {
                activity.message("已取消 · 保留已完成的 ${measured.size} 项")
                throw e
            } catch(e:Exception) {activity.message(e.hint())}
            finally {
                val results=measured.toMap()
                try {
                    if(results.isNotEmpty()) withContext(NonCancellable) {
                        app.store.updateData {it.withTests(results)}
                    }
                } catch(_:Exception) {activity.message("检测完成，保存失败")}
                running.clear()
                pending=emptySet()
            }
        }
    }
}

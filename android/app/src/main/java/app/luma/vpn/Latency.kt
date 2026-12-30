package app.luma.vpn

import android.net.ConnectivityManager
import android.net.Network
import androidx.compose.runtime.*
import androidx.lifecycle.lifecycleScope
import com.hiddify.core.libbox.Libbox
import com.hiddify.core.libbox.OverrideOptions
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.Connection
import okhttp3.ConnectionPool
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

internal data class Probe(val ms:Int,val reuseMs:Int=0)

// One pool per path. A second 204 only measures reuse if it used the very same connection.
internal suspend fun timedProbe(request:Request,reuse:Boolean):Probe {
    val pool=ConnectionPool(1,5,TimeUnit.SECONDS)
    var first:Connection?=null
    var same=false
    var elapsed=0
    val client=tester.newBuilder().connectionPool(pool)
        .addInterceptor {chain->
            // Start on the HTTP worker, excluding dispatcher and coroutine scheduling.
            val start=System.nanoTime()
            chain.proceed(chain.request()).also {
                elapsed=TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-start).toInt().coerceAtLeast(1)
            }
        }.addNetworkInterceptor {chain->
            val connection=checkNotNull(chain.connection())
            if(first==null) first=connection else same=first===connection
            chain.proceed(chain.request())
        }.build()
    try {
        if(!client.newCall(request).is204()) return Probe(-1)
        val cold=elapsed
        if(!reuse || pool.idleConnectionCount()==0) return Probe(cold)
        val next=request.newBuilder().header("Connection","close").build()
        val ok=withTimeoutOrNull(2200) {client.newCall(next).is204()}
        return Probe(cold,if(ok==true && same) elapsed else 0)
    } finally {pool.evictAll()}
}

private suspend fun delayVia(ports:List<Int>,index:Int,recovery:Boolean,recheck:Boolean):Probe {
    for((j,host) in targets.withIndex()) {
        currentCoroutineContext().ensureActive()
        val port=ports[index*targets.size+j]
        val request=Request.Builder().url("https://$host:$port/generate_204")
            .header("Host",host).build()
        val result=timedProbe(request,reuse=!recovery)
        if(result.ms>0 || recheck) return result
    }
    return Probe(-1)
}

internal suspend fun testPaths(app:Luma,net:Network,nodes:List<Node>,recovery:Boolean=false,recheck:Boolean=false,
                               report:suspend (Node,Probe)->Unit):Unit=withContext(Dispatchers.IO) {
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
                val retrySlots=Semaphore(12)
                nodes.forEachIndexed {i,node->
                    launch {
                        if(!recheck) report(node,Probe(0))
                        val result=if(!recheck) delayVia(ports,i,recovery,false) else {
                            // Bound the entire retry wave, including time spent waiting for a slot.
                            withTimeoutOrNull(9000) {
                                retrySlots.withPermit {delayVia(ports,i,false,true)}
                            }?:Probe(-1)
                        }
                        if(cm.physical()!=net) throw InputError("接入网络已变化，请重新测速")
                        report(node,result)
                    }
                }
            }
        } finally {runCatching {server.closeService()}}
    } finally {server.close()}
    if(!started) {
        // Split a failed batch so one invalid configuration doesn't hide other results.
        if(nodes.size==1) report(nodes.single(),Probe(-2))
        else nodes.chunked((nodes.size+1)/2).forEach {testPaths(app,net,it,recovery,recheck,report)}
    }
}

internal suspend fun testBatch(app:Luma,net:Network,nodes:List<Node>,recovery:Boolean=false,
                               report:suspend (Node,Probe,Boolean)->Unit) {
    val retry=java.util.concurrent.ConcurrentLinkedQueue<Node>()
    val failed=java.util.concurrent.ConcurrentLinkedQueue<Node>()
    val batch=!recovery && nodes.size>=8
    for(group in nodes.chunked(TEST_LIMIT)) {
        testPaths(app,net,group,recovery) {n,result->
            val alt=if(result.ms==-1) n.autoAlpnVariant() else null
            when {
                alt!=null -> retry.add(alt)
                batch && result.ms==-1 -> failed.add(n)
                else -> report(n,result,false)
            }
        }
    }
    for(group in retry.chunked(TEST_LIMIT)) {
        testPaths(app,net,group,recovery) {n,result->
            if(batch && result.ms==-1) failed.add(n)
            else if(result.ms!=0) report(n,result,result.ms>0)
        }
    }
    if(failed.isEmpty()) return
    if(failed.size==nodes.size) {
        failed.forEach {report(it,Probe(-1),false)}
        return
    }
    // Only unresolved paths get fresh outbound connections. Keep one final result per node.
    val variants=retry.map {it.id}.toSet()
    for(group in failed.chunked(TEST_LIMIT)) {
        testPaths(app,net,group,recheck=true) {n,result->
            report(n,result,result.ms>0 && n.id in variants)
        }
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
                testBatch(app,net,unique) {n,result,compat->withContext(Dispatchers.Main) {
                    val ms=result.ms
                    if(ms==0) running[n.id]=true else {
                        val old=app.state.value?.checks?.get(n.id)?:Measure()
                        measured[n.id]=old.record(ms).copy(ipv4At=old.ipv4At,autoAlpn=compat,reuseMs=result.reuseMs)
                        running.remove(n.id)
                    }
                }}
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

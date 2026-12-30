package app.luma.vpn

import android.app.*
import android.content.*
import android.net.*
import android.net.NetworkCapabilities.*
import android.os.*
import androidx.core.app.NotificationCompat
import com.hiddify.core.libbox.CommandServer
import com.hiddify.core.libbox.CommandClient
import com.hiddify.core.libbox.CommandClientOptions
import com.hiddify.core.libbox.Libbox
import com.hiddify.core.libbox.TunOptions
import com.hiddify.core.libbox.OverrideOptions
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.selects.select
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import java.util.concurrent.Executors

const val START="app.luma.start"
const val STOP="app.luma.stop"
const val SWITCH="app.luma.switch"
const val TEST="app.luma.test"
enum class Phase(val title:String) {
    OFF("点击连接"),STARTING("正在连接"),CHECK("已建立隧道，正在验证网络"),ON("已连接"),LOST("网络不可用"),
    BAD("隧道已建立，暂时无法访问网络"),RETRY("正在重新连接"),CHANGE("正在切换节点"),STOPPING("正在断开"),FAIL("连接失败")
}
data class Live(val phase:Phase=Phase.OFF,val node:Node?=null,val group:String="",val since:Long=0,
    val counters:Counters=Counters(),val error:String="",val initMs:Long=0,val tunMs:Long=0,val okMs:Long=0,val ipv4Only:Boolean=false,val totalMs:Long=0,val autoAlpn:Boolean=false) {
    val active get()=phase!=Phase.OFF && phase!=Phase.FAIL
}
val live=MutableStateFlow(Live())
fun Context.command(action:String) {
    if(action!=START && !live.value.active) return
    runCatching { startForegroundService(Intent(this,Tunnel::class.java).setAction(action)) }
        .onFailure { luma.notice.value="系统限制后台启动，请打开轻连后重试" }
}
fun networkRank(valid:Boolean,unmetered:Boolean,wifi:Boolean,active:Boolean):Int =
    (if(valid) 16 else 0)+(if(active) 8 else 0)+(if(unmetered) 4 else 0)+(if(wifi) 2 else 0)

fun ConnectivityManager.physical():Network? {
    val active=activeNetwork
    return allNetworks.mapNotNull { net->
        val c=getNetworkCapabilities(net)?:return@mapNotNull null
        if(!c.hasCapability(NET_CAPABILITY_NOT_VPN) || !c.hasCapability(NET_CAPABILITY_INTERNET) ||
            getLinkProperties(net)?.interfaceName.isNullOrBlank()) return@mapNotNull null
        net to networkRank(c.hasCapability(NET_CAPABILITY_VALIDATED),c.hasCapability(NET_CAPABILITY_NOT_METERED),
            c.hasTransport(TRANSPORT_WIFI),net==active)
    }.maxByOrNull { it.second }?.first
}
fun ConnectivityManager.tunnel()=allNetworks.firstOrNull { getNetworkCapabilities(it)?.hasTransport(TRANSPORT_VPN)==true &&
    getLinkProperties(it)?.linkAddresses?.any {a->a.address.hostAddress=="172.28.0.1"}==true }
internal suspend fun Call.is204():Boolean=suspendCancellableCoroutine { cont->
    cont.invokeOnCancellation {cancel()}
    enqueue(object:Callback {
        override fun onResponse(call:Call,response:Response) {cont.resume(response.use {it.code==204})}
        override fun onFailure(call:Call,e:IOException) {cont.resume(false)}
    })
}
// Give the preferred site a head start. A fast error must never beat a valid 204.
internal suspend fun firstVerified(headStartMs:Long,request:suspend (Int)->Int):Int=coroutineScope {
    val primary=async {request(0)}
    val early=withTimeoutOrNull(headStartMs) {primary.await()}
    if(early!=null) return@coroutineScope if(early>0) early else request(1)
    val backup=async {request(1)}
    try {
        select {
            primary.onAwait {if(it>0) it else backup.await()}
            backup.onAwait {if(it>0) it else primary.await()}
        }
    } finally {primary.cancel();backup.cancel()}
}

suspend fun probe(net:Network?,ipv6:Boolean?=null,fast:Boolean=false):Int {
    if(net==null) return -1
    val client=http.newBuilder().socketFactory(net.socketFactory).dns(object:okhttp3.Dns {
        override fun lookup(hostname:String)=net.getAllByName(hostname).filter {
            ipv6==null || (it is java.net.Inet6Address)==ipv6
        }
    })
        .proxy(java.net.Proxy.NO_PROXY).callTimeout(6,TimeUnit.SECONDS).build()
    val urls=listOf("https://cp.cloudflare.com/generate_204","https://www.google.com/generate_204")
    suspend fun request(i:Int):Int {
        val start=SystemClock.elapsedRealtime()
        val call=client.newCall(Request.Builder().url(urls[i]).header("Connection","close").build())
        return if(withTimeoutOrNull(6000){call.is204()}==true)
            (SystemClock.elapsedRealtime()-start).toInt().coerceAtLeast(1) else -1
    }
    if(fast) return firstVerified(700,::request)
    val primary=request(0)
    return if(primary>0) primary else request(1)
}
class Tunnel:VpnService() {
    private val cm by lazy { getSystemService(ConnectivityManager::class.java) }
    private val platform by lazy {
        object:AndroidPlatform(cm) {
            override fun autoDetectInterfaceControl(fd:Int) {
                check(protect(fd))
                super.autoDetectInterfaceControl(fd)
            }
            override fun openTun(options:TunOptions)=createTun(options)
            override fun serviceStop()=stop(false,"内核已停止")
            override fun serviceReload() {command(SWITCH)}
        }
    }
    private var underlying:Network?
        get()=platform.underlying
        set(value) {platform.underlying=value}
    private val thread=Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val scope=CoroutineScope(SupervisorJob()+thread)
    private var session:Job?=null
    private var box:CommandServer?=null
    private var client:CommandClient?=null
    private var handle:ParcelFileDescriptor?=null
    private var settings=State()
    private var lastSwitch=0L
    @Volatile private var stopping=false
    private val events=MutableStateFlow(0)
    private val callback=object:ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network:Network) { events.update {it+1} }
        override fun onLost(network:Network) {events.update {it+1}}
        override fun onCapabilitiesChanged(network:Network,caps:NetworkCapabilities) {
            if(cm.physical()!=underlying) events.update {it+1}
        }
    }
    override fun onCreate() {
        super.onCreate()
        luma.activeTunnel=this
        scope.launch {
            luma.state.filterNotNull().map {it.hide to it.names}.distinctUntilChanged().collect {
                val value=live.value
                if(value.node!=null && !stopping) show(value)
            }
        }
        cm.registerNetworkCallback(NetworkRequest.Builder().addCapability(NET_CAPABILITY_INTERNET).addCapability(NET_CAPABILITY_NOT_VPN).build(),callback)
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("vpn","VPN 连接",NotificationManager.IMPORTANCE_LOW).apply {setSound(null,null)})
    }
    @Synchronized private fun show(value:Live) {
        if(stopping && value.active && value.phase!=Phase.STOPPING) return
        live.value=value
        sync(this)
        if(!value.active) return
        val open=PendingIntent.getActivity(this,0,Intent(this,MainActivity::class.java),PendingIntent.FLAG_IMMUTABLE)
        val stop=PendingIntent.getService(this,1,Intent(this,Tunnel::class.java).setAction(STOP),PendingIntent.FLAG_IMMUTABLE)
        val display=luma.state.value
        val b=NotificationCompat.Builder(this,"vpn").setSmallIcon(R.drawable.power).setOngoing(true).setSilent(true)
            .setContentTitle(value.phase.title).setContentIntent(open).setOnlyAlertOnce(true)
            .setContentText(if(display==null || display.hide) "Luma VPN" else value.node?.let(display::label)?:"轻连")
            .addAction(R.drawable.power,"断开",stop)
        if(value.since>0) b.setWhen(System.currentTimeMillis()-SystemClock.elapsedRealtime()+value.since).setUsesChronometer(true)
        startForeground(17,b.build())
    }
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int {
        val action=intent?.action
        if(action==STOP) { stop(true); return START_NOT_STICKY }
        if(stopping) return START_NOT_STICKY
        if(action==TEST && session!=null) { events.update {it+1}; return START_STICKY }
        if(session?.isActive==true && action!=SWITCH) return START_STICKY
        val previous=session
        previous?.cancel()
        show(Live(if(previous==null) Phase.STARTING else Phase.CHANGE))
        session=scope.launch {
            // A second rapid switch must still wait for the original probe to finish.
            if(previous!=null) withContext(NonCancellable) {previous.join();closeCore(false)}
            ensureActive()
            try {
                settings=luma.store.data.first()
                if(action==null && (!settings.wanted || settings.manualStop) || settings.mode==2 || prepare(this@Tunnel)!=null)
                    throw InputError("未获得 VPN 权限，或已选择直连")
                var p=settings.current()?:throw InputError("请先导入订阅")
                checkInput(!p.expired,"当前订阅已过期")
                var node=settings.pick()?:throw InputError("没有可用节点")
                // Keep failover inside the original subscription, even while a refresh runs.
                launch {
                    luma.store.data.map {it.profiles}.distinctUntilChanged().collect { profiles->
                        val current=profiles.firstOrNull {it.id==p.id && !it.paused}
                        if(current==null || current.nodes.none {it.id==node.id}) {
                            stop(true,"当前订阅已停用或节点已移除，请重新选择")
                        } else p=current
                    }
                }
                luma.store.updateData {it.copy(wanted=true,manualStop=false)}
                var failures=0
                var engineErrors=0
                var autoAlpn=settings.useAutoAlpn(node)
                var alpnRetried=false
                var ipv4At=settings.cachedV4(node.id)
                var attempt=SystemClock.elapsedRealtime()
                var seen=events.value
                while(isActive) {
                    val next=cm.physical()
                    if(next==null) {
                        if(underlying!=null && box!=null) setUnderlyingNetworks(emptyArray())
                        underlying=null
                        show(live.value.copy(phase=Phase.LOST))
                        if(!settings.reconnect) break
                        events.first {it!=seen}
                        seen=events.value
                        continue
                    }
                    if(next!=underlying && box!=null) {
                        if(!settings.reconnect) break
                        // Keep the TUN and the chosen exit while moving sockets to the new network.
                        show(live.value.copy(phase=Phase.RETRY))
                        underlying=next
                        if(!setUnderlyingNetworks(arrayOf(next)) || runCatching {box?.resetNetwork()}.isFailure)
                            closeCore(false)
                        failures=0
                        attempt=SystemClock.elapsedRealtime()
                        alpnRetried=false
                    }
                    underlying=next
                    val ipv4Only=ipv4At>0
                    if(box==null) {
                        try { startCore(node,p,ipv4Only,autoAlpn);engineErrors=0 } catch(e:Exception) {
                            if(BuildConfig.DEBUG) android.util.Log.e("Luma","core stage "+e.javaClass.simpleName)
                            if(!settings.reconnect || ++engineErrors>=3) throw InputError("内核启动失败，请检查节点、分流应用或 DNS 设置")
                            closeCore(false)
                            show(live.value.copy(phase=Phase.RETRY,node=node,group=p.id))
                            delay(1500L*engineErrors)
                            continue
                        }
                    }
                    ensureActive()
                    platform.notifyNet()
                    val prev=live.value
                    if(prev.phase!=Phase.ON) show(prev.copy(phase=Phase.CHECK))
                    val (ms,disableV6)=checkPath(next,ipv4Only,prev.phase!=Phase.ON)?:continue
                    ensureActive()
                    if(cm.physical()!=underlying) continue
                    if(disableV6) {
                        ipv4At=System.currentTimeMillis()
                        closeCore(false)
                        continue
                    }
                    if(ms>0) {
                        if(prev.phase!=Phase.ON) {
                            val now=SystemClock.elapsedRealtime()
                            show(live.value.copy(phase=Phase.ON,okMs=now-maxOf(live.value.since,attempt),totalMs=now-attempt))
                        }
                        luma.store.updateData {it.recordProxy(node.id,ms,ipv4At,autoAlpn)}
                        failures=0
                        alpnRetried=false
                    } else {
                        val valid=cm.getNetworkCapabilities(underlying)?.hasCapability(NET_CAPABILITY_VALIDATED)==true
                        show(live.value.copy(phase=if(valid) Phase.BAD else Phase.LOST))
                        if(valid && prev.phase==Phase.ON && settings.reconnect) {
                            // A single failed background probe must not tear down working streams.
                            val change=withTimeoutOrNull(3000) {events.first {cm.physical()!=next}}
                            if(change!=null) seen=change
                            continue
                        }
                        if(valid && !alpnRetried && node.autoAlpnVariant()!=null) {
                            alpnRetried=true
                            autoAlpn=!autoAlpn
                            show(live.value.copy(phase=Phase.RETRY,node=node,group=p.id))
                            closeCore(false)
                            continue
                        }
                        if(valid) {
                            failures++
                            if(failures==2) luma.store.updateData {it.recordProxy(node.id,-1)}
                        }
                        if(valid && settings.reconnect) {
                            if(failures==1 && ipv4Only) {
                                ipv4At=0L
                                show(live.value.copy(phase=Phase.RETRY,node=node,group=p.id))
                                closeCore(false)
                                continue
                            }
                            if(failures==1 || failures%4==0) runCatching {box?.resetNetwork()}.onFailure {closeCore(false)}
                            if(failures>=2 && settings.failover && p.nodes.size>1 && (lastSwitch==0L || SystemClock.elapsedRealtime()-lastSwitch>45000)) {
                                val alternative=verifiedBackup(p,node,next)
                                if(cm.physical()!=next) continue
                                if(alternative!=null) {
                                    node=alternative.first
                                    autoAlpn=alternative.second
                                    alpnRetried=false
                                    ipv4At=luma.store.data.first().cachedV4(node.id)
                                    attempt=SystemClock.elapsedRealtime()
                                    lastSwitch=attempt
                                    show(Live(Phase.CHANGE,node,p.id))
                                    closeCore(false)
                                    failures=0
                                    continue
                                }
                            }
                        }
                    }
                    val waitMs=when {
                        ms>0 -> 60000L
                        failures==1 && settings.reconnect && cm.getNetworkCapabilities(next)?.hasCapability(NET_CAPABILITY_VALIDATED)==true -> 750L
                        else -> 3000L shl failures.coerceAtMost(4)
                    }
                    val changed=withTimeoutOrNull(waitMs) { events.first{it!=seen} }
                    if(changed!=null) seen=changed
                }
                if(isActive) stop(false)
            } catch(e:CancellationException) {throw e}
            catch(e:Exception) { stop(false,e.hint()) }
        }
        return START_STICKY
    }
    private suspend fun checkPath(net:Network,ipv4Only:Boolean,fast:Boolean):Pair<Int,Boolean>?=coroutineScope {
        val check=async(Dispatchers.IO) {
            var network=cm.tunnel()
            for(i in 1..12) {
                if(network!=null) break
                delay(100)
                network=cm.tunnel()
            }
            if(settings.ipv6 && !ipv4Only) {
                val v6=async {withTimeoutOrNull(3500){probe(network,true,fast)}?:-1}
                val v4=probe(network,false,fast)
                val other=v6.await()
                (if(v4>0) v4 else other) to (v4>0 && other<0)
            } else probe(network,false,fast) to false
        }
        val moved=async {events.first {cm.physical()!=net}}
        try {
            select<Pair<Int,Boolean>?> {
                check.onAwait {it}
                moved.onAwait {null}
            }
        } finally {check.cancel();moved.cancel()}
    }
    private suspend fun verifiedBackup(p:Profile,node:Node,net:Network):Pair<Node,Boolean>? {
        val state=luma.store.data.first()
        val choices=state.backupCandidates(p,node)
        if(choices.isEmpty()) return null
        val results=mutableMapOf<String,Measure>()
        try {
            testBatch(luma,net,choices,recovery=true) {n,result,compat->
                val ms=result.ms
                if(ms!=0) {
                    val old=state.checks[n.id]?:Measure()
                    val measured=old.record(ms).copy(ipv4At=old.ipv4At,autoAlpn=compat)
                    synchronized(results) {results[n.id]=measured}
                }
            }
        } catch(e:CancellationException) {throw e}
        catch(_:Exception) {return null}
        if(cm.physical()!=net) return null
        val updated=luma.store.updateData {it.withTests(results)}
        return updated.verifiedChoice(p,node,results)
    }
    private fun startCore(node:Node,p:Profile,ipv4Only:Boolean,autoAlpn:Boolean) {
        val t=SystemClock.elapsedRealtime()
        check(luma.ready)
        val core=Libbox.newCommandServer(platform,platform)
        box=core
        core.start()
        val init=SystemClock.elapsedRealtime()-t
        val outbound=if(autoAlpn) node.autoAlpnVariant()?:node else node
        core.startOrReloadService(config(outbound,if(ipv4Only) settings.copy(ipv6=false) else settings),OverrideOptions())
        check(handle!=null)
        val now=SystemClock.elapsedRealtime()
        val counters=Counters()
        client=Libbox.newCommandClient(counters,CommandClientOptions().apply {
            addCommand(Libbox.CommandStatus); statusInterval=1_000_000_000L
        }).also {it.connect()}
        if(!stopping && live.value.phase!=Phase.STOPPING) show(Live(Phase.CHECK,node,p.id,now,counters,initMs=init,tunMs=now-t,ipv4Only=ipv4Only,autoAlpn=autoAlpn))
    }
    private fun createTun(options:TunOptions):Int {
        check(!stopping && prepare(this)==null)
        val b=Builder().setUnderlyingNetworks(arrayOf(requireNotNull(underlying))).setSession("Luma VPN").setMtu(options.mtu)
        if(Build.VERSION.SDK_INT>=29) b.setMetered(cm.getNetworkCapabilities(underlying)?.hasCapability(NET_CAPABILITY_NOT_METERED)!=true)
        val a=options.inet4Address
        while(a.hasNext()) a.next().let { b.addAddress(it.address(),it.prefix()) }
        val a6=options.inet6Address
        val hasV6=a6.hasNext()
        while(a6.hasNext()) a6.next().let { b.addAddress(it.address(),it.prefix()) }
        b.addRoute("0.0.0.0",0).addDnsServer("172.28.0.2")
        if(hasV6) b.addRoute("::",0)
        if(!settings.strict && settings.split!=0) {
            val list=settings.apps.filter { it!=packageName && runCatching { packageManager.getApplicationInfo(it,0) }.isSuccess }
            if(settings.split==1) {
                check(list.isNotEmpty())
                b.addAllowedApplication(packageName)
                list.forEach { b.addAllowedApplication(it) }
            } else list.forEach { b.addDisallowedApplication(it) }
        }
        val next=b.establish()?:error("permission")
        handle?.close()
        handle=next
        return next.fd
    }
    private fun closeCore(release:Boolean) {
        runCatching {client?.disconnect()}; client=null
        runCatching {box?.closeService()}; runCatching {box?.close()}; box=null
        if(release) {runCatching {handle?.close()}; handle=null}
    }
    @Synchronized private fun stop(user:Boolean,error:String="") {
        if(stopping) return
        stopping=true
        session?.cancel()
        show(Live(Phase.STOPPING))
        scope.launch {
            session?.join()
            closeCore(true)
            runCatching {luma.store.updateData {it.copy(wanted=false,manualStop=user || it.manualStop)}}
            show(if(error.isEmpty()) Live() else Live(Phase.FAIL,error=error))
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }
    override fun onRevoke()=stop(true)
    override fun onDestroy() {
        if(luma.activeTunnel===this) luma.activeTunnel=null
        cm.unregisterNetworkCallback(callback)
        scope.cancel()
        if(!stopping) {closeCore(true);show(Live())}
        thread.close()
        super.onDestroy()
    }
}

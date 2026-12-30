package app.luma.vpn

import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities.*
import com.hiddify.core.libbox.*
import com.hiddify.core.libbox.NetworkInterface as Net
import java.net.NetworkInterface
import java.net.URI
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.Base64
import org.json.*

fun dnsUri(value:String):URI {
    val url=URI(if("://" in value) value else "udp://"+value)
    require(url.scheme in listOf("https","tls","udp") && !url.host.isNullOrEmpty() && url.userInfo==null)
    require((url.port==-1 || url.port in 1..65535) && !url.rawAuthority.endsWith(':'))
    require(url.rawQuery==null && url.rawFragment==null && (url.scheme=="https" || url.path in listOf("","/")))
    return url
}
fun config(n:Node,s:State,tun:Boolean?=true):String {
    val out=JSONObject(n.config).put("tag","proxy")
    val outs=JSONArray().put(obj("type" to "direct","tag" to "direct"))
    val root=obj("log" to obj("disabled" to true),"outbounds" to outs)
    if(n.type=="wireguard") root.put("endpoints",JSONArray().put(out)) else outs.put(out)
    val url=dnsUri(s.dns)
    val type=url.scheme
    val dns=obj("type" to type,"tag" to "remote","server" to url.host.removeSurrounding("[","]"),"detour" to "proxy")
    if(url.port>0) dns.put("server_port",url.port)
    if(type=="https") dns.put("path",url.path.ifBlank {"/dns-query"})
    root.put("dns",obj("servers" to JSONArray().put(obj("type" to "local","tag" to "bootstrap")).put(dns),
        "final" to "remote","strategy" to if(s.ipv6) "prefer_ipv4" else "ipv4_only"))
    val rules=JSONArray().put(obj("port" to 53,"action" to "hijack-dns"))
    if(!s.ipv6) rules.put(obj("ip_version" to 6,"action" to "reject"))
    if(s.lan && !s.strict) rules.put(obj("ip_is_private" to true,"outbound" to "direct"))
    if(s.mode==1 && !s.strict && s.region.isNotEmpty()) {
        rules.put(obj("action" to "sniff","timeout" to "350ms"))
        rules.put(obj("domain_suffix" to "."+s.region,"outbound" to "direct"))
    }
    root.put("route",obj("auto_detect_interface" to true,"default_domain_resolver" to obj("server" to "bootstrap","strategy" to "prefer_ipv4"),"final" to "proxy","rules" to rules))
    if(tun==true) {
        val addresses=JSONArray().put("172.28.0.1/30")
        if(s.ipv6) addresses.put("fdfe:dcba:9876::1/126")
        root.put("inbounds",JSONArray().put(obj("type" to "tun","tag" to "device","address" to addresses,
            "auto_route" to true,"strict_route" to true,"mtu" to s.mtu.takeIf {it>0}.let { it?:1400 },"stack" to "mixed")))
    }
    return root.toString()
}
fun strings(values:List<String>)=object:StringIterator {
    private val it=values.iterator()
    override fun len()=values.size
    override fun hasNext()=it.hasNext()
    override fun next()=it.next()
}
// Some servers omit the R46 cross-certificate. Only bridge to an existing system trust anchor.
internal fun r46Bridge(roots:List<X509Certificate>):X509Certificate?=runCatching {
    val cross=AndroidPlatform::class.java.getResourceAsStream("/sectigo-r46-usertrust.pem")?.use {
        CertificateFactory.getInstance("X.509").generateCertificate(it) as X509Certificate
    }?:return null
    if(roots.any {it.subjectX500Principal==cross.subjectX500Principal}) return null
    val parent=roots.firstOrNull {it.subjectX500Principal==cross.issuerX500Principal}?:return null
    parent.checkValidity()
    cross.checkValidity()
    cross.verify(parent.publicKey)
    cross
}.getOrNull()

open class AndroidPlatform(val cm:ConnectivityManager):PlatformInterface,CommandServerHandler {
    override fun openTun(options:TunOptions):Int=error("No tunnel for delay tests")
    override fun serviceStop() {}
    override fun serviceReload() {}
    @Volatile var underlying:Network?=null
    @Volatile private var listener:InterfaceUpdateListener?=null
    override fun autoDetectInterfaceControl(fd:Int) {
        val network=underlying?:throw java.io.IOException("network unavailable")
        android.os.ParcelFileDescriptor.fromFd(fd).use { network.bindSocket(it.fileDescriptor) }
    }
    override fun usePlatformAutoDetectInterfaceControl()=true
    override fun startDefaultInterfaceMonitor(l:InterfaceUpdateListener) {listener=l; notifyNet()}
    override fun closeDefaultInterfaceMonitor(l:InterfaceUpdateListener?) {listener=null}
    fun notifyNet() {
        val name=underlying?.let {cm.getLinkProperties(it)?.interfaceName}
        val index=name?.let {runCatching {NetworkInterface.getByName(it)?.index}.getOrNull()}
        listener?.updateDefaultInterface(name.orEmpty(),index?:-1,false,false)
    }
    override fun getInterfaces():NetworkInterfaceIterator {
        val list=cm.allNetworks.mapNotNull { net->
            val lp=cm.getLinkProperties(net)?:return@mapNotNull null
            val cap=cm.getNetworkCapabilities(net)?:return@mapNotNull null
            if(!cap.hasCapability(NET_CAPABILITY_NOT_VPN)) return@mapNotNull null
            val iface=runCatching {NetworkInterface.getByName(lp.interfaceName)}.getOrNull()?:return@mapNotNull null
            Net().apply {
                name=iface.name; index=iface.index
                mtu=runCatching {iface.mtu}.getOrDefault(1500)
                flags=65
                metered=!cap.hasCapability(NET_CAPABILITY_NOT_METERED)
                type=when {
                    cap.hasTransport(TRANSPORT_WIFI)->Libbox.InterfaceTypeWIFI
                    cap.hasTransport(TRANSPORT_CELLULAR)->Libbox.InterfaceTypeCellular
                    cap.hasTransport(TRANSPORT_ETHERNET)->Libbox.InterfaceTypeEthernet
                    else->Libbox.InterfaceTypeOther
                }
                addresses=strings(lp.linkAddresses.map { it.address.hostAddress!!.substringBefore('%')+"/"+it.prefixLength })
                setDNSServer(strings(lp.dnsServers.mapNotNull {it.hostAddress}))
                setDNSSearchDomain(strings(emptyList()))
                gateway=strings(lp.routes.mapNotNull { it.gateway?.hostAddress })
            }
        }.iterator()
        return object:NetworkInterfaceIterator {
            override fun hasNext()=list.hasNext()
            override fun next()=list.next()
        }
    }
    override fun systemCertificates():StringIterator {
        val ks=KeyStore.getInstance("AndroidCAStore").apply {load(null)}
        val certs=ks.aliases().toList().mapNotNull {alias->
            (ks.getCertificate(alias) as? X509Certificate)?.let {alias to it}
        }
        val bridge=r46Bridge(certs.filter {it.first.startsWith("system:")}.map {it.second})
        return strings((certs.map {it.second}+listOfNotNull(bridge)).map {
            "-----BEGIN CERTIFICATE-----\n"+Base64.getEncoder().encodeToString(it.encoded)+"\n-----END CERTIFICATE-----\n"
        })
    }
    override fun findConnectionOwner(p:Int,a:String,b:Int,c:String,d:Int):ConnectionOwner=throw UnsupportedOperationException()
    override fun includeAllNetworks()=false
    override fun underNetworkExtension()=false
    override fun clearDNSCache() {}
    override fun readWIFIState():WIFIState?=null
    // Resolve server names on the physical network, never through our own TUN.
    // Application DNS still uses the user's resolver via the selected outbound.
    override fun localDNSTransport()=object:LocalDNSTransport {
        override fun raw()=false
        override fun exchange(ctx:ExchangeContext,data:ByteArray)=throw UnsupportedOperationException()
        override fun lookup(ctx:ExchangeContext,network:String,domain:String) {
            val net=underlying?:throw java.io.IOException("network unavailable")
            val addresses=try {net.getAllByName(domain.trimEnd('.'))}
                catch(_:java.net.UnknownHostException){ctx.errorCode(3);return}
            ctx.success(addresses.filter {when(network) {
                "ip4"->it is java.net.Inet4Address
                "ip6"->it is java.net.Inet6Address
                else->true
            }}.joinToString("\n"){it.hostAddress!!.substringBefore('%')})
        }
    }
    override fun registerMyInterface(name:String?) {}
    override fun startNeighborMonitor(l:NeighborUpdateListener?) {}
    override fun closeNeighborMonitor(l:NeighborUpdateListener?) {}
    override fun usePlatformAutoRedirect()=false
    override fun usePlatformBridge()=false
    override fun usePlatformShell()=false
    override fun createAutoRedirect(a:ByteArray?,b:AutoRedirectHandler?):AutoRedirectSession=throw UnsupportedOperationException()
    override fun createBridge(a:BridgeOptions?):BridgeSession=throw UnsupportedOperationException()
    override fun checkPlatformShell()=throw UnsupportedOperationException()
    override fun lookupSFTPServer():String=throw UnsupportedOperationException()
    override fun lookupUser(s:String?):PlatformUser=throw UnsupportedOperationException()
    override fun openShellSession(a:PlatformUser?,b:String?,c:StringIterator?,d:String?,e:Int,f:Int):ShellSession=throw UnsupportedOperationException()
    override fun readSystemSSHHostKey():String=throw UnsupportedOperationException()
    override fun tailscaleHostname()="Android"
    override fun sendNotification(n:com.hiddify.core.libbox.Notification?) {}
    override fun cancelNotification(s:String?,id:Int) {}
    override fun connectSSHAgent()=-1
    override fun getSystemProxyStatus()=SystemProxyStatus()
    override fun setSystemProxyEnabled(enabled:Boolean) {}
    override fun triggerNativeCrash() {}
    override fun writeDebugMessage(message:String?) {}
}
class Counters:CommandClientHandler {
    @Volatile var down=0L
    @Volatile var up=0L
    @Volatile var rx=0L
    @Volatile var tx=0L
    override fun writeStatus(m:StatusMessage) {
        down=m.downlink; up=m.uplink; rx=m.downlinkTotal; tx=m.uplinkTotal
    }
    override fun clearLogs() {}
    override fun connected() {}
    override fun disconnected(s:String?) {}
    override fun initializeClashMode(i:StringIterator?,s:String?) {}
    override fun setDefaultLogLevel(i:Int) {}
    override fun updateClashMode(s:String?) {}
    override fun writeConnectionEvents(e:ConnectionEvents?) {}
    override fun writeGroups(g:OutboundGroupIterator?) {}
    override fun writeLogs(l:LogIterator?) {}
    override fun writeOutbounds(o:OutboundGroupItemIterator?) {}
}

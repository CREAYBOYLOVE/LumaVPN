package app.luma.vpn

import org.json.JSONArray
import org.json.JSONObject
import org.yaml.snakeyaml.LoaderOptions
import org.yaml.snakeyaml.Yaml
import org.yaml.snakeyaml.constructor.SafeConstructor
import java.net.URI
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID

const val LIMIT = 4 * 1024 * 1024
fun checkInput(ok: Boolean, message: String) { if (!ok) throw InputError(message) }
class InputError(message: String) : Exception(message)
fun Throwable.hint() = when (this) {
    is InputError -> message!!
    is java.net.SocketTimeoutException -> "网络超时，请稍后重试"
    is javax.net.ssl.SSLException -> "无法验证服务器证书"
    is java.io.IOException -> "无法访问文件或服务器，请检查网络和权限"
    else -> "无法识别配置，请检查格式、认证信息或协议"
}
fun obj(vararg pairs: Pair<String, Any?>) = JSONObject().apply {
    pairs.forEach { (k,v) -> if (v != null && v != "") put(k,v) }
}
fun un64(s: String) = String(Base64.getDecoder().decode(s.replace("-","+").replace("_","/").filterNot(Char::isWhitespace)), Charsets.UTF_8)
fun decode(s: String) = URLDecoder.decode(s.replace("+","%2B"),"UTF-8")
fun params(s: String?) = s.orEmpty().split('&').filter { '=' in it }.associate {
    decode(it.substringBefore('=')) to decode(it.substringAfter('='))
}
fun unwrap(text: String): String {
    val s=text.trim().removePrefix("\uFEFF").trim()
    return when (s.substringBefore(':').lowercase()) {
        "clash","sing-box" -> params(URI(s).rawQuery)["url"] ?: throw InputError("缺少订阅地址")
        "hiddify" -> s.substringAfter("://import/").substringAfter("://install-config/").let { if(it.startsWith("http%")) decode(it) else it }
        else -> s
    }
}
data class Node(val id:String,val name:String,val type:String,val host:String,val port:Int,val config:String,val link:String="")
// Some subscriptions put a QUIC-only ALPN list on AnyTLS/TCP. Keep the
// original for the first attempt; never change the saved config or trust policy.
fun Node.autoAlpnVariant():Node? {
    if(type!="anytls") return null
    val root=JSONObject(config)
    val tls=root.optJSONObject("tls")?:return null
    val protocols=tls.optJSONArray("alpn")?:return null
    if(protocols.length()!=1 || protocols.optString(0)!="h3" || tls.has("reality") || tls.has("ech")) return null
    tls.remove("alpn")
    return copy(config=root.toString())
}
data class Profile(val name:String, val url:String, val nodes:List<Node>, val format:String,
    val failed:Int=0,val duplicates:Int=0,val used:Long?=null,val total:Long?=null,val expiry:Long?=null,
    val id:String=UUID.randomUUID().toString(),val updated:Long=System.currentTimeMillis(),val paused:Boolean=false,val error:String="") {
    val expired get() = expiry?.let { it > 0 && it <= System.currentTimeMillis() } == true
    fun replaceWith(next: Profile): Profile {
        checkInput(!next.expired && next.nodes.isNotEmpty() && next.failed==0 &&
            next.nodes.size*2>=nodes.size && next.nodes.size<=maxOf(100,nodes.size*5),
            "更新内容异常，已保留原有节点")
        return next.copy(id=id,name=name,paused=paused)
    }
}
private fun canonical(value:Any):String = when(value) {
    is JSONObject -> value.keys().asSequence().sorted().joinToString(",","{","}") { JSONObject.quote(it)+":"+canonical(value.get(it)) }
    is JSONArray -> (0 until value.length()).joinToString(",","[","]"){ canonical(value.get(it)) }
    is String -> JSONObject.quote(value)
    else -> value.toString()
}
private fun safe(value:Any,depth:Int=0) {
    require(depth<24)
    if(value is JSONObject) value.keys().forEach { k ->
        require(!k.endsWith("_path") && k !in setOf("detour","bind_interface","routing_mark","plugin","dialer_proxy","network_namespace","providers","download_detour","script","private_key_path","external_controller","system_proxy"))
        if(k=="insecure") require(!value.optBoolean(k))
        safe(value.get(k),depth+1)
    } else if(value is JSONArray) for(i in 0 until value.length()) safe(value.get(i),depth+1)
}
private fun node(o:JSONObject,link:String):Node {
    val name=o.remove("tag")?.toString().orEmpty().trim()
    val type=o.getString("type")
    val server=if(type=="wireguard") o.getJSONArray("peers").getJSONObject(0) else o
    val host=server.getString(if(type=="wireguard") "address" else "server").removeSurrounding("[","]")
    val port=server.get(if(type=="wireguard") "port" else "server_port").toString().toInt()
    require(port in 1..65535 && host.isNotBlank() && host.none { it.isWhitespace() || it in "/@#?" })
    when(type) {
        "vless","vmess","tuic" -> {
            val id=o.getString("uuid")
            require(UUID.fromString(id).toString().equals(id,true))
        }
        "shadowsocks" -> require(o.getString("method").isNotBlank())
        "ssh" -> require(o.has("host_key") && o.has("user"))
        "wireguard" -> require(o.has("private_key") && server.has("public_key"))
        "socks","http","trojan","hysteria","hysteria2","anytls" -> Unit
        else -> error("unsupported")
    }
    if(type in listOf("trojan","tuic","shadowsocks","hysteria2","anytls")) require(o.optString("password").isNotBlank())
    if(type in listOf("trojan","tuic","hysteria","hysteria2","anytls")) require(o.optJSONObject("tls")?.optBoolean("enabled")==true)
    safe(o)
    val config=canonical(o)
    val id=Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(config.toByteArray()))
    return Node(id,name.ifBlank { type.uppercase()+" · "+id.take(5) }.take(100),type,host,port,config,link)
}
// Hiddify may represent an invalid outbound by a placeholder without failing CheckConfig.
fun validShape(n:Node):Boolean=runCatching {
    val o=JSONObject(n.config)
    require(o.getString("type")==n.type)
    require(n.type in setOf("socks","http","ssh","vmess","vless","shadowsocks","hysteria","hysteria2","anytls","trojan","tuic","wireguard"))
    if(n.type!="wireguard") {
        require(o.get("server") is String && o.get("server_port") is Number)
        require(o.getInt("server_port")==n.port && o.getString("server").removeSurrounding("[","]")==n.host)
    }
    if(n.type=="shadowsocks") {
        val method=o.getString("method")
        require(method in setOf("aes-128-gcm","aes-192-gcm","aes-256-gcm","chacha20-ietf-poly1305","xchacha20-ietf-poly1305",
            "2022-blake3-aes-128-gcm","2022-blake3-aes-256-gcm","2022-blake3-chacha20-poly1305"))
        if(method.startsWith("2022-")) o.getString("password").split(':').forEach {
            require(Base64.getDecoder().decode(it).size==if(method.contains("128")) 16 else 32)
        }
    }
    if(n.type=="socks") require(o.optString("version","5") in setOf("4","4a","5"))
    if(n.type=="wireguard") {
        require(Base64.getDecoder().decode(o.getString("private_key")).size==32)
        val peers=o.getJSONArray("peers")
        repeat(peers.length()) {require(Base64.getDecoder().decode(peers.getJSONObject(it).getString("public_key")).size==32)}
    }
    if(o.has("tls")) {
        val tls=o.getJSONObject("tls")
        if(tls.has("enabled")) require(tls.get("enabled") is Boolean)
        if(tls.has("reality")) {
            val reality=tls.getJSONObject("reality")
            if(reality.optBoolean("enabled")) require(Base64.getUrlDecoder().decode(reality.getString("public_key")).size==32)
        }
    }
    if(o.has("transport")) require(o.getJSONObject("transport").getString("type") in setOf("ws","http","httpupgrade","grpc","quic"))
    listOf("uuid","password","flow","username","security","method").forEach {if(o.has(it)) require(o.get(it) is String)}
    true
}.getOrDefault(false)
private fun transport(o:JSONObject,t:String?,path:String?,host:String?,service:String?) {
    val v=when(t) {
        null,"","tcp","raw" -> return
        "ws" -> obj("type" to "ws","path" to path,"headers" to host?.takeIf { it.isNotEmpty() }?.let { obj("Host" to it) })
        "grpc" -> obj("type" to "grpc","service_name" to service)
        "http","h2" -> obj("type" to "http","path" to path,"host" to host)
        "httpupgrade" -> obj("type" to t,"path" to path,"host" to host)
        "quic" -> obj("type" to t)
        else -> error("transport")
    }
    o.put("transport",v)
}
private fun tls(o:JSONObject,sni:String?,alpn:String?,fp:String?,key:String?,sid:String?) {
    val t=obj("enabled" to true,"server_name" to sni)
    if(!alpn.isNullOrBlank()) t.put("alpn",JSONArray(alpn.split(',').map(String::trim)))
    if(!fp.isNullOrBlank() || key!=null) t.put("utls",obj("enabled" to true,"fingerprint" to (fp?:"chrome")))
    if(key!=null) t.put("reality",obj("enabled" to true,"public_key" to key,"short_id" to sid))
    o.put("tls",t)
}
private fun checkJsonDepth(s:String) {
    var depth=0
    var inside=false
    var escape=false
    s.forEach { c->
        if(!inside && c in "[{") checkInput(++depth<24,"配置层级过深")
        if(!inside && c in "]}") depth--
        if(!escape && c=='"') inside=!inside
        escape=!escape && c=='\\'
    }
}

private fun hysteriaPorts(value:String):JSONArray {
    val ranges=value.split(',',limit=33)
    require(ranges.size<=32)
    return JSONArray(ranges.map {range->
        require(range.matches(Regex("[0-9]{1,5}([:-][0-9]{1,5})?")))
        val parts=range.split('-',':')
        val lo=parts.first().toInt()
        val hi=parts.last().toInt()
        require(lo in 1..65535 && hi in lo..65535)
        "$lo:$hi"
    })
}
private fun certificatePin(value:String):String {
    require(value.matches(Regex("[0-9a-fA-F]{64}|([0-9a-fA-F]{2}:){31}[0-9a-fA-F]{2}")))
    val hex=value.replace(":","")
    val digest=ByteArray(32){i->hex.substring(i*2,i*2+2).toInt(16).toByte()}
    return Base64.getEncoder().encodeToString(digest)
}
private fun share(s:String):JSONObject {
    if(s.startsWith(NODE_PREFIX)) {
        val json=un64(s.removePrefix(NODE_PREFIX))
        checkJsonDepth(json)
        return JSONObject(json)
    }
    val scheme=s.substringBefore(':').lowercase()
    val type=when(scheme) {
        "ss"->"shadowsocks"
        "socks5"->"socks"
        "hy2"->"hysteria2"
        "https"->"http"
        "wg"->"wireguard"
        else->scheme
    }
    val body=s.substringAfter("://").substringBefore('#')
    if(type=="vmess" && '@' !in body) {
        val v=JSONObject(un64(body))
        require(v.optString("allowInsecure") !in listOf("1","true") && v.optString("type") in listOf("","none"))
        val o=obj("tag" to v.optString("ps"),"type" to type,"server" to v.getString("add"),"server_port" to v.get("port").toString().toInt(),
            "uuid" to v.getString("id"),"security" to v.optString("scy","auto"),"alter_id" to v.optInt("aid"))
        transport(o,v.optString("net"),v.optString("path"),v.optString("host"),v.optString("path"))
        require(v.optString("tls") in listOf("","none","tls"))
        if(v.optString("tls")=="tls") tls(o,v.optString("sni").ifEmpty { v.optString("host") },v.optString("alpn"),v.optString("fp"),null,null)
        return o
    }
    val authority=if(type=="shadowsocks" && '@' !in body) un64(body) else body
    val address=authority.substringBefore('?')
    val user=decode(address.substringBeforeLast('@',""))
    val u=URI("x://"+address.substringAfterLast('@').trimEnd('/'))
    val q=params(authority.substringAfter('?',""))
    require(q.keys.none {it in listOf("plugin","ech","dialer-proxy","reality-opts","packetEncoding","extra","ports","mux")})
    if("mport" in q || "pinSHA256" in q) require(type=="hysteria2")
    require(listOf("allowInsecure","insecure","skip-cert-verify").none { q[it]?.lowercase() in listOf("1","true") })
    require(q["headerType"] in listOf(null,"none") && q["mode"]!="multi")
    val o=obj("tag" to decode(s.substringAfter('#',"")),"type" to type,"server" to u.host?.removeSurrounding("[","]"),"server_port" to u.port)
    when(type) {
        "vless","vmess" -> {
            require(q["encryption"] in listOf(null,"none","auto"))
            o.put("uuid",user).put("flow",q["flow"])
            if(type=="vmess") o.put("security",q["encryption"]?:"auto")
        }
        "tuic" -> o.put("uuid",user.substringBefore(':')).put("password",user.substringAfter(':',"")).put("congestion_control",q["congestion_control"]).put("udp_relay_mode",q["udp_relay_mode"])
        "shadowsocks" -> {
            val creds=if(':' in user) user else un64(user)
            o.put("method",creds.substringBefore(':')).put("password",creds.substringAfter(':',""))
        }
        "hysteria2","trojan","anytls" -> {
            o.put("password",user)
            if(q.containsKey("obfs")) o.put("obfs",obj("type" to q["obfs"],"password" to q["obfs-password"]))
        }
        "hysteria" -> o.put("auth_str",q["auth"]?:user).put("up_mbps",q["upmbps"]?.toInt()).put("down_mbps",q["downmbps"]?.toInt())
        "socks","http" -> if(user.isNotBlank()) o.put("username",user.substringBefore(':')).put("password",user.substringAfter(':',""))
        "wireguard" -> return wire(o,user,q["publickey"]?:q.getValue("publicKey"),q.getValue("address").split(','),q["presharedkey"],q["mtu"]?.toInt(),q["reserved"])
        else -> error("protocol")
    }
    if(type in listOf("vless","vmess","trojan")) transport(o,q["type"],q["path"],q["host"],q["serviceName"])
    val sec=q["security"]
    require(sec in listOf(null,"","none","tls","reality"))
    if(sec=="reality") require(!q["pbk"].isNullOrBlank())
    if(sec=="tls" || sec=="reality" || scheme=="https" || type in listOf("tuic","trojan","anytls","hysteria","hysteria2"))
        tls(o,q["sni"]?:q["peer"]?:q["host"],q["alpn"],q["fp"],q["pbk"],q["sid"])
    if(type=="hysteria2") {
        q["mport"]?.let {o.put("server_ports",hysteriaPorts(it))}
        q["pinSHA256"]?.let {o.getJSONObject("tls").put("certificate_sha256",JSONArray().put(certificatePin(it)))}
    }
    return o
}
private fun wire(o:JSONObject,key:String,pub:String,ip:List<String>,psk:String?,mtu:Int?,reserved:String?):JSONObject {
    val peer=obj("address" to o.remove("server"),"port" to o.remove("server_port"),"public_key" to pub,
        "pre_shared_key" to psk,"allowed_ips" to JSONArray(listOf("0.0.0.0/0","::/0")))
    if(reserved!=null) peer.put("reserved",JSONArray(reserved.split(',').map { it.trim().toInt() }))
    return o.put("private_key",key).put("address",JSONArray(ip)).put("mtu",mtu).put("peers",JSONArray().put(peer))
}
private fun clash(m:Map<*,*>):JSONObject {
    fun v(k:String)=m[k]?.toString()
    fun sub(k:String)=m[k] as? Map<*,*>
    require(m.keys.none { it in listOf("plugin","dialer-proxy","ports","smux","ech-opts") } && v("skip-cert-verify")!="true")
    val type=when(val t=v("type")) { "ss"->"shadowsocks"; "socks5"->"socks";"hy2"->"hysteria2";else->t }
    val o=obj("type" to type,"tag" to v("name"),"server" to v("server"),"server_port" to v("port")?.toInt(),
        "uuid" to v("uuid"),"flow" to v("flow"),"password" to v("password"),"username" to v("username"))
    when(type) {
        "vmess" -> o.put("security",v("cipher")?:"auto").put("alter_id",v("alterId")?.toInt())
        "shadowsocks" -> o.put("method",v("cipher"))
        "tuic" -> o.put("congestion_control",v("congestion-controller")).put("udp_relay_mode",v("udp-relay-mode"))
        "hysteria2" -> if(v("obfs")!=null) o.put("obfs",obj("type" to v("obfs"),"password" to v("obfs-password")))
        "hysteria" -> o.put("auth_str",v("auth-str")).put("up",v("up")).put("down",v("down"))
        "wireguard" -> return wire(o,v("private-key")!!,v("public-key")!!,listOfNotNull(v("ip")?.let{if('/' in it) it else "$it/32"},v("ipv6")?.let{if('/' in it) it else "$it/128"}),v("pre-shared-key"),v("mtu")?.toInt(),(m["reserved"] as? List<*>)?.joinToString(","))
    }
    require(v("tls") in listOf(null,"true","false"))
    if(m.containsKey("reality-opts")) require(v("tls")=="true" && !sub("reality-opts")?.get("public-key")?.toString().isNullOrBlank())
    val ws=sub("ws-opts")
    transport(o,v("network"),ws?.get("path")?.toString()?:sub("h2-opts")?.get("path")?.toString(),
        (ws?.get("headers") as? Map<*,*>)?.get("Host")?.toString(),sub("grpc-opts")?.get("grpc-service-name")?.toString())
    if(v("tls")=="true" || type in listOf("trojan","tuic","anytls","hysteria2","hysteria"))
        tls(o,v("servername")?:v("sni"),(m["alpn"] as? List<*>)?.joinToString(","),v("client-fingerprint"),
            sub("reality-opts")?.get("public-key")?.toString(),sub("reality-opts")?.get("short-id")?.toString())
    return o
}
fun parse(raw:String,url:String="",name:String="",info:String="",validate:(Node)->Unit={}):Profile {
    checkInput(raw.toByteArray().size<=LIMIT,"配置超过 4 MiB")
    var s=raw.trim().removePrefix("\uFEFF").trim()
    checkInput(s.isNotBlank(),"订阅内容为空")
    val nodes=linkedMapOf<String,Node>()
    var bad=0
    var dup=0
    var prefix=""
    if(s.startsWith(BUNDLE_PREFIX)) {
        s=unpackBundle(s)
        prefix="轻连合并分享 · "
    } else if(!s.contains("://") && !s.contains(':') && !s.startsWith("<")) {
        s=runCatching { un64(s).trim().removePrefix("\uFEFF").trim() }.getOrDefault(s)
        prefix="Base64 · "
    }
    checkInput(!s.startsWith("<") && !Regex("(?im)^[ \\t]*<(?:!doctype|html|head|body|form|script)\\b").containsMatchIn(s),
        "服务商返回了网页、验证码或登录页，请核对订阅地址和有效期")
    fun add(link:String="",make:()->JSONObject) {
        try {
            val n=node(make(),link)
            if(n.id in nodes) dup++ else {validate(n); nodes[n.id]=n}
        } catch(_:Exception) { bad++ }
    }
    val format=when {
        s.startsWith("{") || s.startsWith("[") -> {
            checkJsonDepth(s)
            val root=if(s.startsWith("[")) obj("outbounds" to JSONArray(s)) else JSONObject(s)
            if(root.has("type")) add {root} else for(key in listOf("outbounds","endpoints")) {
                val a=root.optJSONArray(key)?:continue
                for(i in 0 until a.length()) {
                    val item=a.optJSONObject(i)
                    if(item?.optString("type") !in listOf("direct","block","urltest","selector","dns")) add {item!!}
                }
            }
            "sing-box"
        }
        Regex("(?m)^\\s*proxies\\s*:").containsMatchIn(s) -> {
            val opts=LoaderOptions().apply { maxAliasesForCollections=0; nestingDepthLimit=20; codePointLimit=LIMIT; isAllowDuplicateKeys=false }
            val map=Yaml(SafeConstructor(opts)).load<Map<*,*>>(s)
            (map["proxies"] as List<*>).forEach { add { clash(it as Map<*,*>) } }
            "Clash / Meta"
        }
        else -> {
            s.lineSequence().map(String::trim).filter { it.isNotEmpty() && !it.startsWith("#") }.forEach { line->add(line){share(line)} }
            "节点链接"
        }
    }
    checkInput(nodes.isNotEmpty(),"没有有效节点，请检查协议、证书验证、参数或订阅是否过期")
    val meta=info.split(';').associate { it.substringBefore('=').trim().lowercase() to it.substringAfter('=').trim().toLongOrNull()?.takeIf { n->n>=0 } }
    return Profile(name.ifBlank { if(url.isBlank()) nodes.values.first().name else URI(url).host }.take(100),url,nodes.values.toList(),prefix+format,bad,dup,
        meta["upload"]?.let { u->meta["download"]?.takeIf { it<=Long.MAX_VALUE-u }?.plus(u) },meta["total"],meta["expire"]?.takeIf{it in 1..Long.MAX_VALUE/1000}?.times(1000))
}

package app.luma.vpn

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.URLEncoder
import java.util.zip.DeflaterOutputStream
import java.util.zip.Inflater
import java.util.zip.InflaterInputStream
import java.util.Base64

internal const val NODE_PREFIX="luma://node/"
internal const val BUNDLE_PREFIX="luma://b/"
// Byte mode with UTF-8 ECI and low error correction, up to QR version 40.
internal const val QR_BYTES=2952
private fun enc(value:String)=URLEncoder.encode(value,"UTF-8").replace("+","%20")
private fun b64(value:String)=Base64.getUrlEncoder().withoutPadding().encodeToString(value.toByteArray())
private fun Node.outbound()=JSONObject(config).put("tag",name)

internal fun nodesJson(nodes:List<Node>):String {
    val out=JSONArray()
    val endpoints=JSONArray()
    nodes.forEach { (if(it.type=="wireguard") endpoints else out).put(it.outbound()) }
    return obj("outbounds" to out,"endpoints" to endpoints).toString()
}

private fun Node.standardLink():String {
    val o=JSONObject(config)
    val tls=o.optJSONObject("tls")
    val reality=tls?.optJSONObject("reality")
    val tr=o.optJSONObject("transport")
    val alpn=tls?.optJSONArray("alpn")?.let { a->(0 until a.length()).joinToString(","){a.getString(it)} }
    val fp=tls?.optJSONObject("utls")?.optString("fingerprint")
    val hostHeader=tr?.optJSONObject("headers")?.optString("Host")?:tr?.optString("host")
    if(type=="vmess") {
        val v=obj("v" to "2","ps" to name,"add" to host,"port" to port,"id" to o.getString("uuid"),
            "aid" to o.optInt("alter_id"),"scy" to o.optString("security","auto"),"net" to (tr?.optString("type")?:"tcp"),
            "host" to hostHeader,"path" to (tr?.optString("service_name")?.ifEmpty { tr.optString("path") }),
            "tls" to if(tls!=null) "tls" else "","sni" to tls?.optString("server_name"),"alpn" to alpn,"fp" to fp)
        return "vmess://"+Base64.getEncoder().encodeToString(v.toString().toByteArray())
    }
    val scheme=when(type) {"shadowsocks"->"ss";"socks"->"socks5";else->type}
    val pass=enc(o.optString("password"))
    val user=when(type) {
        "shadowsocks" -> if(o.getString("method").startsWith("2022-")) o.getString("method")+":"+pass
            else b64(o.getString("method")+":"+o.getString("password"))
        "vless" -> o.getString("uuid")
        "tuic" -> o.getString("uuid")+":"+pass
        "socks" -> if(o.has("username")) enc(o.getString("username"))+":"+pass else ""
        "hysteria" -> ""
        "trojan","hysteria2","anytls" -> pass
        else -> return ""
    }
    val q=linkedMapOf<String,String>()
    fun add(key:String,v:String?) {if(!v.isNullOrEmpty()) q[key]=enc(v)}
    if(type=="vless") add("encryption","none")
    if(type=="vless" || type=="trojan") add("security",when {reality!=null->"reality";tls!=null->"tls";else->"none"})
    add("flow",o.optString("flow"))
    add("sni",tls?.optString("server_name"))
    add("alpn",alpn)
    add("fp",fp)
    add("pbk",reality?.optString("public_key"))
    add("sid",reality?.optString("short_id"))
    add("type",tr?.optString("type"))
    add("host",hostHeader)
    add("path",tr?.optString("path"))
    add("serviceName",tr?.optString("service_name"))
    add("obfs",o.optJSONObject("obfs")?.optString("type"))
    add("obfs-password",o.optJSONObject("obfs")?.optString("password"))
    for(k in listOf("congestion_control","udp_relay_mode")) add(k,o.optString(k))
    if(type=="hysteria") {
        add("auth",o.optString("auth_str"))
        add("upmbps",o.optString("up_mbps"))
        add("downmbps",o.optString("down_mbps"))
    }
    val address=if(':' in host) "[$host]" else host
    val query=if(q.isEmpty()) "" else q.entries.joinToString("&","?"){it.key+"="+it.value}
    return scheme+"://"+(if(user.isEmpty()) "" else "$user@")+address+":"+port+query+"#"+enc(name)
}

// Never silently drop a TLS, transport or authentication parameter.
internal fun nodeLink(n:Node):String {
    fun matches(s:String)=s.contains("://") && !s.startsWith("{") && s.none {it=='\n' || it=='\r'} && !isWeb(s) &&
        runCatching {parse(s).nodes.single().let {it.config==n.config && it.name==n.name}}.getOrDefault(false)
    if(!n.link.startsWith(NODE_PREFIX) && matches(n.link)) return n.link
    val link=runCatching {n.standardLink()}.getOrDefault("")
    return if(matches(link)) link else NODE_PREFIX+b64(n.outbound().toString())
}

internal fun shareLink(nodes:List<Node>):String {
    require(nodes.isNotEmpty())
    if(nodes.size==1) return nodeLink(nodes.single())
    // Keep selection order, including WireGuard endpoints. Never pack profile metadata.
    val data=JSONArray().apply {nodes.forEach {put(it.outbound())}}.toString().toByteArray()
    checkInput(data.size<=LIMIT,"所选配置超过 4 MiB")
    val buffer=ByteArrayOutputStream()
    DeflaterOutputStream(buffer).use {it.write(data)}
    return BUNDLE_PREFIX+Base64.getUrlEncoder().withoutPadding().encodeToString(buffer.toByteArray())
}

internal fun unpackBundle(link:String):String {
    val data=Base64.getUrlDecoder().decode(link.removePrefix(BUNDLE_PREFIX))
    val inflater=Inflater()
    try {
        return InflaterInputStream(data.inputStream(),inflater).use {
            val json=it.bounded()
            checkInput(inflater.finished() && inflater.bytesRead==data.size.toLong() && json.startsWith("["),
                "节点分享链接不完整或已损坏")
            json
        }
    } finally {inflater.end()}
}

internal fun qrMatrix(text:String)=QRCodeWriter().encode(text,BarcodeFormat.QR_CODE,1110,1110,
    mapOf(EncodeHintType.CHARACTER_SET to "UTF-8",EncodeHintType.MARGIN to 4))

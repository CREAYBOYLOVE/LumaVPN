package app.luma.vpn

import com.google.zxing.RGBLuminanceSource
import org.junit.Assert.*
import org.junit.Test

class NodeShareTest {
    private val uuid="00000000-0000-4000-8000-000000000001"
    private val sample=listOf(
        "vless://$uuid@example.test:443?security=tls&type=ws&path=%2Fx&host=example.test&sni=example.test#测试",
        "trojan://a%40%2F%23@example.test:443?type=grpc&serviceName=demo#A",
        "ss://aes-128-gcm:p%3Aa@[2001:db8::1]:8388#B",
        "hysteria2://p%2Bq@example.test:443?obfs=salamander&obfs-password=a%26b#C",
        "anytls://sample@example.test:443?sni=example.test&alpn=h3#D",
        "tuic://$uuid:sample@example.test:443?congestion_control=bbr&udp_relay_mode=native#E",
        "socks5://alice:sample@example.test:1080#F"
    )
    @Test fun regenerateConfigWithoutSourceLinks() {
        val p=parse(sample.joinToString("\n"))
        assertEquals(sample.size,p.nodes.size)
        assertEquals(sample,p.nodes.map(::nodeLink))
        val restored=parse(nodesJson(p.nodes)).nodes
        val lines=restored.map(::nodeLink)
        assertTrue(lines.none {it.startsWith(NODE_PREFIX)})
        val actual=parse(lines.joinToString("\n"))
        assertEquals(0,actual.failed)
        assertEquals(p.nodes.map {it.id to it.name},actual.nodes.map {it.id to it.name})
    }
    @Test fun extraSettingsSurviveWithoutProfileMetadata() {
        val p=parse("""{"outbounds":[{"tag":"中文","type":"anytls","server":"example.test","server_port":443,"password":"sample","tls":{"enabled":true,"insecure":false,"alpn":["h3"]},"min_idle_session":2}]}""",url="https://example.test/private",name="owner")
        val n=p.nodes.single()
        val line=nodeLink(n)
        assertTrue(line.startsWith(NODE_PREFIX))
        assertEquals(n.config,parse(line).nodes.single().config)
        val export=nodesJson(p.nodes)
        assertFalse(export.contains("private") || export.contains("owner"))
        assertEquals(n,parse(export).nodes.single())
        assertTrue(runCatching {parse(NODE_PREFIX+"invalid")}.isFailure)
        val unsafe=n.copy(config=n.config.replace("false","true"))
        assertTrue(runCatching {parse(nodeLink(unsafe))}.isFailure)
    }
    private fun scan(text:String):String {
        val m=qrMatrix(text)
        val pixels=IntArray(m.width*m.height){ if(m[it%m.width,it/m.width]) -16777216 else -1 }
        return qr(RGBLuminanceSource(m.width,m.height,pixels)).single()
    }
    @Test fun scanSingleAndBatch() {
        val nodes=parse(sample.joinToString("\n")).nodes
        assertEquals(sample.first(),scan(shareLink(nodes.take(1))))
        val link=shareLink(nodes)
        assertTrue(link.startsWith(BUNDLE_PREFIX))
        assertFalse(link.contains('\n'))
        val result=parse(scan(link))
        assertEquals(nodes.map {it.id to it.name},result.nodes.map {it.id to it.name})
        assertEquals(0,result.failed)
    }
    @Test fun fiftyConfigsOneScan() {
        val original=List(50){i->
            parse("""{"type":"anytls","tag":"中文节点 $i","server":"n$i.example.test","server_port":443,"tls":{"enabled":true,"alpn":["h3"],"insecure":false},"password":"sample","min_idle_session":2}""").nodes.single()
        }
        val link=shareLink(original)
        assertTrue(link.length<original.sumOf {nodeLink(it).length})
        assertTrue(link.length<=QR_BYTES)
        assertEquals(original,parse(scan(link)).nodes)
    }
    @Test fun oversizeStillOneLinkAndNoPartialImport() {
        val nodes=parse(List(1000){"anytls://sample@n$it.example.test:443#测试$it"}.joinToString("\n")).nodes
        val link=shareLink(nodes)
        assertTrue(link.length>QR_BYTES)
        assertFalse(link.contains('\n'))
        assertEquals(nodes.map {it.id},parse(link).nodes.map {it.id})
        for(bad in listOf(link.dropLast(8),link+"AAAA",BUNDLE_PREFIX+"!")) {
            assertTrue(runCatching {parse(bad)}.isFailure)
        }
    }
    @Test fun compressedDataIsBounded() {
        val buffer=java.io.ByteArrayOutputStream()
        java.util.zip.DeflaterOutputStream(buffer).use {it.write(ByteArray(LIMIT+1))}
        val link=BUNDLE_PREFIX+java.util.Base64.getUrlEncoder().encodeToString(buffer.toByteArray())
        assertThrows(InputError::class.java){unpackBundle(link)}
    }
    @Test fun largestQr() {
        val text="x".repeat(QR_BYTES)
        assertEquals(text,scan(text))
        assertTrue(runCatching {qrMatrix(text+"x")}.isFailure)
    }
}

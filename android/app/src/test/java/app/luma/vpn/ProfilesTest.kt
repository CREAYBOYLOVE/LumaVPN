package app.luma.vpn

import java.util.Base64
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Test
import org.junit.Assert.*

class ProfilesTest {
    @Test fun r46NeedsTrustedParentAndDoesNotDuplicateExistingRoot() {
        val factory=javax.net.ssl.TrustManagerFactory.getInstance(javax.net.ssl.TrustManagerFactory.getDefaultAlgorithm())
        factory.init(null as java.security.KeyStore?)
        val roots=factory.trustManagers.filterIsInstance<javax.net.ssl.X509TrustManager>().first().acceptedIssuers
        val parents=roots.filter {it.subjectX500Principal.name.contains("CN=USERTrust RSA Certification Authority,")}
        val bridge=requireNotNull(r46Bridge(parents))
        assertTrue(bridge.subjectX500Principal.name.contains("CN=Sectigo Public Server Authentication Root R46,"))
        assertNull(r46Bridge(parents+bridge))
        assertNull(r46Bridge(roots.filterNot {it in parents}))
    }

    private val id="00000000-0000-4000-8000-000000000001"
    private fun b64(s:String)=Base64.getUrlEncoder().withoutPadding().encodeToString(s.toByteArray())
    private val link="socks5://127.0.0.1:3128#A"
    @Test fun decodeShares() {
        val lines=listOf("vless://$id@example.test:443?security=tls&type=ws&path=%2Fpath#A",
            "trojan://sample@example.test:443#B","ss://"+b64("aes-128-gcm:sample")+"@example.test:8388#C",
            "vmess://"+b64("""{"v":"2","ps":"示例","add":"example.test","port":"443","id":"$id","net":"grpc","path":"sample","tls":"tls"}"""),
            "hy2://sample@example.test:443","tuic://$id:sample@example.test:443","anytls://sample@example.test:443",link)
        val p=parse(b64(lines.joinToString("\n")))
        assertEquals(8,p.nodes.size)
        assertEquals("示例",p.nodes[3].name)
        assertTrue(p.nodes[0].config.contains("/path"))
    }
    @Test fun clashAndJson() {
        val y=parse("proxies:\n  - {name: test, type: socks5, server: 127.0.0.1, port: 3128}")
        val j=parse("""{"outbounds":[{"tag":"Y","type":"socks","server":"127.0.0.1","server_port":3128},{"type":"direct"}]}""")
        assertEquals(j.nodes.single().id,y.nodes.single().id)
        assertEquals(j.nodes.single().id,parse(link).nodes.single().id)
    }
    @Test fun mixed() {
        val p=parse("$link\n"+link.replace("#A","#B")+"\nunknown://x\nsocks5://127.0.0.1:3129#A")
        assertEquals(2,p.nodes.size);assertEquals(1,p.duplicates);assertEquals(1,p.failed)
    }
    private fun feed(body:String,code:Int=200,mime:String="text/html; charset=UTF-8"):Profile {
        val url="https://example.test/feed"
        return okhttp3.Response.Builder().request(okhttp3.Request.Builder().url(url).build())
            .protocol(okhttp3.Protocol.HTTP_1_1).code(code).message("test")
            .header("Content-Type",mime).header("profile-title","base64:"+b64("测试订阅"))
            .header("subscription-userinfo","upload=7; download=8; total=99")
            .body(body.toResponseBody()).build().use {it.subscription(url)}
    }
    @Test fun mislabeledSubscription() {
        val lines="hysteria2://example@example.test:443#A\nvless://$id@example.test:443?security=tls#B"
        val profile=feed(b64(lines))
        assertEquals(listOf("hysteria2","vless"),profile.nodes.map {it.type})
        assertEquals(0,profile.failed)
        assertEquals("测试订阅",profile.name)
        assertEquals(15L,profile.used)
        assertEquals("https://example.test/feed",profile.url)
        assertEquals(2,profile.replaceWith(feed(lines)).nodes.size)
    }
    @Test fun rejectRealWebPagesAndHttpErrors() {
        val html="\uFEFF  <!DOCTYPE html>\n<html><body>\n$link\n</body></html>"
        for(s in listOf(html,b64(html),"<form>login</form>","<html>captcha</html>")) {
            assertThrows(InputError::class.java){feed(s)}
            assertThrows(InputError::class.java){feed(s,mime="text/plain")}
        }
        for(code in listOf(401,403,500)) assertThrows(InputError::class.java){feed(link,code)}
        assertThrows(InputError::class.java){feed("A".repeat(LIMIT+1))}
    }
    @Test fun pinnedHysteriaPreservesDigestAndPortRanges() {
        val pin="ab".repeat(32)
        val uri="hy2://sample@example.test:443?sni=example.test&insecure=0&pinSHA256=$pin"
        val p=feed(b64("$uri&mport=2000-3000\n$uri\n$link\n$link"))
        assertEquals(3,p.nodes.size)
        assertEquals(1,p.duplicates)
        assertEquals(0,p.failed)
        val n=p.nodes.first()
        assertTrue(validShape(n))
        val out=org.json.JSONObject(n.config)
        assertEquals("2000:3000",out.getJSONArray("server_ports").getString(0))
        val tls=out.getJSONObject("tls")
        assertFalse(tls.optBoolean("insecure"))
        assertEquals("example.test",tls.getString("server_name"))
        val hash=tls.getJSONArray("certificate_sha256").getString(0)
        assertArrayEquals(ByteArray(32){0xab.toByte()},Base64.getDecoder().decode(hash))
        assertFalse(tls.has("certificate_public_key_sha256"))
        assertEquals(n.id,parse(nodeLink(n)).nodes.single().id)
        assertEquals(p.nodes.map {it.id},parse(shareLink(p.nodes)).nodes.map {it.id})
    }
    @Test fun malformedPinsAndPortsAreRejected() {
        val base="hysteria2://sample@example.test:443?"
        for(q in listOf("mport=0-443","mport=200-100","mport=1-65536","mport=bad","pinSHA256=bad",
            "pinSHA256=","insecure=1&pinSHA256="+"ab".repeat(32))) {
            assertThrows(InputError::class.java){parse(base+q)}
        }
        assertThrows(InputError::class.java){parse("trojan://sample@example.test:443?mport=100-200")}
    }
    @Test fun metadata() {
        val p=parse(link,info="upload=7; download=8; expire=10; total=99")
        assertEquals(15L,p.used);assertTrue(p.expired)
        assertNull(parse(link).used);assertNull(parse(link).expiry)
    }
    @Test fun invalid() {
        listOf("","<html>login</html>","javascript:bad","vless://bad@invalid:0",
            "trojan://sample@example.test:443?allowInsecure=1","a".repeat(LIMIT+1),"[".repeat(32)+"]".repeat(32),
            """{"type":"socks","server":"a","server_port":1,"key_path":"test"}""").forEach {assertTrue(runCatching {parse(it)}.isFailure)}
    }
    @Test fun guardRefresh() {
        val p=parse((1..10).joinToString("\n"){"socks5://127.0.0.1:"+it})
        assertTrue(runCatching {p.replaceWith(parse(link))}.isFailure)
        assertTrue(runCatching {p.replaceWith(p.copy(failed=1))}.isFailure)
        assertEquals(p.id,p.replaceWith(p.copy(id="new")).id)
    }
    @Test fun many() {
        val p=parse((1..1000).joinToString("\n"){"socks5://127.0.0.1:"+it+"#测试"})
        assertEquals(1000,p.nodes.size)
        assertEquals(1000,p.nodes.map {it.id}.distinct().size)
    }
    @Test fun backupStaysWithinOriginalCountryAndProfile() {
        val p=parse(listOf("🇯🇵 A","🇺🇸 B","🇯🇵 C","🇯🇵 D").mapIndexed {i,name->
            "anytls://sample@n$i.example.test:443#$name"
        }.joinToString("\n"))
        val (a,b,c,d)=p.nodes
        val state=State().add(p).copy(selected=a.id,names=mapOf(b.id to "🇯🇵"))
            .recordProxy(b.id,5).recordProxy(c.id,100).recordProxy(d.id,200)
        assertEquals(c,state.backupCandidates(p,a).firstOrNull())
        assertNull(state.verifiedChoice(p,a,mapOf(b.id to Measure(1),c.id to Measure(-1))))
        assertEquals(d to true,state.verifiedChoice(p,a,mapOf(b.id to Measure(1),d.id to Measure(200,autoAlpn=true))))
        assertNull(state.copy(profiles=listOf(p.copy(nodes=listOf(a,b)))).backupCandidates(p,a).firstOrNull())
        assertNull(state.backupCandidates(p,a.copy(name="unknown")).firstOrNull())
        assertNull(state.backupCandidates(p,a.copy(name="🇯🇵 → 🇺🇸")).firstOrNull())
        assertEquals(d,state.recordProxy(c.id,-1).backupCandidates(p,a).firstOrNull())
        assertNull(state.recordProxy(c.id,-1).recordProxy(d.id,-1).backupCandidates(p,a).firstOrNull())
        assertNull(state.backupCandidates(p.copy(id="other"),a).firstOrNull())
    }
    @Test fun automaticReconnectKeepsLastCountry() {
        val p=parse("anytls://sample@a.example.test:443#🇫🇷 A\nanytls://sample@b.example.test:443#🇺🇸 B\nanytls://sample@c.example.test:443#🇫🇷 C")
        val (a,b,c)=p.nodes
        val s=State().add(p).recordProxy(b.id,1).recordProxy(c.id,260).recordProxy(a.id,320).recordProxy(a.id,-1)
        assertEquals(c,s.pick())
        assertEquals(b,s.copy(selected=b.id).pick())
        assertEquals(b,s.copy(remember=false).pick())
    }
    @Test fun preferValidatedWifiOverMobileWhenVpnIsDefault() {
        val mobile=networkRank(true,false,false,false)
        val wifi=networkRank(true,true,true,false)
        assertTrue(wifi>mobile)
        assertTrue(mobile>networkRank(false,true,true,false))
        assertTrue(networkRank(true,false,false,true)>wifi)
    }
    @Test fun bootstrapOnlyForNode() {
        val json=org.json.JSONObject(config(parse(link).nodes.single(),State()))
        val dns=json.getJSONObject("dns")
        assertEquals("local",dns.getJSONArray("servers").getJSONObject(0).getString("type"))
        assertEquals("proxy",dns.getJSONArray("servers").getJSONObject(1).getString("detour"))
        assertEquals("remote",dns.getString("final"))
    }
    @Test fun realTransferOutranksPortAndPersistsFailures() {
        val p=parse("$link\nhy2://sample@example.test:443")
        val (tcp,udp)=p.nodes
        val old=State().add(p).copy(last=udp.id,stats=mapOf(tcp.id to Measure().record(8),udp.id to Measure().record(405)))
        assertEquals(udp,old.pick())
        val tested=old.recordProxy(udp.id,405)
        assertEquals(udp,tested.pick())
        val bad=tested.recordProxy(udp.id,-1).copy(stats=mapOf(udp.id to Measure().record(1)))
        assertEquals(tcp,bad.pick())
        assertEquals(udp,bad.copy(selected=udp.id).pick())
        assertEquals(tcp,bad.copy(selected=udp.id).pick(udp.id))
        assertEquals(udp,bad.recordProxy(udp.id,230).pick())
        assertEquals(tcp,old.copy(remember=false).pick())
    }
    @Test fun ipv4FallbackBlocksV6AndPreservesProxyDns() {
        val node=parse(link).nodes.single()
        val s=State(ipv6=true)
        val root=org.json.JSONObject(config(node,s.copy(ipv6=false)))
        assertEquals(1,root.getJSONArray("inbounds").getJSONObject(0).getJSONArray("address").length())
        assertEquals("ipv4_only",root.getJSONObject("dns").getString("strategy"))
        assertEquals("reject",root.getJSONObject("route").getJSONArray("rules").getJSONObject(1).getString("action"))
        assertEquals("proxy",root.getJSONObject("route").getString("final"))
        assertTrue(s.ipv6)
    }
    @Test fun reuseFallbackOnlyBrieflyOnSameNode() {
        val s=State(ipv6=true).recordProxy("first",260,1000L)
        assertEquals(1000L,s.cachedV4("first",1001L))
        assertEquals(0L,s.cachedV4("other",1001L))
        assertEquals(0L,s.cachedV4("first",1801000L))
        assertEquals(0L,s.cachedV4("first",900L))
        assertEquals(0L,s.copy(ipv6=false).cachedV4("first",1001L))
        assertEquals(0L,s.recordProxy("first",-1).cachedV4("first",1001L))
        assertEquals(0L,Vault.gson.fromJson("{}",State::class.java).cachedV4("first"))
    }
    private fun localProbe(vararg replies:String,reuse:Boolean=true):Probe {
        return java.net.ServerSocket(0,1,java.net.InetAddress.getByName("127.0.0.1")).use {server->
            server.soTimeout=4000
            val worker=java.util.concurrent.FutureTask {
                server.accept().use {socket->
                    socket.soTimeout=4000
                    val reader=socket.getInputStream().bufferedReader()
                    for(reply in replies) {
                        check(reader.readLine().startsWith("GET "))
                        while(reader.readLine().isNotEmpty()) {}
                        socket.getOutputStream().write(("HTTP/1.1 "+reply+"\r\nContent-Length: 0\r\n\r\n").toByteArray())
                    }
                    check(reader.readLine()==null)
                }
            }
            kotlin.concurrent.thread(isDaemon=true) {worker.run()}
            val request=okhttp3.Request.Builder().url("http://example.test:"+server.localPort+"/generate_204").build()
            val result=runBlocking {timedProbe(request,reuse)}
            worker.get(6,java.util.concurrent.TimeUnit.SECONDS)
            result
        }
    }
    @Test fun onlyASecond204OnTheSameSocketMeasuresReuse() {
        val both=localProbe("204 OK","204 OK")
        assertTrue(both.ms>0 && both.reuseMs>0)
        val failed=localProbe("204 OK","503 Error")
        assertTrue(failed.ms>0 && failed.reuseMs==0)
        assertEquals(Probe(-1),localProbe("302 Redirect"))
    }
    @Test fun singleRequestForRecoveryAndClosedSockets() {
        val single=localProbe("204 OK",reuse=false)
        assertTrue(single.ms>0 && single.reuseMs==0)
        val closed=localProbe("204 OK\r\nConnection: close")
        assertTrue(closed.ms>0 && closed.reuseMs==0)
    }
    @Test fun oldAndReplacedMeasurementsNeverInventReuse() {
        val saved=Measure().record(530).copy(reuseMs=88)
        assertEquals(saved,Vault.gson.fromJson(Vault.gson.toJson(saved),Measure::class.java))
        assertEquals(0,Vault.gson.fromJson("""{"ms":500}""",Measure::class.java).reuseMs)
        assertEquals(0,saved.record(-1).reuseMs)
        assertEquals(0,saved.record(190).reuseMs)
    }
    @Test fun quickVerificationNeedsNoSecondSite()=runBlocking {
        val calls=mutableListOf<Int>()
        assertEquals(123,firstVerified(1000) {calls+=it;123})
        assertEquals(listOf(0),calls)
    }
    @Test fun stalledVerificationIsCancelledWhenBackupPasses()=runBlocking {
        var cancelled=false
        val ms=kotlinx.coroutines.withTimeout(2000) {
            firstVerified(20) {site->
                if(site==0) try {kotlinx.coroutines.awaitCancellation()} finally {cancelled=true}
                else 230
            }
        }
        assertEquals(230,ms)
        assertTrue(cancelled)
    }
    @Test fun errorDoesNotBeatSlowerSuccess()=runBlocking {
        val started=kotlinx.coroutines.CompletableDeferred<Unit>()
        val ms=kotlinx.coroutines.withTimeout(2000) {
            firstVerified(20) {site->
                if(site==0) {started.await();kotlinx.coroutines.delay(20);320}
                else {started.complete(Unit);-1}
            }
        }
        assertEquals(320,ms)
        assertEquals(230,firstVerified(1000) {if(it==0) -1 else 230})
        assertEquals(-1,firstVerified(1000) {-1})
    }
    @Test fun cancellingVerificationStopsBothRequests()=runBlocking {
        val both=kotlinx.coroutines.CompletableDeferred<Unit>()
        val closed=mutableSetOf<Int>()
        val job=async {
            firstVerified(20) {
                if(it==1) both.complete(Unit)
                try {kotlinx.coroutines.awaitCancellation()} finally {closed+=it}
            }
        }
        kotlinx.coroutines.withTimeout(2000) {both.await();job.cancel();job.join()}
        assertEquals(setOf(0,1),closed)
    }
    @Test fun fiftySameHostTestsCanRunTogether()=runBlocking {
        // No request leaves the test process. Hold each call until all 50 have started.
        val gate=java.util.concurrent.CountDownLatch(50)
        val client=tester.newBuilder().addInterceptor {chain->
            gate.countDown()
            val ready=gate.await(4,java.util.concurrent.TimeUnit.SECONDS)
            okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1)
                .code(if(ready) 204 else 503).message("test").body("".toResponseBody()).build()
        }.build()
        val calls=(1..50).map {i->async {
            val req=okhttp3.Request.Builder().url("https://example.test:"+(21000+i)+"/generate_204").build()
            client.newCall(req).is204()
        }}
        assertTrue(calls.awaitAll().all {it})
        assertTrue(TEST_LIMIT>=50)
    }
    @Test fun everyProtocolUsesIsolatedProxyRoutes() {
        val nodes=parse("$link\nhy2://sample@example.test:443\ntuic://$id:sample@example.test:8443").nodes
        assertEquals(3,nodes.size)
        val root=org.json.JSONObject(testConfig(nodes,(21000..21005).toList()))
        val backup=org.json.JSONObject(testConfig(nodes,(21000..21005).toList(),recovery=true))
        assertNotEquals(root.getJSONObject("experimental").toString(),backup.getJSONObject("experimental").toString())
        assertEquals(3,root.getJSONArray("outbounds").length())
        val rules=root.getJSONObject("route").getJSONArray("rules")
        for(i in 0..5) {
            val input=root.getJSONArray("inbounds").getJSONObject(i)
            assertEquals("127.0.0.1",input.getString("listen"))
            assertEquals(443,input.getInt("override_port"))
            assertEquals(input.getString("tag"),rules.getJSONObject(i).getString("inbound"))
            assertEquals("path"+i/2,rules.getJSONObject(i).getString("outbound"))
        }
    }
    @Test fun measurementsRemainSeparateFromSelection() {
        val s=State(last="fixed").withTests(mapOf("node" to Measure(83,100)))
        assertEquals("fixed",s.last)
        assertTrue(s.recent.isEmpty())
        val bad=s.withTests(mapOf("node" to Measure(-1,101)))
        assertEquals(-1,bad.stats["node"]!!.ms)
        assertEquals(-1,bad.withTests(s.stats).checks["node"]!!.ms)
    }
    @Test fun malformedLimitsDoNotWrap() {
        val p=parse(link,info="upload=9223372036854775807; download=1; expire=9223372036854775807")
        assertNull(p.used)
        assertNull(p.expiry)
    }
    @Test fun invalidNumbersAreNotTruncated() {
        for(port in listOf("3128.9","4294970424")) {
            assertTrue(runCatching {parse("""{"type":"socks","server":"example.test","server_port":$port}""")}.isFailure)
        }
    }
    @Test fun brokenIdentityAndTlsAreRejected() {
        for(bad in listOf("vless://1-2-3-4-5@example.test:443",
            "vmess://"+b64("""{"add":"example.test","port":"443","id":"$id","tls":"reality"}"""),
            "proxies:\n  - {name: test, type: vless, server: example.test, port: 443, uuid: $id, tls: ture}"))
            assertTrue(runCatching {parse(bad)}.isFailure)
    }
    @Test fun dnsRejectsIgnoredOrInvalidParameters() {
        val n=parse(link).nodes.single()
        for(bad in listOf("tls://example.test:99999","udp://example.test:0","tls://example.test/path","https://example.test/dns-query?foo=1"))
            assertTrue(runCatching {config(n,State(dns=bad))}.isFailure)
    }
    @Test fun latestFaultDoesNotPromoteAnOldPass() {
        val p=parse("$link\nsocks5://127.0.0.1:3129")
        val (a,b)=p.nodes
        val s=State().add(p).recordProxy(a.id,12).recordProxy(b.id,300)
        val failed=s.withTests(mapOf(a.id to Measure().record(-2)))
        assertEquals(b,failed.pick())
        assertEquals(12,failed.checks[a.id]?.ms)
        assertEquals(a,failed.copy(selected=a.id).pick())
        assertEquals(a,failed.recordProxy(a.id,15).pick())
    }
    @Test fun expiredHistoryIsMarked() {
        val old=Measure(30,System.currentTimeMillis()-86400000L)
        assertTrue(testStamp(old,old).startsWith("历史"))
    }
    @Test fun pausedProfileLosesItsFixedSelection() {
        val p=parse(link)
        val other=parse("socks5://127.0.0.1:3129")
        val s=State().add(p).add(other).copy(selected=p.nodes.single().id)
        for(delete in listOf(true,false)) {
            val next=s.editProfile(p.id,delete)
            assertEquals("",next.selected)
            assertEquals(other.id,next.group)
            assertEquals(other.nodes.single(),next.pick())
            assertEquals(s.selected,s.editProfile(other.id,delete).selected)
        }
    }
    @Test fun anyTlsCompatibilityChangesOnlyTheSingleH3Hint() {
        val n=parse("anytls://sample@example.test:443?sni=example.test&alpn=h3").nodes.single()
        val alt=requireNotNull(n.autoAlpnVariant())
        assertEquals(n.id,alt.id)
        assertEquals(n.link,alt.link)
        val original=org.json.JSONObject(n.config)
        val tls=original.getJSONObject("tls")
        assertEquals("h3",tls.getJSONArray("alpn").getString(0))
        tls.remove("alpn")
        assertEquals(original.toString(),org.json.JSONObject(alt.config).toString())
        assertNull(alt.autoAlpnVariant())
        assertFalse(org.json.JSONObject(alt.config).getJSONObject("tls").optBoolean("insecure"))
        for(raw in listOf("anytls://sample@example.test:443?alpn=h3,h2",
            "anytls://sample@example.test:443?alpn=h2","hy2://sample@example.test:443?alpn=h3",
            "tuic://$id:sample@example.test:443?alpn=h3","trojan://sample@example.test:443?alpn=h3"))
            assertNull(parse(raw).nodes.single().autoAlpnVariant())
    }
    @Test fun rememberOnlyFreshVerifiedAnyTlsFallback() {
        val n=parse("anytls://sample@example.test:443?alpn=h3").nodes.single()
        val m=Measure().record(120).copy(autoAlpn=true)
        val saved=State().withTests(mapOf(n.id to m))
        assertTrue(saved.useAutoAlpn(n))
        assertFalse(saved.recordProxy(n.id,-1).useAutoAlpn(n))
        assertFalse(saved.recordProxy(n.id,97).useAutoAlpn(n))
        assertFalse(saved.withTests(mapOf(n.id to m.copy(ms=-2))).useAutoAlpn(n))
        assertFalse(State().withTests(mapOf(n.id to m.copy(last=m.last-86400000))).useAutoAlpn(n))
        assertFalse(Vault.gson.fromJson("""{"ms":100}""",Measure::class.java).autoAlpn)
    }
    @Test fun external() {
        assertEquals("https://example.test/feed",unwrap("clash://install-config?url=https%3A%2F%2Fexample.test%2Ffeed"))
        assertEquals("https://example.test/feed",unwrap("hiddify://import/https://example.test/feed"))
    }
}

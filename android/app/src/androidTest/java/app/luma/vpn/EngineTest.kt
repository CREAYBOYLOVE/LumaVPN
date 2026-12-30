package app.luma.vpn

import androidx.test.platform.app.InstrumentationRegistry
import com.hiddify.core.libbox.Libbox
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import org.junit.Test
import org.junit.Assert.*
import java.util.Base64

class EngineTest {
    val app get()=InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Luma
    @Test fun failedProxyIsNotAValidDelay()=runBlocking {
        check(app.ready)
        val cm=app.getSystemService(android.net.ConnectivityManager::class.java)
        val net=requireNotNull(cm.physical())
        val before=cm.tunnel()
        val n=parse("socks5://127.0.0.1:1").nodes.single()
        val events=mutableListOf<Int>()
        testPaths(app,net,listOf(n)) {_,probe->events.add(probe.ms)}
        assertEquals(listOf(0,-1),events)
        assertEquals(before,cm.tunnel())
    }
    @Test fun canTestWhileMainCoreOwnsItsCache()=runBlocking {
        check(app.ready)
        val cm=app.getSystemService(android.net.ConnectivityManager::class.java)
        val net=requireNotNull(cm.physical())
        val platform=AndroidPlatform(cm).apply { underlying=net }
        val server=Libbox.newCommandServer(platform,platform)
        val node=parse("socks5://127.0.0.1:1").nodes.single()
        try {
            server.startOrReloadService(config(node,State(),null),com.hiddify.core.libbox.OverrideOptions())
            val events=mutableListOf<Int>()
            testPaths(app,net,listOf(node)) {_,probe->events.add(probe.ms)}
            assertEquals(listOf(0,-1),events)
        } finally {runCatching {server.closeService()};server.close()}
    }
    @Test fun checkOutbounds() {
        val id="00000000-0000-4000-8000-000000000001"
        val key=Base64.getEncoder().encodeToString(ByteArray(32) { (it+1).toByte() })
        val examples=listOf(
            "socks5://127.0.0.1:3128",
            "http://user:pass@127.0.0.1:3128",
            "https://user:pass@example.test:443",
            "vless://$id@example.test:443?security=tls&type=ws&path=%2F",
            "trojan://sample@example.test:443",
            "ss://YWVzLTEyOC1nY206c2FtcGxl@example.test:8388",
            "vmess://"+Base64.getEncoder().encodeToString("""{"add":"example.test","port":"443","id":"$id","net":"grpc","path":"sample","tls":"tls"}""".toByteArray()),
            "hy2://sample@example.test:443",
            "tuic://$id:sample@example.test:443",
            "anytls://sample@example.test:443",
            "wireguard://$key@127.0.0.1:51820?publickey=$key&address=10.33.0.1/32",
            "hysteria://sample@example.test:443?upmbps=10&downmbps=30")
        val bad=mutableListOf<String>()
        for(link in examples) {
            try {
                val node=parse(link).nodes.single()
                app.validate(node)
                Libbox.checkConfig(config(node,State(ipv6=true,mode=1,region="jp",lan=true)))
                val profile=Profile("Test","",listOf(node),"local")
                val saved=Vault.gson.fromJson(Vault.gson.toJson(profile),Profile::class.java)
                assertEquals(node,saved.nodes.single())
            } catch(e:Exception){bad+=link.substringBefore(":")}
        }
        assertTrue("Rejected protocols $bad",bad.isEmpty())
    }
    @Test fun largeBatchAndIsolation() {
        val input=parse((1..1000).joinToString("\n"){"socks5://127.0.0.1:"+(it+30000)})
        val invalid=input.nodes.first().copy(config="""{"type":"invalid"}""")
        val badCipher=parse("ss://unknown:pass@127.0.0.1:3128").nodes.single()
        val result=app.checked(input.copy(nodes=input.nodes.take(250)+invalid+badCipher+input.nodes.drop(250)))
        assertEquals(1000,result.nodes.size)
        assertEquals(2,result.failed)
        assertEquals(input.nodes,result.nodes)
    }
    private suspend fun withFeed(block:suspend (String)->Unit) {
        val original=app.store.data.first()
        java.net.ServerSocket(0,1,java.net.InetAddress.getByName("127.0.0.1")).use {server->
            val worker=kotlin.concurrent.thread {
                runCatching {
                    server.accept().use { socket->
                        socket.soTimeout=3000
                        val input=socket.getInputStream().bufferedReader()
                        while(!input.readLine().isNullOrEmpty()) {}
                        val body="socks5://127.0.0.1:18777"
                        socket.getOutputStream().write(("HTTP/1.1 200 OK\r\nContent-Length: "+body.length+"\r\nConnection: close\r\n\r\n"+body).toByteArray())
                    }
                }
            }
            try {block("http://127.0.0.1:"+server.localPort+"/feed")}
            finally {server.close();worker.join(4000);app.store.updateData {original}}
        }
    }
    @Test fun refreshCannotClaimSuccessAfterDeletion()=runBlocking {
        withFeed {url->
            val p=parse("socks5://127.0.0.1:18776",url)
            app.store.updateData {State()}
            assertFalse(app.refresh(p))
            assertTrue(app.store.data.first().profiles.isEmpty())
        }
    }
    @Test fun editCannotDuplicateAnotherSubscription()=runBlocking {
        withFeed {url->
            val p=parse("socks5://127.0.0.1:18776",url+"2")
            app.store.updateData {State().add(p).add(p.copy(id="different",url=url))}
            assertFalse(app.refresh(p,url))
            assertEquals(p.url,app.store.data.first().profiles.first().url)
        }
    }
    @Test fun nestedImportCannotSkipConfirmation()=runBlocking {
        withFeed {url->
            val text=unwrap("hiddify://import/clash://install-config?url="+java.net.URLEncoder.encode(url,"UTF-8"))
            assertFalse(isWeb(text))
            assertTrue(runCatching {app.read(text)}.isFailure)
        }
    }
    @Test fun validRefreshKeepsIdentityAndClearsMissingSelection()=runBlocking {
        withFeed {url->
            val p=parse("socks5://127.0.0.1:18776",url)
            app.store.updateData {State().add(p).copy(selected=p.nodes.single().id)}
            assertTrue(app.refresh(p))
            val s=app.store.data.first()
            assertEquals(p.id,s.current()?.id)
            assertEquals(18777,s.pick()?.port)
            assertEquals("",s.selected)
        }
    }
    @Test fun rapidSwitchThenPauseDoesNotUseAnotherProfile()=runBlocking {
        org.junit.Assume.assumeTrue(android.net.VpnService.prepare(app)==null)
        val original=app.store.data.first()
        val p=parse("socks5://127.0.0.1:1")
        val other=parse("socks5://127.0.0.1:2")
        try {
            app.store.updateData {State(failover=false).add(p).add(other)}
            app.command(START)
            val since=kotlinx.coroutines.withTimeout(15000) {live.first {it.node!=null}}.since
            repeat(3) {app.command(SWITCH)}
            kotlinx.coroutines.withTimeout(15000) {live.first {it.since>since && it.group==p.id}}
            app.store.updateData {it.editProfile(p.id,delete=false)}
            kotlinx.coroutines.withTimeout(5000) {live.first {!it.active}}
            kotlinx.coroutines.withTimeout(5000) {
                while(app.getSystemService(android.net.ConnectivityManager::class.java).tunnel()!=null) kotlinx.coroutines.delay(100)
            }
            assertTrue(app.store.data.first().manualStop)
        } finally {
            app.command(STOP)
            kotlinx.coroutines.withTimeout(10000) {live.first {!it.active}}
            app.store.updateData {original}
        }
        Unit
    }
    @Test fun notificationFollowsPrivacyWithoutRestart()=runBlocking {
        org.junit.Assume.assumeTrue(android.net.VpnService.prepare(app)==null)
        val original=app.store.data.first()
        val p=parse("socks5://127.0.0.1:1#LocalFixture")
        val nm=app.getSystemService(android.app.NotificationManager::class.java)
        fun text()=nm.activeNotifications.firstOrNull {it.id==17}?.notification?.extras?.getCharSequence(android.app.Notification.EXTRA_TEXT)
        try {
            app.store.updateData {State(hide=false,failover=false).add(p)}
            app.command(START)
            kotlinx.coroutines.withTimeout(15000) {live.first {it.node!=null}}
            val since=live.value.since
            kotlinx.coroutines.withTimeout(5000) {while(text()!="LocalFixture") kotlinx.coroutines.delay(100)}
            app.store.updateData {it.copy(hide=true)}
            kotlinx.coroutines.withTimeout(5000) {while(text()!="Luma VPN") kotlinx.coroutines.delay(100)}
            assertEquals(since,live.value.since)
            assertNotEquals(Phase.ON,live.value.phase)
        } finally {
            app.command(STOP)
            kotlinx.coroutines.withTimeout(10000) {live.first {!it.active}}
            app.store.updateData {original}
        }
        Unit
    }
    @Test fun anyTlsRetryDoesNotCreateAnExtraResultOrDisableTls()=runBlocking {
        val n=parse("anytls://sample@127.0.0.1:1?alpn=h3&sni=example.test").nodes.single()
        val alt=requireNotNull(n.autoAlpnVariant())
        app.validate(n)
        app.validate(alt)
        val outbound=org.json.JSONObject(config(alt,State())).getJSONArray("outbounds").getJSONObject(1)
        val tls=outbound.getJSONObject("tls")
        assertEquals("example.test",tls.getString("server_name"))
        assertTrue(tls.getBoolean("enabled"))
        assertFalse(tls.optBoolean("insecure"))
        assertFalse(tls.has("alpn"))
        val net=requireNotNull(app.getSystemService(android.net.ConnectivityManager::class.java).physical())
        val results=mutableListOf<Pair<Int,Boolean>>()
        testBatch(app,net,listOf(n)) {node,probe,compat->
            assertEquals(n.id,node.id)
            results.add(probe.ms to compat)
        }
        assertEquals(listOf(0 to false,-1 to false),results)
    }
    @Test fun encryptedStore()=runBlocking {
        val original=app.store.data.first()
        try {
            val p=parse("socks5://127.0.0.1:18777#LabSecretExample")
            app.store.updateData {it.copy(profiles=it.profiles+p)}
            val f=java.io.File(app.noBackupFilesDir,"profiles.bin")
            assertFalse(f.readBytes().toString(Charsets.ISO_8859_1).contains("LabSecretExample"))
            assertEquals(p,f.inputStream().use {Vault.readFrom(it)}.profiles.last())
        } finally {app.store.updateData {original}}
        Unit
    }
}

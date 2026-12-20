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

package app.luma.vpn

import android.app.Application
import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties.*
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.Serializer
import com.google.gson.Gson
import com.hiddify.core.libbox.Libbox
import com.hiddify.core.libbox.SetupOptions
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.*
import java.security.KeyStore
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import javax.crypto.*
import javax.crypto.spec.GCMParameterSpec
import kotlin.math.abs

private val flagPattern=Regex("[\\x{1F1E6}-\\x{1F1FF}]{2}")
private val countryFlags=java.util.Locale.getISOCountries().map {code->
    code.map {String(Character.toChars(0x1F1E6+(it-'A')))}.joinToString("")
}.toSet()

// Only trust an unambiguous country flag on the original subscription entry.
internal fun Node.countryFlag()=flagPattern.findAll(name).map {it.value}.distinct().singleOrNull()?.takeIf {it in countryFlags}

data class Measure(val ms:Int=0,val last:Long=0,val reliability:Double=.75,val jitter:Int=0,val failures:Int=0,val ipv4At:Long=0,val autoAlpn:Boolean=false,val reuseMs:Int=0) {
    fun recentTest(limit:Long=86400000L)=System.currentTimeMillis()-last in 0L until limit
    fun record(n:Int) = Measure(n,System.currentTimeMillis(),reliability*.7+if(n>0).3 else 0.0,
        if(n>0 && ms>0) (jitter+abs(n-ms))/2 else jitter, if(n>0) 0 else (failures+1).coerceAtMost(6))
}
data class State(val profiles:List<Profile> = emptyList(),val group:String="",val selected:String="",
    val last:String="",val recent:List<String> = emptyList(),val favorites:List<String> = emptyList(),
    val checks:Map<String,Measure> = emptyMap(),val names:Map<String,String> = emptyMap(),val stats:Map<String,Measure> = emptyMap(),
    val mode:Int=0,val split:Int=0,val apps:List<String> = emptyList(),val region:String="",val prefer:String="",
    val dns:String="https://1.1.1.1/dns-query",val ipv6:Boolean=false,val lan:Boolean=false,val mtu:Int=0,
    val strict:Boolean=false,val reconnect:Boolean=true,val failover:Boolean=true,val remember:Boolean=true,
    val launch:Boolean=false,val boot:Boolean=false,val manualStop:Boolean=false,val wanted:Boolean=false,
    val hours:Int=24,val wifi:Boolean=false,val alert:Boolean=true,val hide:Boolean=true,val speed:Boolean=true,
    val motion:Boolean=true,val theme:Int=0,val english:Boolean=false,val detail:Boolean=false) {
    fun current()=profiles.firstOrNull { it.id==group && !it.paused }?:profiles.firstOrNull { !it.paused }
    fun label(n:Node)=names[n.id]?:n.name
    fun cachedV4(id:String,now:Long=System.currentTimeMillis()):Long {
        val time=checks[id]?.ipv4At?:0L
        return if(ipv6 && time>0 && now-time in 0L until 1800000L) time else 0L
    }
    fun useAutoAlpn(n:Node)=n.type=="anytls" && latestCheck(n.id)?.let {it.ms>0 && it.autoAlpn}==true
    fun recordProxy(id:String,ms:Int,ipv4At:Long=0,autoAlpn:Boolean=false):State {
        val m=(checks[id]?:Measure()).record(ms).copy(ipv4At=ipv4At,autoAlpn=ms>0 && autoAlpn)
        val next=copy(checks=checks+(id to m),stats=stats+(id to m))
        return if(ms>0) next.copy(last=id,recent=(listOf(id)+recent).distinct().take(30)) else next
    }
    fun withTests(results:Map<String,Measure>):State {
        val fresh=results.filter { (id,m)->m.last>=(stats[id]?.last?:0) }
        return copy(stats=stats+fresh,checks=checks+fresh.filterValues {it.ms>0 || it.ms==-1})
    }
    fun latestCheck(id:String)=checks[id]?.takeIf {it.last==stats[id]?.last && it.ms==stats[id]?.ms && it.recentTest()}
    fun rank(n:Node):Double {
        val verified=checks[n.id]?.takeIf {it.recentTest() && stats[n.id]?.ms!=-2}
        val m=verified?:stats[n.id]?:Measure()
        val fresh=m.recentTest(3600000)
        val cost=if(fresh && m.ms>0) m.ms else 400
        val priority=when {
            m.ms==-2 && fresh -> 1500
            verified!=null && verified.ms<0 && fresh -> 10000
            verified!=null && verified.ms>0 -> -3000
            checks[n.id]==null && remember && last==n.id && m.ms>=0 -> -2000
            else -> 0
        }
        return priority+cost+(1-m.reliability)*500+m.jitter*.6+(if(fresh) m.failures*1200 else 0)-
            (if(remember && last==n.id) 90 else 0)-(if(prefer.isNotBlank() && n.name.contains(prefer,true)) 120 else 0)
    }
    fun backupCandidates(p:Profile,node:Node):List<Node> {
        val country=node.countryFlag()?:return emptyList()
        val profile=current()?.takeIf {it.id==p.id && !it.expired}?:return emptyList()
        return profile.nodes.filter {n->
            n.id!=node.id && n.countryFlag()==country &&
                checks[n.id]?.let {it.ms<0 && it.recentTest(120000)}!=true
        }.sortedBy(::rank).take(2)
    }
    fun verifiedChoice(p:Profile,node:Node,results:Map<String,Measure>):Pair<Node,Boolean>? {
        val winner=backupCandidates(p,node).firstOrNull {(results[it.id]?.ms?:0)>0}?:return null
        return winner to results.getValue(winner.id).autoAlpn
    }
    fun pick(skip:String=""):Node? {
        val list=current()?.nodes?:return null
        list.firstOrNull { it.id==selected && it.id!=skip }?.let {return it}
        val country=if(remember) list.firstOrNull {it.id==last}?.countryFlag() else null
        return list.filter {it.id!=skip && (country==null || it.countryFlag()==country)}.minByOrNull(::rank)
    }
    fun editProfile(id:String,delete:Boolean):State {
        val next=if(delete) profiles.filterNot {it.id==id}
            else profiles.map {if(it.id==id) it.copy(paused=!it.paused) else it}
        return if(group==id && next.none {it.id==id && !it.paused})
            copy(profiles=next,group=next.firstOrNull {!it.paused}?.id.orEmpty(),selected="")
        else copy(profiles=next)
    }
    fun add(p:Profile):State {
        checkInput(!p.expired,"该订阅已过期")
        checkInput(profiles.none { it.url==p.url && p.url.isNotEmpty() || it.nodes.map(Node::id).toSet()==p.nodes.map(Node::id).toSet() && p.url.isEmpty() },"该订阅或节点已存在")
        return copy(profiles=profiles+p,group=current()?.id?:p.id)
    }
}

object Vault:Serializer<State> {
    val gson=Gson()
    override val defaultValue=State()
    private val key by lazy {
        val store=KeyStore.getInstance("AndroidKeyStore").apply {load(null)}
        (store.getKey("luma",null) as? SecretKey) ?: KeyGenerator.getInstance(KEY_ALGORITHM_AES,"AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder("luma",PURPOSE_ENCRYPT or PURPOSE_DECRYPT).setBlockModes(BLOCK_MODE_GCM)
                .setEncryptionPaddings(ENCRYPTION_PADDING_NONE).setKeySize(256).build())
        }.generateKey()
    }
    override suspend fun readFrom(input:InputStream):State {
        val iv=ByteArray(12)
        DataInputStream(input).readFully(iv)
        val c=Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE,key,GCMParameterSpec(128,iv))
        return gson.fromJson(String(c.doFinal(input.readBytes()),Charsets.UTF_8),State::class.java)
    }
    override suspend fun writeTo(t:State,output:OutputStream) {
        val c=Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE,key)
        output.write(c.iv)
        output.write(c.doFinal(gson.toJson(t).toByteArray()))
    }
}
class Luma:Application() {
    @Volatile var activeTunnel:Tunnel?=null
    val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    val store by lazy { DataStoreFactory.create(Vault,scope=scope){ File(noBackupFilesDir,"profiles.bin") } }
    val state=MutableStateFlow<State?>(null)
    val notice=MutableStateFlow("")
    val loadFailed=MutableStateFlow(false)
    val ready by lazy {
        Libbox.setup(SetupOptions().apply {
            basePath=filesDir.path
            workingPath=noBackupFilesDir.path
            tempPath=cacheDir.path
            fixAndroidStack=true
            commandServerSecret=java.util.UUID.randomUUID().toString()
            logMaxLines=0
        })
        true
    }
    override fun onCreate() {
        super.onCreate()
        load()
        scope.launch { shortcuts(this@Luma) }
    }
    fun load() {
        loadFailed.value=false
        scope.launch {
            store.data.catch {loadFailed.value=true}.collect {state.value=it}
        }
    }
    fun change(edit:(State)->State) { scope.launch { runCatching { store.updateData { edit(it) } }.onFailure {notice.value=it.hint()} } }
    fun validate(n:Node) {
        check(ready)
        require(validShape(n))
        Libbox.checkConfig(config(n,State(),null))
    }
    // Opening the core validation context dominates the cost for large subscriptions.
    // Split only failing batches, preserving original order and per-node failures.
    fun checked(profile:Profile):Profile {
        check(ready)
        val valid=ArrayList<Node>()
        fun batch(nodes:List<Node>) {
            try {
                if(nodes.size==1) validate(nodes.first()) else {
                    val root=JSONObject(config(nodes.first(),State(),null))
                    val endpoints=root.optJSONArray("endpoints")?:JSONArray()
                    nodes.drop(1).forEachIndexed {i,n->
                        val array=if(n.type=="wireguard") endpoints else root.getJSONArray("outbounds")
                        array.put(JSONObject(n.config).put("tag","check_"+i))
                    }
                    if(endpoints.length()>0) root.put("endpoints",endpoints)
                    Libbox.checkConfig(root.toString())
                }
                valid.addAll(nodes)
            } catch(_:Exception) {
                if(nodes.size>1) {
                    val middle=nodes.size/2
                    batch(nodes.subList(0,middle))
                    batch(nodes.subList(middle,nodes.size))
                }
            }
        }
        profile.nodes.filter(::validShape).chunked(128).forEach(::batch)
        checkInput(valid.isNotEmpty(),"内核未找到有效节点，请检查认证信息、协议和参数")
        return profile.copy(nodes=valid,failed=profile.failed+profile.nodes.size-valid.size)
    }
    // MainActivity unwraps once, before asking the user to confirm the destination.
    fun read(address:String):Profile {
        if(!isWeb(address)) return checked(parse(address))
        var url=address.toHttpUrl()
        checkInput(url.username.isEmpty() && url.password.isEmpty(),"请使用不含登录凭据的订阅网址")
        repeat(4) {
            val response=http.newCall(Request.Builder().url(url).header("User-Agent","Hiddify/5.9.15 Luma/1.0").build()).execute()
            response.use { res->
                if(res.isRedirect) {
                    val next=url.resolve(res.header("Location").orEmpty())?:throw InputError("重定向地址无效")
                    checkInput(next.host==url.host && (next.isHttps || !url.isHttps && next.port==url.port) && next.username.isEmpty() && next.password.isEmpty(),"已阻止跨站或不安全的重定向")
                    url=next
                } else {
                    val p=checked(res.subscription(address))
                    checkInput(!p.expired,"订阅已过期")
                    return p
                }
            }
        }
        throw InputError("订阅重定向次数过多")
    }
    suspend fun refresh(old:Profile,newUrl:String=old.url):Boolean=withContext(Dispatchers.IO) {
        val result=runCatching { old.replaceWith(read(newUrl)) }
        var applied=false
        store.updateData { s->
            if(old !in s.profiles) return@updateData s
            val next=when {
                s.profiles.any {it.id!=old.id && it.url==newUrl}->old.copy(error="订阅地址已存在，已保留原节点")
                else->result.getOrElse {old.copy(error=it.hint()+" · 已保留原节点")}
            }
            applied=next.error.isEmpty()
            val missing=s.group==old.id && s.selected.isNotEmpty() && next.nodes.none {it.id==s.selected}
            s.copy(profiles=s.profiles.map {if(it.id==old.id) next else it},selected=if(missing) "" else s.selected)
        }
        applied
    }
}
internal fun Response.subscription(address:String):Profile {
    checkInput(code!=401 && code!=403,"订阅鉴权失败，请检查地址或有效期")
    checkInput(isSuccessful,"服务器返回错误 "+code)
    // Some subscription servers label valid Base64 feeds as HTML. Check the bounded body instead.
    val title=header("profile-title").orEmpty()
    val name=if(title.startsWith("base64:")) runCatching {un64(title.drop(7))}.getOrDefault("") else title
    return parse(body!!.byteStream().bounded(),address,name,header("subscription-userinfo").orEmpty())
}
val Context.luma get()=applicationContext as Luma
val http=OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).connectTimeout(10,TimeUnit.SECONDS)
    .readTimeout(15,TimeUnit.SECONDS).callTimeout(25,TimeUnit.SECONDS).build()
fun isWeb(s:String)=s.startsWith("http",true) && !s.contains('\n') &&
    s.substringBefore("://").lowercase() in listOf("http","https") && !s.substringAfter("://").substringBefore('/').contains('@')
fun InputStream.bounded(max:Int=LIMIT):String {
    val bytes=ByteArrayOutputStream()
    val buf=ByteArray(8192)
    while(true) {
        val n=read(buf)
        if(n<0) break
        checkInput(bytes.size()+n<=max,"文件过大")
        bytes.write(buf,0,n)
    }
    return bytes.toString("UTF-8")
}

package app.luma.vpn

import android.Manifest
import android.content.*
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.*
import android.os.*
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.runtime.*
import androidx.lifecycle.lifecycleScope
import com.google.zxing.*
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.multi.qrcode.QRCodeMultiReader
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.filterNotNull
import net.lingala.zip4j.io.inputstream.ZipInputStream
import net.lingala.zip4j.io.outputstream.ZipOutputStream
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.EncryptionMethod
import java.io.*
import java.util.concurrent.atomic.AtomicBoolean

class MainActivity:ComponentActivity() {
    val latency=Latency(this)
    var page by mutableIntStateOf(0)
    var dialog by mutableStateOf("")
    var pending by mutableStateOf<Profile?>(null)
    var codes by mutableStateOf<List<String>>(emptyList())
    var input by mutableStateOf("")
    var target by mutableStateOf<Profile?>(null)
    var busy by mutableStateOf(false)
    private var password=charArrayOf()
    private var auth=false
    private val vpn=registerForActivityResult(StartActivityForResult()) {
        auth=false
        if(it.resultCode==RESULT_OK) command(START) else message("未获得 VPN 连接权限")
    }
    private val notification=registerForActivityResult(RequestPermission()) {authorize()}
    private val camera=registerForActivityResult(RequestPermission()) { if(it) dialog="scan" else message("未授予摄像头权限，可从相册选择截图") }
    private val image=registerForActivityResult(GetContent()) { it?.let {u->readUri(u,true)} }
    private val file=registerForActivityResult(OpenDocument()) { it?.let {u->readUri(u,false)} }
    private val save=registerForActivityResult(CreateDocument("application/zip")) { it?.let {u->backup(u,false)}?:clearPassword() }
    private val restore=registerForActivityResult(OpenDocument()) { it?.let {u->backup(u,true)}?:clearPassword() }

    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { Screen(this) }
        if(savedInstanceState==null) dispatch(intent,true)
    }
    override fun onNewIntent(intent:Intent) {super.onNewIntent(intent);setIntent(intent);dispatch(intent,false)}
    private fun dispatch(i:Intent,cold:Boolean) {
        when(i.action) {
            Intent.ACTION_SEND,Intent.ACTION_VIEW -> {
                val uri:Uri?
                val text:String?
                try {
                    uri=if(i.action==Intent.ACTION_VIEW) i.data else i.getParcelableExtra<Parcelable>(Intent.EXTRA_STREAM) as? Uri
                    text=i.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
                } catch(_:RuntimeException) {message("无法读取分享内容");return}
                when {
                    uri?.scheme=="content"->readUri(uri,i.type?.startsWith("image/")==true)
                    uri!=null->offer(uri.toString())
                    text!=null->offer(text)
                    else->message("未收到可导入内容")
                }
            }
            "profiles"->page=2
            "scan"->scan()
            "add"->dialog="add"
            START->dialog="connect"
            Intent.ACTION_MAIN->if(cold && i.categories?.contains(Intent.CATEGORY_LAUNCHER)==true) lifecycleScope.launch {
                val s=luma.state.filterNotNull().first()
                if(s.launch && !s.manualStop && s.current()!=null && !live.value.active && s.mode!=2) connect()
            }
        }
    }
    fun message(s:String) {luma.notice.value=s}
    fun connect() {
        if(auth || live.value.phase==Phase.STOPPING) return
        if(live.value.active) { command(STOP);return }
        val s=luma.state.value?:return
        if(s.current()==null) {dialog="add";return}
        if(s.mode==2) {dialog="mode";return}
        auth=true
        if(Build.VERSION.SDK_INT>=33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)
            notification.launch(Manifest.permission.POST_NOTIFICATIONS) else authorize()
    }
    private fun authorize() {
        val req=VpnService.prepare(this)
        if(req!=null) vpn.launch(req) else {auth=false;command(START)}
    }
    fun scan() {dialog="";camera.launch(Manifest.permission.CAMERA)}
    fun gallery() {dialog="";image.launch("image/*")}
    fun openFile() {dialog="";file.launch(arrayOf("*/*"))}
    fun clipboard() {
        val text=getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text?.toString()
        if(text.isNullOrBlank()) message("剪贴板没有可用文字") else offer(text)
    }
    fun copy(s:String) {
        val clip=ClipData.newPlainText("Luma",s)
        clip.description.extras=PersistableBundle().apply {putBoolean("android.content.extra.IS_SENSITIVE",true)}
        getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
        message("已复制")
    }
    fun task(block:suspend ()->Unit)=task({},block)
    private fun <T> task(done:(T)->Unit,block:suspend ()->T) {
        if(busy) {message("请等待当前任务完成");return}
        busy=true
        lifecycleScope.launch {
            val result=try {withContext(Dispatchers.IO){block()}}
            catch(e:Exception) {message(e.hint());return@launch}
            finally {busy=false}
            // File and single-code imports start a second task after the read finishes.
            done(result)
        }
    }
    fun offer(raw:String,edit:Profile?=null) {
        runCatching {
            checkInput(raw.length<=LIMIT,"配置过大")
            val value=unwrap(raw)
            checkInput(value.isNotBlank(),"内容为空")
            if(isWeb(value)) {
                val uri=java.net.URI(value)
                checkInput(!uri.host.isNullOrBlank() && uri.userInfo==null,"无效订阅地址")
                input=value
                target=edit
                dialog="fetch"
            } else {
                checkInput(edit==null,"请输入有效的订阅 URL")
                target=null
                import(value)
            }
        }.onFailure {message(it.hint())}
    }
    fun import(raw:String) {
        dialog=""
        val edit=target
        task {
            if(edit!=null) {
                val ok=luma.refresh(edit,raw)
                message(if(ok) "地址已更新" else "更新失败，已保留原配置")
            } else {
                val result=luma.read(raw)
                withContext(Dispatchers.Main) {pending=result;dialog="preview"}
            }
        }
    }
    fun accept(p:Profile) {
        dialog=""
        task {
            luma.store.updateData {it.add(p)}
            withContext(Dispatchers.Main) {page=0;input="";pending=null}
            message("已导入 "+p.nodes.size+" 个节点")
        }
    }
    fun decoded(values:List<String>) {
        if(values.isEmpty()) {message("没有识别到二维码");return}
        getSystemService(android.os.Vibrator::class.java)?.vibrate(VibrationEffect.createOneShot(35,80))
        if(values.size>1) {codes=values;dialog="codes"} else offer(values.first())
    }
    private fun readUri(uri:Uri,picture:Boolean) {
        if(uri.scheme!="content") {message("请选择系统文件或图片");return}
        fun stream()=contentResolver.openInputStream(uri)?:throw IOException()
        if(picture) {
            task(::decoded) {
                val opts=BitmapFactory.Options().apply {inJustDecodeBounds=true}
                stream().use {BitmapFactory.decodeStream(it,null,opts)}
                checkInput(opts.outWidth>0 && opts.outHeight>0,"无法读取图片")
                while(maxOf(opts.outHeight,opts.outWidth)/opts.inSampleSize.coerceAtLeast(1)>2304) opts.inSampleSize=opts.inSampleSize.coerceAtLeast(1)*2
                opts.inJustDecodeBounds=false
                val bmp=stream().use {BitmapFactory.decodeStream(it,null,opts)}?:throw IOException()
                val w=bmp.width;val h=bmp.height
                val pixels=IntArray(w*h)
                bmp.getPixels(pixels,0,w,0,0,w,h)
                bmp.recycle()
                qr(RGBLuminanceSource(w,h,pixels))
            }
        } else task({text:String->offer(text)}) {stream().use { it.bounded() }}
    }
    fun chooseBackup(pass:String,read:Boolean) {
        password=pass.toCharArray()
        if(read) restore.launch(arrayOf("*/*")) else save.launch("Luma-encrypted.zip")
    }
    private fun clearPassword(){password.fill(' ');password=charArrayOf()}
    private fun backup(uri:Uri,read:Boolean)=task {
        try {
            checkInput(password.size>=10,"请重新输入备份密码")
            if(read) {
                val data=ZipInputStream(contentResolver.openInputStream(uri),password).use {z->
                    checkInput(z.nextEntry?.isEncrypted==true,"请选择加密备份")
                    val raw=z.bounded(32*1024*1024)
                    checkInput(z.nextEntry==null,"备份格式错误")
                    Vault.gson.fromJson(raw,State::class.java)
                }
                checkInput(data.profiles.distinctBy {it.id}.size==data.profiles.size,"备份含重复订阅")
                data.profiles.forEach {p->
                    checkInput(p.id.isNotBlank() && p.name.isNotBlank() && p.nodes.isNotEmpty() &&
                        p.nodes.distinctBy {it.id}.size==p.nodes.size,"备份内容不完整或节点重复")
                    checkInput(p.url.isEmpty() || isWeb(p.url),"无效备份")
                    p.nodes.forEach {n->
                        val restored=parse(n.config,validate=luma::validate).nodes.single()
                        checkInput(restored.id==n.id && restored.host==n.host && restored.port==n.port && restored.type==n.type,"备份节点不匹配")
                    }
                }
                luma.store.updateData {s->
                    val merged=data.profiles.filter {p->s.profiles.none {it.id==p.id || p.url.isNotBlank() && it.url==p.url}}
                    s.copy(profiles=s.profiles+merged,names=data.names+s.names,favorites=(data.favorites+s.favorites).distinct())
                }
                message("已合并不重复的订阅、收藏和别名")
            } else {
                val data=Vault.gson.toJson(luma.store.data.first()).toByteArray()
                checkInput(data.size<=32*1024*1024,"备份过大")
                ZipOutputStream(contentResolver.openOutputStream(uri),password).use {z->
                    z.putNextEntry(ZipParameters().apply {fileNameInZip="luma.json";isEncryptFiles=true;encryptionMethod=EncryptionMethod.AES})
                    z.write(data);z.closeEntry()
                }
                message("加密备份已保存")
            }
        } catch(e:InputError) {message(e.hint())}
        catch(_:Exception) {message("备份操作失败，请检查密码和文件")} finally {clearPassword()}
    }
}
fun qr(source:LuminanceSource):List<String> =runCatching {
    QRCodeMultiReader().decodeMultiple(BinaryBitmap(HybridBinarizer(source)),mapOf(DecodeHintType.TRY_HARDER to true,DecodeHintType.CHARACTER_SET to "UTF-8"))
        .map {it.text}.distinct()
}.getOrDefault(emptyList())

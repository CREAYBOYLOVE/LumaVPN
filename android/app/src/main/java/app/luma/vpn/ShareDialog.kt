package app.luma.vpn

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.OutputStream

private fun qrBitmap(text:String):Bitmap {
    val matrix=qrMatrix(text)
    val pixels=IntArray(matrix.width*matrix.height){if(matrix[it%matrix.width,it/matrix.width]) -16777216 else -1}
    return Bitmap.createBitmap(pixels,matrix.width,matrix.height,Bitmap.Config.ARGB_8888)
}

@Composable internal fun ShareDialog(a:MainActivity,nodes:List<Node>,close:()->Unit) {
    val batch=nodes.size>1
    var showQr by remember {mutableStateOf(false)}
    var note by remember {mutableStateOf("")}
    var failed by remember {mutableStateOf(false)}
    val link by produceState<String?>(null,nodes) {
        try { value=withContext(Dispatchers.Default) {shareLink(nodes)} }
        catch(_:Exception) {failed=true}
    }
    val bitmap by key(showQr) {
        produceState<Bitmap?>(null) {
            if(!showQr) return@produceState
            val text=link?:return@produceState
            value=withContext(Dispatchers.Default) {runCatching {qrBitmap(text)}.getOrNull()}
            if(value==null) note="二维码生成失败，请改用链接或文件"
        }
    }
    fun save(uri:Uri?,write:(OutputStream)->Unit) {
        if(uri==null) return
        a.task {
            a.contentResolver.openOutputStream(uri,"wt")?.use(write)?:throw InputError("无法写入文件")
            a.message("已保存，请妥善保管")
        }
        close()
    }
    val json=rememberLauncherForActivityResult(CreateDocument("application/json")) {uri->
        save(uri) {out->
            val data=nodesJson(nodes).toByteArray()
            checkInput(data.size<=LIMIT,"配置超过 4 MiB，请分批导出")
            out.write(data)
        }
    }
    val png=rememberLauncherForActivityResult(CreateDocument("image/png")) {uri->
        val image=bitmap?:return@rememberLauncherForActivityResult
        save(uri) {out->checkInput(image.compress(Bitmap.CompressFormat.PNG,100,out),"无法保存二维码")}
    }
    fun attempt(action:()->Unit) {
        try {action()} catch(_:Exception) {note="无法完成操作，请尝试其他分享方式"}
    }
    fun back() {if(showQr) {showQr=false;note=""} else close()}
    Dialog(::back,properties=DialogProperties(securePolicy=SecureFlagPolicy.SecureOn)) {
        Surface(Modifier.widthIn(max=460.dp),shape=round) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                Row(Modifier.fillMaxWidth().suitHeader().padding(start=18.dp,end=6.dp).heightIn(min=58.dp),
                    verticalAlignment=Alignment.CenterVertically) {
                    Text(if(showQr) "节点二维码 · "+nodes.size else "分享节点 · "+nodes.size,
                        color=Color.White,fontWeight=FontWeight.Bold,fontSize=19.sp,modifier=Modifier.weight(1f))
                    Action(Icons.Outlined.Close,"关闭分享",Color.White,close)
                }
                Column(Modifier.padding(horizontal=16.dp,vertical=14.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                    Small("包含节点密码或密钥，请仅交给可信的人。复制或保存后，其他应用可能读取这些信息。",red)
                    if(note.isNotEmpty()) Small(note,red)
                    if(failed) Small("无法生成链接，请尝试导出配置")
                    else if(link==null) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if(showQr) {
                        Small(if(batch) "请用轻连 1.0.12 或以上版本扫码，一次导入全部 "+nodes.size+" 个节点" else "扫码导入节点")
                        bitmap?.let {image->
                            Image(image.asImageBitmap(),"节点二维码",Modifier.fillMaxWidth().aspectRatio(1f))
                            OutlinedButton({attempt {png.launch("Luma-QR.png")}},Modifier.fillMaxWidth()){Text("保存二维码")}
                        }
                        TextButton(::back,Modifier.align(Alignment.End)){Text("返回")}
                    } else {
                        link?.let {text->
                            Small(when {
                                batch->"已合并为一条链接 · 使用轻连 1.0.12 或以上版本导入"
                                text.startsWith(NODE_PREFIX)->"请使用轻连 1.0.11 或以上版本打开，其他客户端请尝试 JSON 文件。"
                                else->"协议链接 · 不含订阅地址"
                            })
                            val bytes=remember(text){text.toByteArray().size}
                            if(bytes<=QR_BYTES) Entry(Icons.Outlined.QrCode,"二维码",
                                if(batch) "一张码导入全部 "+nodes.size+" 个节点" else "扫码导入"){showQr=true;note=""}
                            else Small("内容超过单张二维码容量，请改用链接或 JSON 文件。")
                            if(bytes>128*1024) Small("链接超过系统分享限制，请导出一个 JSON 文件。")
                            else {
                                Entry(Icons.Outlined.ContentCopy,if(batch) "复制合并链接" else "复制链接"){attempt {a.copy(text);close()}}
                                Entry(Icons.Outlined.Share,"系统分享"){attempt {
                                    val send=Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,text)
                                    a.startActivity(Intent.createChooser(send,"分享节点"))
                                }}
                            }
                        }
                        Entry(Icons.Outlined.FileDownload,"导出 JSON 文件","保存所选节点的完整配置"){attempt {json.launch("Luma-Nodes.json")}}
                    }
                }
            }
        }
    }
}

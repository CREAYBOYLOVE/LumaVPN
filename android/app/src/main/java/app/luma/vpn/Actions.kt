package app.luma.vpn

import android.app.*
import android.app.job.*
import android.appwidget.*
import android.content.*
import android.content.pm.*
import android.graphics.drawable.Icon
import android.net.*
import android.os.*
import android.service.quicksettings.TileService
import android.widget.RemoteViews
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

fun shortcuts(c:Context) {
    val manager=c.getSystemService(ShortcutManager::class.java)
    runCatching {
        manager.dynamicShortcuts=listOf(START to "快速连接",STOP to "断开连接","scan" to "扫描二维码","add" to "添加订阅")
            .take(manager.maxShortcutCountPerActivity).map { (key,title)->
                ShortcutInfo.Builder(c,key).setShortLabel(title).setIcon(Icon.createWithResource(c,R.drawable.logo))
                    .setIntent(Intent(c,QuickActivity::class.java).setAction(key)).build()
            }
    }
}
class QuickActivity:Activity() {
    override fun onCreate(b:Bundle?) {
        super.onCreate(b)
        val action=intent.action
        if(action==STOP || action=="toggle" && live.value.active) command(STOP)
        else if(action=="add" || action=="scan" || VpnService.prepare(this)!=null)
            startActivity(Intent(this,MainActivity::class.java).setAction(if(action=="toggle") START else action))
        else if(!live.value.active) command(START)
        finish()
    }
}
fun sync(c:Context) {
    TileService.requestListeningState(c,ComponentName(c,Tile::class.java))
    val manager=AppWidgetManager.getInstance(c)
    val widget=RemoteViews(c.packageName,R.layout.widget)
    widget.setTextViewText(R.id.switcher,"轻连 · "+live.value.phase.title)
    widget.setOnClickPendingIntent(R.id.switcher,PendingIntent.getActivity(c,4,Intent(c,QuickActivity::class.java).setAction("toggle"),PendingIntent.FLAG_IMMUTABLE))
    manager.updateAppWidget(ComponentName(c,Widget::class.java),widget)
}
class Widget:AppWidgetProvider() {
    override fun onUpdate(c:Context,m:AppWidgetManager,ids:IntArray)=sync(c)
}
class Tile:TileService() {
    override fun onStartListening() {
        qsTile?.apply {
            state=if(live.value.active) 2 else 1
            label="轻连"
            if(Build.VERSION.SDK_INT>=29) subtitle=live.value.phase.title
            updateTile()
        }
    }
    override fun onClick() {
        if(live.value.active) command(STOP) else if(VpnService.prepare(this)==null) command(START)
        else {
            val i=Intent(this,QuickActivity::class.java).setAction(START).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if(Build.VERSION.SDK_INT>=34) startActivityAndCollapse(PendingIntent.getActivity(this,5,i,PendingIntent.FLAG_IMMUTABLE))
            else {
                // PendingIntent overload only exists on API 34 and later.
                @Suppress("DEPRECATION","StartActivityAndCollapseDeprecated")
                startActivityAndCollapse(i)
            }
        }
    }
}
class Boot:BroadcastReceiver() {
    override fun onReceive(c:Context,i:Intent) {
        if(i.action!=Intent.ACTION_BOOT_COMPLETED) return
        val work=goAsync()
        c.luma.scope.launch {
            try {
                val s=c.luma.store.data.first()
                if(s.boot && !s.manualStop && s.mode!=2 && s.current()!=null && VpnService.prepare(c)==null) c.command(START)
            } catch(_:Exception) {c.luma.notice.value="无法读取开机连接设置"}
            finally { work.finish() }
        }
    }
}
fun schedule(c:Context,s:State) {
    val jobs=c.getSystemService(JobScheduler::class.java)
    if(s.hours==0 || s.profiles.none {it.url.isNotEmpty() && !it.paused}) {jobs.cancel(37);return}
    val period=3600000L*s.hours
    val type=if(s.wifi) JobInfo.NETWORK_TYPE_UNMETERED else JobInfo.NETWORK_TYPE_ANY
    val previous=jobs.getPendingJob(37)
    if(previous!=null && previous.intervalMillis==period && previous.networkType==type) return
    jobs.schedule(JobInfo.Builder(37,ComponentName(c,RefreshJob::class.java)).setPeriodic(period).setPersisted(true).setRequiredNetworkType(type).build())
}
class RefreshJob:JobService() {
    private var work:Job?=null
    override fun onStartJob(params:JobParameters):Boolean {
        work=luma.scope.launch {
            try {
                val s=luma.store.data.first()
                val cm=getSystemService(ConnectivityManager::class.java)
                if(s.wifi && cm.getNetworkCapabilities(cm.physical())?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)!=true) return@launch
                s.profiles.filter {it.url.isNotEmpty() && !it.paused}.forEach {luma.refresh(it)}
                val next=luma.store.data.first()
                if(next.alert && next.profiles.any { it.warning()!=null }) {
                    val m=getSystemService(NotificationManager::class.java)
                    m.createNotificationChannel(NotificationChannel("updates","订阅提醒",NotificationManager.IMPORTANCE_DEFAULT))
                    m.notify(38,Notification.Builder(this@RefreshJob,"updates").setContentTitle("请检查订阅状态")
                        .setContentText("存在更新失败、即将到期或剩余流量不足的订阅").setSmallIcon(R.drawable.power)
                        .setContentIntent(PendingIntent.getActivity(this@RefreshJob,6,Intent(this@RefreshJob,MainActivity::class.java).setAction("profiles"),PendingIntent.FLAG_IMMUTABLE))
                        .setAutoCancel(true).build())
                }
            } catch(e:CancellationException) {throw e}
            catch(_:Exception) {luma.notice.value="后台更新失败，请打开订阅页检查"}
            finally {if(isActive) jobFinished(params,false)}
        }
        return true
    }
    override fun onStopJob(params:JobParameters):Boolean {work?.cancel();return true}
}
fun Profile.warning()=when {
    error.isNotEmpty()->error
    expired->"已到期"
    expiry!=null && expiry-System.currentTimeMillis()<3*86400000L->"即将到期"
    used!=null && total!=null && total>0 && used>=total*.9->"剩余流量不足 10%"
    else->null
}

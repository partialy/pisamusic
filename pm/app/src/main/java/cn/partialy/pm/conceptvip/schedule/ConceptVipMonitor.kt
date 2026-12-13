package cn.partialy.pm.conceptvip.schedule

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.util.AtomicFile
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.*
import cn.partialy.pm.R
import cn.partialy.pm.activity.ConceptVipActivity
import cn.partialy.pm.conceptvip.ConceptVipService
import cn.partialy.pm.conceptvip.account.ConceptVipAccountStore
import cn.partialy.pm.conceptvip.api.ConceptVipResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.time.ZoneId
import java.util.concurrent.TimeUnit

internal object ConceptVipMonitor {
    private const val DAILY="concept-vip-status-daily"
    private const val STARTUP="concept-vip-status-startup"
    private val mutex=Mutex()
    private val lock=Any()
    private val json=Json{ignoreUnknownKeys=true}
    private var version=0L
    private fun file(c:Context)=AtomicFile(File(c.noBackupFilesDir,"concept-vip-status-monitor.json"))
    private fun read(c:Context):MonitorData=synchronized(lock){
        val f=file(c)
        val raw=try{f.readFully()}catch(e:java.io.FileNotFoundException){
            if(f.baseFile.exists()||File(f.baseFile.path+".bak").exists())throw e
            return@synchronized MonitorData()
        }
        json.decodeFromString<MonitorData>(raw.toString(Charsets.UTF_8)).also{it.validate()}
    }
    private fun save(c:Context,d:MonitorData)=synchronized(lock){
        val f=file(c);val out=f.startWrite()
        try{out.write(json.encodeToString(d).toByteArray(Charsets.UTF_8));f.finishWrite(out)}
        catch(e:Exception){f.failWrite(out);throw e}
    }
    fun view(c:Context)=read(c).let{d->d.copy(records=d.records.map{if(it.state=="checking")it.copy(state="unknown")else it})}
    suspend fun settings(c:Context,s:MonitorSettings)=withContext(Dispatchers.IO){
        s.validate()
        synchronized(lock){
            val available=ConceptVipAccountStore(c).read().filter{!it.dfid.isNullOrBlank()}.map{it.userid}.toSet()
            check(s.accounts.all{it in available}){"请选择已绑定设备的本地账号"}
            version++;save(c,read(c).copy(settings=s))
        }
        schedule(c)
    }
    fun remove(c:Context,uid:String,removeAccount:()->Boolean){
        synchronized(lock){
            val d=read(c);version++
            val remaining=d.settings.accounts.filterNot{it==uid}
            save(c,d.copy(settings=d.settings.copy(accounts=remaining,startup=d.settings.startup&&remaining.isNotEmpty(),daily=d.settings.daily&&remaining.isNotEmpty()),records=d.records.filterNot{it.uid==uid}))
            check(removeAccount()){"账号已变更"}
        }
        schedule(c)
    }
    private fun constraints()=Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
    private fun schedule(c:Context){
        val s=read(c).settings
        val wm=WorkManager.getInstance(c)
        if(s.daily&&s.accounts.isNotEmpty()){
            val req=PeriodicWorkRequestBuilder<ConceptVipMonitorWorker>(15,TimeUnit.MINUTES)
                .setConstraints(constraints()).setInputData(workDataOf("trigger" to "daily")).build()
            wm.enqueueUniquePeriodicWork(DAILY,ExistingPeriodicWorkPolicy.KEEP,req)
        }else wm.cancelUniqueWork(DAILY)
        if(!s.startup||s.accounts.isEmpty())wm.cancelUniqueWork(STARTUP)
    }
    fun startup(c:Context){
        runCatching{
            val ctx=c.applicationContext
            schedule(ctx)
            val s=read(ctx).settings
            if(s.startup&&s.accounts.isNotEmpty()){
                val req=OneTimeWorkRequestBuilder<ConceptVipMonitorWorker>().setConstraints(constraints())
                    .setInputData(workDataOf("trigger" to "startup","expiresAt" to System.currentTimeMillis()+3600000L)).build()
                WorkManager.getInstance(ctx).enqueueUniqueWork(STARTUP,ExistingWorkPolicy.KEEP,req)
            }
        }
    }
    suspend fun run(c:Context,trigger:String):Boolean=withContext(Dispatchers.IO){
        if(!mutex.tryLock())return@withContext false
        try{
            val (initial,epoch)=synchronized(lock){read(c) to version}
            val uids=ConceptVipMonitorPolicy.due(initial,System.currentTimeMillis(),trigger,ZoneId.systemDefault())
            if(uids.isEmpty())return@withContext true
            val service=ConceptVipService(c)
            val available=service.list().filter{it.hasDeviceBinding}.map{it.userid}.toSet()
            var checked=0;var unknown=0
            for(uid in uids){
                val record=synchronized(lock){
                    if(epoch!=version||uid !in available)return@synchronized null
                    val d=read(c);val now=System.currentTimeMillis()
                    if(uid !in ConceptVipMonitorPolicy.due(d,now,trigger,ZoneId.systemDefault()))return@synchronized null
                    MonitorRecord(uid,now,"checking",trigger).also{save(c,ConceptVipMonitorPolicy.put(d,it))}
                }?:continue
                val result=try{
                    when(val snapshot=service.vip(uid)){
                        is ConceptVipResponse.VipSnapshot.Known->record.copy(state="known",active=snapshot.entries.count{it.active})
                        else->record.copy(state="unknown")
                    }
                }catch(e:CancellationException){throw e}
                catch(_:Exception){record.copy(state="error")}
                synchronized(lock){
                    if(epoch==version){
                        val d=read(c)
                        if(uid in d.settings.accounts){save(c,ConceptVipMonitorPolicy.put(d,result));checked++;if(result.state!="known")unknown++}
                    }
                }
            }
            if(synchronized(lock){epoch==version&&checked>0&&read(c).settings.notify})notify(c,checked,unknown)
            true
        }catch(e:CancellationException){throw e}
        catch(_:Exception){true}
        finally{mutex.unlock()}
    }
    private fun notify(c:Context,checked:Int,unknown:Int){
        runCatching{
            val mgr=NotificationManagerCompat.from(c)
            if(!mgr.areNotificationsEnabled())return
            val channel="concept_vip_status"
            if(android.os.Build.VERSION.SDK_INT>=26)c.getSystemService(NotificationManager::class.java)
                .createNotificationChannel(NotificationChannel(channel,"KLAUTO 状态检查",NotificationManager.IMPORTANCE_DEFAULT))
            val pi=PendingIntent.getActivity(c,8612,Intent(c,ConceptVipActivity::class.java),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val n=NotificationCompat.Builder(c,channel).setSmallIcon(R.drawable.ic_pm_icon)
                .setContentTitle("KLAUTO 状态检查").setContentText("已检查 $checked 个账号，$unknown 个状态未确认。此任务不领取会员。")
                .setContentIntent(pi).setAutoCancel(true).build()
            mgr.notify(8612,n)
        }
    }
}
class ConceptVipMonitorWorker(context:Context,params:WorkerParameters):CoroutineWorker(context,params){
    override suspend fun doWork():Result{
        val trigger=inputData.getString("trigger")?:"daily"
        if(trigger=="startup"&&System.currentTimeMillis()>=inputData.getLong("expiresAt",0L))return Result.success()
        return if(ConceptVipMonitor.run(applicationContext,trigger))Result.success()else Result.retry()
    }
}

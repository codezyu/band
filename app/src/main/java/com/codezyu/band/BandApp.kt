package com.codezyu.band

import android.app.Application
import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.codezyu.band.ble.*
import com.codezyu.band.data.HealthStore
import com.codezyu.band.wire.GB
import com.codezyu.band.wire.HuaweiCrypto
import com.codezyu.band.wire.HuaweiStressParser
import com.codezyu.band.wire.PairIdentity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.TimeUnit

class BandApp:Application(){
    val band by lazy { Band(this) }
}

class SyncWorker(ctx:Context,params:WorkerParameters):CoroutineWorker(ctx,params) {
    override suspend fun doWork():Result {
        val band=(applicationContext as BandApp).band
        if(band.state.value.period==0 || !applicationContext.permitted(false)) return Result.success()
        if(band.needsRefresh()) band.sync()
        return Result.success()
    }
}

data class BandState(
    val address:String?=null, val name:String="HUAWEI Band 8",
    val power:Int?=null, val firmware:String?=null, val synced:Long=0,
    val busy:Boolean=false, val connected:Boolean=false, val scanning:Boolean=false,
    val message:String="", val failed:Boolean=false, val found:List<Peripheral> = emptyList(),
    val features:Set<Int> = emptySet(),val find:Boolean=false,
    val controls:Map<Setting,SettingValue> = emptyMap(),
    val alarms:List<AlarmSlot>?=null, val faces:List<Face>?=null,
    val period:Int=2, val onOpen:Boolean=true, val goal:Int=480, val revision:Int=0
){
    fun has(service:Int,cmd:Int)=features.contains(service*256+cmd)
    fun has(key:Setting)=has(key.service,key.command)
}

class Band(private val app:Context){
    private val prefs=app.getSharedPreferences("preferences",Context.MODE_PRIVATE)
    private val pair=app.getSharedPreferences("device",Context.MODE_PRIVATE)
    val store=HealthStore(app)
    private val ble=AndroidBle(app)
    private val lock=Mutex()
    private val current=MutableStateFlow(readState())
    val state=current.asStateFlow()
    private fun readState()=BandState(
        address=pair.getString("address",null), name=pair.getString("name",null) ?: "HUAWEI Band 8",
        power=pair.getInt("power",-1).takeIf { it>=0 }, firmware=pair.getString("firmware",null),
        synced=store.lastSync,features=pair.getStringSet("features",null).orEmpty().map { it.toInt() }.toSet(),
        find=pair.getBoolean("find",false),
        controls=Setting.entries.mapNotNull { key -> pair.getString(key.name,null)?.let { key to SettingValue.parse(it) } }.toMap(),
        period=prefs.getInt("period",2),onOpen=prefs.getBoolean("open",true),goal=prefs.getInt("goal",480)
    )
    private fun report(text:String) {current.update { it.copy(message=text) }}
    fun feedback(text:String,failed:Boolean=false) {
        current.update { it.copy(message=text,failed=failed,revision=it.revision+1,synced=store.lastSync) }
    }
    fun options(period:Int=state.value.period, onOpen:Boolean=state.value.onOpen,goal:Int=state.value.goal) {
        prefs.edit().putInt("period",period).putBoolean("open",onOpen).putInt("goal",goal).apply()
        current.update { it.copy(period=period,onOpen=onOpen,goal=goal) }
        schedule()
    }
    private fun schedule() {
        val work=WorkManager.getInstance(app)
        val s=state.value
        if (s.period==0 || s.address==null) work.cancelUniqueWork("sync")
        else work.enqueueUniquePeriodicWork("sync",ExistingPeriodicWorkPolicy.UPDATE,
            PeriodicWorkRequestBuilder<SyncWorker>(s.period.toLong(),TimeUnit.HOURS)
                .setInitialDelay(s.period.toLong(),TimeUnit.HOURS).build())
    }
    fun needsRefresh()=state.value.let { it.address!=null && !it.busy && System.currentTimeMillis()-it.synced>15*60_000 }

    suspend fun scan(){
        current.update {it.copy(scanning=true,found=emptyList(),message="正在寻找华为手环 8…",failed=false)}
        try{
            ble.discover { d ->
                current.update { s -> s.copy(found=(s.found.filterNot { it.address==d.address }+d).sortedByDescending {it.rssi}) }
            }
            report(if(state.value.found.isEmpty()) "没找到手环。请点亮手环，确认已进入配对界面。" else "选择要配对的手环")
        }catch(e:CancellationException){ report("");throw e }
        catch(e:Exception){feedback(e.message ?: "无法扫描，请检查蓝牙权限",true)}
        finally {current.update {it.copy(scanning=false)}}
    }

    private fun identity(address:String):PairIdentity {
        val client=pair.getString("client",null) ?: "FF:FF:FF:"+GB.hexdump(HuaweiCrypto.generateNonce().copyOf(3)).chunked(2).joinToString(":")
        val androidId=pair.getString("identity",null) ?: GB.hexdump(HuaweiCrypto.generateNonce())
        pair.edit().putString("client",client).putString("identity",androidId).apply()
        return PairIdentity(address,client,androidId,pair.getString("key",null)?.let(GB::hexStringToByteArray))
    }

    private suspend fun perform(chosen:Peripheral?=null, action:suspend Session.()->String) = withContext(Dispatchers.IO) {
        val address=chosen?.address ?: state.value.address ?: return@withContext
        if(!lock.tryLock()) return@withContext
        current.update {it.copy(busy=true,failed=false,message="正在连接手环…",found=emptyList())}
        try {
            val id=identity(address)
            val message=ble.connect(address).use { link ->
                val session=Session(link,id,::report)
                session.pair(chosen!=null && pair.getString("address",null)!=address,android.os.Build.MODEL)
                val token=id.secretKey ?: throw BandError("配对未完成，请在手环上确认")
                pair.edit().putString("address",address).putString("key",GB.hexdump(token))
                    .apply { if(chosen!=null) putString("name",chosen.name) }.commit()
                current.update { it.copy(address=address, name=chosen?.name?:it.name,connected=true) }
                if(chosen!=null) schedule()
                session.identify()
                val features=session.commands.flatMap { (s,commands)->commands.map { s*256+it } }.toSet()
                pair.edit().putStringSet("features",features.map { it.toString() }.toSet())
                    .putInt("power",session.power ?: -1).putString("firmware",session.firmware)
                    .putBoolean("find",session.hasExtension(79)).apply()
                current.update {it.copy(power=session.power,firmware=session.firmware,features=features,find=session.hasExtension(79))}
                session.action()
            }
            feedback(message)
        } catch(e:CancellationException) {
            report("已停止本次连接")
            throw e
        } catch(e:Exception) {
            val text=when {
                e is SecurityException -> "请在系统设置中允许访问附近设备"
                e is IOException && (e is BandError || e.message?.any { it.code>255 }==true) -> e.message!!
                !state.value.connected -> "配对验证失败。请确认设备未被其他应用占用，并在手环端确认连接。"
                else -> "读取失败，${state.value.message}。已保留本地记录。"
            }
            feedback(text,true)
        } finally {
            current.update {it.copy(busy=false,connected=false)}
            lock.unlock()
        }
    }

    suspend fun sync(chosen:Peripheral?=null)=perform(chosen) {
        val missing=fetchHealth(store)
        if(missing.isEmpty()) "同步完成 · 已断开以节省电量" else "部分完成，未读取${missing.joinToString("、")}"
    }
    suspend fun write(key:Setting,v:SettingValue)=perform {
        report("正在设置${key.label}")
        val calibration=store.calibration?.let(HuaweiStressParser::stressDataFromJsonStr)
        setting(key,v,calibration)
        pair.edit().putString(key.name,v.encode()).apply()
        current.update {it.copy(controls=it.controls+(key to v))}
        "已设置${key.label}"
    }
    suspend fun refreshAlarms()=perform {
        val list=alarms()
        current.update {it.copy(alarms=list)}
        "已读取闹钟"
    }
    suspend fun changeAlarm(before:AlarmSlot?,after:AlarmSlot?)=perform {
        val fresh=alarms()
        val id=before?.id ?: (1..5).firstOrNull { n->fresh.none { it.id==n } } ?: throw BandError("手环闹钟已满")
        if(before!=null && before !in fresh) {
            current.update {it.copy(alarms=fresh)}
            throw BandError("手环上的闹钟已变化，已重新读取")
        }
        val next=fresh.filterNot { it.id==id }+listOfNotNull(after?.copy(id=id))
        writeAlarms(next.sortedBy { it.id })
        val confirmed=alarms()
        current.update {it.copy(alarms=confirmed)}
        if(confirmed.none {it.id==id} != (after==null)) "已刷新，请核对手环上的闹钟" else "闹钟已同步"
    }
    suspend fun findBand()=perform {
        report("正在查找手环")
        find(true)
        delay(5000)
        find(false)
        "查找结束"
    }
    suspend fun refreshFaces()=perform {
        val list=faces()
        current.update {it.copy(faces=list)}
        "已读取表盘"
    }
    suspend fun face(face:Face,delete:Boolean)=perform {
        report(if(delete) "正在删除表盘" else "正在切换表盘")
        selectFace(face,delete)
        val list=faces()
        current.update {it.copy(faces=list)}
        val target=list.firstOrNull { it.name==face.name }
        if(if(delete) target==null else target?.current==true) "表盘已更新" else "手环尚未确认，请稍后刷新"
    }
    suspend fun install(uri:android.net.Uri)=perform {
        report("正在检查本地表盘")
        val input=app.contentResolver.openInputStream(uri) ?: throw BandError("无法读取表盘")
        installFace(input.use(::watchfaceBytes))
        val list=faces()
        current.update {it.copy(faces=list)}
        "已安装表盘"
    }
    fun forget(){
        if(current.value.busy) return
        pair.edit().clear().apply()
        store.calibration=null
        current.value=readState()
        schedule()
    }
}

package com.codezyu.band.enco

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import com.codezyu.band.ble.permitted
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.UUID

private val service=UUID.fromString(R4_SERVICE)
internal fun isR4Name(name:String)=Regex("""^(?:OPPO\s*)?Enco\s*R4(?:[-_].+)?$""",RegexOption.IGNORE_CASE)
    .matches(name.trim())

internal data class BudDevice(val label:String,val address:String,val exact:Boolean)
internal data class R4PageState(
    val paired:List<BudDevice> = emptyList(),
    val needsPermission:Boolean=false,
    val connecting:Boolean=false,
    val device:BudDevice?=null,
    val status:R4Status?=null,
    val note:String=""
)

/** This socket is only for earbud controls. The OS audio connection and Band's GATT link are separate. */
@SuppressLint("MissingPermission")
private suspend fun runSocket(device:BluetoothDevice,actions:Channel<EarAction>,notify:(R4Status)->Unit) =
    coroutineScope {
        val socket=device.createRfcommSocketToServiceRecord(service)
        val packets=Channel<OppoPacket>(Channel.UNLIMITED)
        val connected=CompletableDeferred<Unit>()
        val reader=launch(Dispatchers.IO){
            try {
                socket.connect()
                val input=OppoReader(socket.inputStream.buffered())
                connected.complete(Unit)
                while(isActive) packets.send(input.read())
            } catch(e:Exception) {
                connected.completeExceptionally(e)
                packets.close(e)
            }
        }
        try {
            withTimeoutOrNull(12000){connected.await()} ?: throw EarError("连接超时，请确认 R4 已连接手机并打开盒盖")
            val output=socket.outputStream
            R4Session(packets,{packet->output.write(packet.encode());output.flush()},notify).run(actions)
        } finally {
            runCatching {socket.close()}
            reader.cancel()
        }
    }

@SuppressLint("MissingPermission")
internal class R4Connection(private val app:Context,private val scope:CoroutineScope){
    private val current=MutableStateFlow(R4PageState())
    val state=current.asStateFlow()
    private val bluetooth get()=app.getSystemService(BluetoothManager::class.java)?.adapter
    private var worker:Job?=null
    private var actions:Channel<EarAction>?=null

    fun discover(){
        if(!app.permitted(false)){
            current.value=R4PageState(needsPermission=true,note="请允许访问附近设备，读取系统已配对的耳机")
            return
        }
        val adapter=bluetooth
        if(adapter?.isEnabled!=true){
            current.value=R4PageState(note="请先打开手机蓝牙")
            return
        }
        val devices=adapter.bondedDevices.mapNotNull { device->
            val name=device.name.orEmpty()
            val matches=isR4Name(name)
            if(!matches && device.uuids?.any{it.uuid==service}!=true) return@mapNotNull null
            BudDevice(name.ifBlank { "待识别耳机" },device.address,matches)
        }.sortedByDescending {it.exact}
        current.value=R4PageState(paired=devices,note=when{
            devices.isEmpty()->"未找到已配对的 Enco R4"
            else->"选择已连接的耳机，Band 会核对型号"
        })
        devices.singleOrNull { it.exact }?.let(::connect)
    }

    fun connect(device:BudDevice){
        if(worker?.isActive==true) return
        val channel=Channel<EarAction>(1)
        actions=channel
        current.update { it.copy(device=device,connecting=true,status=null,note="正在连接并核对耳机型号…") }
        worker=scope.launch {
            try {
                withContext(Dispatchers.IO){
                    val remote=bluetooth?.getRemoteDevice(device.address) ?: throw EarError("请打开蓝牙")
                    runSocket(remote,channel){ value->
                        if(isActive)current.update {it.copy(status=value,connecting=false,note="")}
                    }
                }
            } catch(e:CancellationException){
                throw e
            } catch(e:Exception){
                val previous=current.value.status
                val detail=when {
                    previous?.ringing==true -> "耳机已断开，未能确认停止响铃。请先确认声音停止再佩戴"
                    e is EarError -> e.message.orEmpty()
                    e is SecurityException -> "请允许 Band 访问附近设备"
                    previous!=null -> "耳机连接已断开，请打开盒盖后重新连接"
                    else -> "无法连接耳机控制通道，请确认已连接 R4 并退出其他耳机管理应用"
                }
                current.update { it.copy(connecting=false,status=null,device=null,note=detail) }
            } finally { channel.close() }
        }
    }

    fun submit(action:EarAction){
        val ready=current.value.status ?: return
        if(ready.busy)return
        val channel=actions ?: return
        current.update { it.copy(status=it.status?.copy(busy=true)) }
        if(channel.trySend(action).isFailure) current.update { it.copy(status=it.status?.copy(busy=false)) }
    }

    fun disconnect(){
        worker?.cancel()
        worker=null
        actions=null
        current.update { it.copy(connecting=false,device=null,status=null,note="已结束耳机控制连接") }
    }
}

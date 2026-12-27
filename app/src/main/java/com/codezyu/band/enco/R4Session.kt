// SPDX-License-Identifier: AGPL-3.0-or-later
package com.codezyu.band.enco

import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException

internal sealed class EarAction {
    data object Refresh:EarAction()
    data class Sound(val preset:Preset):EarAction()
    data class Game(val on:Boolean):EarAction()
    data class Dual(val on:Boolean):EarAction()
    data class Touch(val key:TouchKey,val function:TouchFunction):EarAction()
    data class Find(val on:Boolean):EarAction()
}

internal data class R4Status(
    val batteries:Map<Int,Cell> = emptyMap(),
    val soundId:Int?=null, val game:Boolean?=null, val dual:Boolean?=null,
    val canSwitch:Boolean=false, val canFind:Boolean=false,
    val gestures:List<Binding> = emptyList(),
    val ringing:Boolean=false,val busy:Boolean=true,val message:String="正在读取耳机信息…"
) {
    val preset get()=Preset.entries.find { it.slot==soundId }
    fun binding(key:TouchKey)=gestures.filter {
        if(key.isCall) it.key.copy(side=4)==key else it.key==key
    }.map { it.function }.distinct().singleOrNull()
}

internal class EarError(message:String):IOException(message)

/** Only the session coroutine reads replies or issues commands. Pushes may arrive before an ACK. */
internal class R4Session(
    private val packets:ReceiveChannel<OppoPacket>,
    private val send:(OppoPacket)->Unit,
    private val report:(R4Status)->Unit,
    private val pause:suspend (Long)->Unit={ delay(it) }
){
    var state=R4Status()
        private set
    private var capabilities=byteArrayOf()
    private var gameId=6
    private var seq=0
    private var wear=emptyMap<Int,Int>()
    private var gamePush=0
    private var findRequested=false

    private fun publish(next:R4Status){
        state=next
        report(state)
    }

    private fun has(bit:Int)=((capabilities.getOrNull(bit/8)?.toInt() ?: 0) and (1 shl (bit%8)))!=0
    private fun write(command:Int,data:ByteArray):Int {
        seq=seq%0xbf+1
        send(OppoPacket(command,seq,data))
        return seq
    }

    private fun updateSwitches(values:Map<Int,Int>,push:Boolean){
        fun switch(id:Int):Boolean?=when(values[id]){ 1->true;0->false;else->null }
        if(push && values.containsKey(gameId))gamePush++
        publish(state.copy(game=switch(gameId) ?: state.game,dual=switch(0x11) ?: state.dual))
    }

    private fun incoming(packet:OppoPacket) {
        val data=packet.data
        fun reply(body:ByteArray)=send(OppoPacket(packet.command or 0x8000,packet.sequence,body))
        when(packet.command){
            0x0500 -> {
                val seconds=(System.currentTimeMillis()/1000).toInt()
                reply(bytes(0,seconds,seconds ushr 8,seconds ushr 16,seconds ushr 24))
            }
            0x050c -> reply(bytes(0,1,0))
            0x051c -> reply(bytes(0,0,0))
            0x051d -> reply(bytes(1))
            0x0204 -> if(data.isNotEmpty()) when(data.u(0)){
                1 -> data.pairs(1)?.let {publish(state.copy(batteries=it.cells()))}
                2 -> data.pairs(1)?.let {wear=it}
                5 -> if(data.size>=2) updateSwitches(mapOf(gameId to data.u(1)),true)
                0xf2 -> reply(bytes(0,0xf2))
            }
            0x0503 -> data.pairs(0)?.let {updateSwitches(it,true)}
            0x0504 -> if(data.isNotEmpty()) publish(state.copy(soundId=data.u(0)))
        }
    }

    private suspend fun ask(command:Int,body:ByteArray=byteArrayOf(),timeout:Long=1900):ByteArray?{
        val expected=write(command,body)
        return withTimeoutOrNull(timeout) {
            var packet=packets.receive()
            while(packet.command!=(command or 0x8000) || packet.sequence!=expected) {
                incoming(packet)
                packet=packets.receive()
            }
            packet.data
        }
    }
    private fun ByteArray?.ok()=this!=null && isNotEmpty() && u(0)==0

    private suspend fun subscribe(){
        val events=ask(0x0200,timeout=1200) ?: return
        if(!events.ok() || events.size<2)return
        val codes=events.drop(2).take(events.u(1)).filter { it.toInt() in listOf(1,2,5) }
        if(codes.isEmpty())return
        if(has(22)) write(0x0205,bytes(codes.size)+codes.toByteArray())
        else for(code in codes){write(0x0201,byteArrayOf(code));pause(120)}
    }

    private suspend fun readWear(){
        if(!has(4))return
        val data=ask(0x0109,timeout=1200) ?: return
        data.pairs(if(data.ok())1 else 0)?.let {wear=it}
    }

    private suspend fun switches():Map<Int,Int>? {
        val ids=if(has(49)) bytes(5,0x11,6,0x1b,0x28) else bytes(5,0x11,6,0x1b)
        val data=ask(0x010d,bytes(ids.size)+ids)
        if(!data.ok())return null
        return data?.pairs(1)
    }

    private suspend fun sound():Int? {
        val data=ask(0x010f) ?: return null
        if(!data.ok() || data.size<2)return null
        val id=data.u(1)
        publish(state.copy(soundId=id))
        return id
    }
    private suspend fun bindings():List<Binding>? {
        val table=ask(0x0108)?.keyTable() ?: return null
        publish(state.copy(gestures=table))
        return table
    }

    private suspend fun refresh(){
        val battery=ask(0x0106)
        if(battery.ok())battery?.pairs(1)?.let { publish(state.copy(batteries=it.cells())) }
        pause(180)
        switches()?.let {
            gameId=if(has(49) && it.containsKey(0x28))0x28 else 6
            updateSwitches(it,false)
        }
        if(has(10)){pause(180);sound()}
        if(has(3)){pause(180);bindings()}
    }

    internal suspend fun start(){
        pause(300)
        val hello=ask(0x0100,timeout=4500)
        if(hello==null || !hello.ok()) throw EarError("耳机握手失败，请确认 R4 已连接手机")
        capabilities=hello.copyOfRange(1,hello.size)
        pause(180)
        val id=ask(0x0103,timeout=3600)
        if(id==null || !id.ok() || id.size<4)throw EarError("耳机未返回产品型号，请重新连接")
        if((id.le16(1) or (id.u(3) shl 16))!=R4_PRODUCT)throw EarError("未识别为 OPPO Enco R4")
        publish(state.copy(canSwitch=has(7),canFind=has(5)))
        pause(180)
        subscribe()
        pause(180)
        refresh()
        publish(state.copy(busy=false,message=""))
    }

    private suspend fun changeSwitch(id:Int,on:Boolean):Boolean{
        if(!state.canSwitch || (if(id==0x11)state.dual else state.game)==null)return false
        val value=if(on)1 else 0
        val priorPush=gamePush
        val reply=ask(0x0403,bytes(id,value))
        if(reply.ok() && id==0x11 && has(27))write(0x0413,bytes(8,0,1-value))
        pause(if(id==0x11)400 else 1200)
        val readback=switches().orEmpty()
        // Game mode may report its new value by event before the status read catches up.
        if(id==gameId && priorPush!=gamePush && state.game==on)return true
        updateSwitches(readback,false)
        return readback[id]==value
    }

    private suspend fun changeGesture(action:EarAction.Touch):Boolean{
        val key=action.key
        val table=bindings() ?: return false
        if(key !in state.touchKeys || action.function !in key.options)return false
        ask(0x0401,table.change(key,action.function))
        pause(600)
        return bindings()!=null && state.binding(key)==action.function.code
    }

    private suspend fun find(on:Boolean):String {
        if(!state.canFind)return "耳机未报告查找功能"
        if(on){
            readWear()
            if(wear.any{(side,value)->side in 1..2 && (value and 2)!=0}) return "检测到耳机仍在佩戴，请先取下"
            findRequested=true
            publish(state.copy(ringing=true,message="正在请求双耳响铃…"))
        }
        val ack=ask(0x0400,bytes(if(on)1 else 0))
        if(ack.ok())findRequested=on
        publish(state.copy(ringing=findRequested))
        return when {
            !ack.ok() -> "耳机未确认，请点停止响铃并核实"
            on -> "已发送双耳响铃指令"
            else -> "耳机已确认停止响铃"
        }
    }

    internal suspend fun execute(action:EarAction){
        publish(state.copy(busy=true,message=""))
        val message=when(action){
            EarAction.Refresh -> {refresh();""}
            is EarAction.Find -> find(action.on)
            else -> {
                val confirmed=when(action){
                    is EarAction.Game -> changeSwitch(gameId,action.on)
                    is EarAction.Dual -> changeSwitch(0x11,action.on)
                    is EarAction.Sound -> if(has(10) && state.soundId!=null){
                        ask(0x0406,bytes(action.preset.slot));pause(400)
                        sound()==action.preset.slot
                    }else false
                    is EarAction.Touch -> changeGesture(action)
                    else -> false
                }
                if(confirmed) "耳机已确认设置" else "耳机未确认设置，请刷新后核对"
            }
        }
        publish(state.copy(busy=false,message=message))
    }

    suspend fun run(actions:ReceiveChannel<EarAction>){
        try {
            start()
            while(currentCoroutineContext().isActive) {
                select<Unit> {
                    packets.onReceive { incoming(it) }
                    actions.onReceive { execute(it) }
                }
            }
        } finally {
            if(findRequested) runCatching { write(0x0400,bytes(0)) }
        }
    }
}

internal val R4Status.touchKeys:List<TouchKey> get()=gestures.map{ row->
    if(row.key.isCall)row.key.copy(side=4) else row.key
}.distinct().filter { it.options.isNotEmpty() }

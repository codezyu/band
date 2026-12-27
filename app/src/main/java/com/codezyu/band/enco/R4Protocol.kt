// SPDX-License-Identifier: AGPL-3.0-or-later
// OPPO Enco R4 (06AC50). Wire references and model data sources are listed in NOTICE.md.
package com.codezyu.band.enco

import com.codezyu.band.enco.TouchFunction.*
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream

internal const val R4_PRODUCT=0x06ac50
internal const val R4_SERVICE="0000079a-d102-11e1-9b23-00025b00a5a5"

internal fun ByteArray.u(index:Int)=this[index].toInt() and 0xff
internal fun ByteArray.le16(index:Int)=u(index) or (u(index+1) shl 8)
internal fun bytes(vararg values:Int)=ByteArray(values.size){values[it].toByte()}

internal data class OppoPacket(val command:Int,val sequence:Int,val data:ByteArray) {
    fun encode():ByteArray {
        val out=ByteArrayOutputStream()
        out.write(0xaa)
        var length=data.size+7
        do {
            val next=length ushr 7
            out.write((length and 127) or if(next==0) 0 else 128)
            length=next
        }while(length!=0)
        out.write(bytes(0,0,command,command ushr 8,sequence,data.size,data.size ushr 8))
        out.write(data)
        return out.toByteArray()
    }
}

/** RFCOMM is a stream. A read can contain a partial frame or several whole ones. */
internal class OppoReader(private val input:InputStream) {
    private fun nextByte():Int=input.read().also { if(it<0) throw EOFException() }

    private fun part():ByteArray {
        while(nextByte()!=0xaa) { /* wait for a frame boundary */ }
        var length=0
        for(shift in 0..14 step 7){
            val byte=nextByte()
            length=length or ((byte and 127) shl shift)
            if(byte and 128==0){
                if(length !in 2..4096) throw IOException("耳机返回的报文长度无效")
                val body=ByteArray(length)
                var offset=0
                while(offset<length){
                    val read=input.read(body,offset,length-offset)
                    if(read<0) throw EOFException()
                    offset+=read
                }
                return body
            }
        }
        throw IOException("耳机报文长度无效")
    }

    fun read():OppoPacket {
        val message=ByteArrayOutputStream()
        var index=0
        while(true){
            val part=part()
            val slice=part.u(0) and 7
            if(slice==0){
                message.write(part,2,part.size-2)
                break
            }
            if(part.size<4 || slice !in 1..3 || (slice==1)!=(index==0) || part.u(2)!=index++)
                throw IOException("耳机数据分片不连续")
            message.write(part,3,part.size-3)
            if(slice==3)break
        }
        val body=message.toByteArray()
        if(body.size<5) throw IOException("耳机报文不完整")
        val command=body.le16(0)
        val end=if(command==0x8100) body.size else 5+body.le16(3)
        if(end>body.size) throw IOException("耳机数据不完整")
        return OppoPacket(command,body.u(2),body.copyOfRange(5,end))
    }
}

internal data class Cell(val percent:Int,val charging:Boolean)
internal enum class Preset(val slot:Int,val label:String) {
    ORIGINAL(0,"纯粹原音"), BASS(2,"脉冲低音"), VOCALS(1,"清晰人声")
}

internal enum class TouchFunction(val code:Int,val label:String){
    OFF(0,"无操作"),PLAY(1,"播放 / 暂停"),ASSISTANT(3,"语音助手"),
    PREVIOUS(5,"上一首"),NEXT(6,"下一首"),LOUDER(11,"音量加"),QUIETER(12,"音量减"),
    GAME(17,"游戏模式"),DECLINE(28,"拒接电话"),ANSWER(29,"接听 / 挂断")
}

internal data class TouchKey(val side:Int,val button:Int,val action:Int){
    val isCall get()=button==6
    val label get()=when(action){
        1->"单击"
        2->"双击"
        3->"三击"
        6->if(isCall)"长按" else "长按不放"
        else->""
    }
    // R4 option masks 516, 8805, 8801 and 536. Call actions 29 and 31 use button group 6.
    val options:List<TouchFunction> get()=when {
        isCall && action==2 -> listOf(OFF,ANSWER)
        isCall && action==6 -> listOf(OFF,DECLINE)
        button!=1 || side !in 1..2 -> emptyList()
        action==1 -> listOf(OFF,PLAY)
        action==2 -> listOf(OFF,PLAY,PREVIOUS,NEXT,ASSISTANT,GAME)
        action==3 -> listOf(OFF,PREVIOUS,NEXT,ASSISTANT,GAME)
        action==6 -> listOf(OFF,LOUDER,QUIETER)
        else -> emptyList()
    }
}

internal data class Binding(val key:TouchKey,val function:Int)
internal fun ByteArray.keyTable():List<Binding>? {
    if(size<2 || u(0)!=0 || u(1)==0 || size<2+4*u(1))return null
    return List(u(1)){i->
        val p=2+i*4
        Binding(TouchKey(u(p),u(p+1),u(p+2)),u(p+3))
    }
}

internal fun List<Binding>.change(key:TouchKey,choice:TouchFunction):ByteArray {
    require(choice in key.options && any { it.key==key || (key.isCall && it.key.copy(side=4)==key) })
    if(key.isCall) return bytes(1,4,6,key.action,choice.code)
    // Each normal edit carries the complete table, including unrecognized rows.
    val body=ByteArrayOutputStream()
    body.write(size)
    for(binding in this){
        val k=binding.key
        body.write(bytes(k.side,k.button,k.action,if(k==key)choice.code else binding.function))
    }
    return body.toByteArray()
}

internal fun ByteArray.pairs(start:Int):Map<Int,Int>? {
    if(size<=start || u(start)==0 || size<start+1+u(start)*2)return null
    return buildMap {
        repeat(this@pairs.u(start)) { i->
            val p=start+1+i*2
            put(this@pairs.u(p),this@pairs.u(p+1))
        }
    }
}

internal fun Map<Int,Int>.cells():Map<Int,Cell> = buildMap {
    for((side,raw) in this@cells){
        val level=raw and 127
        if(side in 1..3 && level in 1..100) put(side,Cell(level,raw and 128!=0))
    }
}

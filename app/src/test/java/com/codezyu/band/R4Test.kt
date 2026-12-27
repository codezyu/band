package com.codezyu.band

import com.codezyu.band.enco.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException

class R4Test {
    @Test fun namesAndWireFormat(){
        assertTrue(isR4Name("OPPO Enco R4"))
        assertTrue(isR4Name("Enco R4"))
        assertFalse(isR4Name("OPPO Enco R4 Pro"))
        assertFalse(isR4Name("OPPO Enco R40"))
        val hello=OppoPacket(0x0100,1,byteArrayOf()).encode()
        assertArrayEquals(bytes(0xaa,7,0,0,0,1,1,0,0),hello)
        val long=OppoPacket(0x8108,5,ByteArray(200){it.toByte()})
        val encoded=long.encode()
        assertEquals(0xcf,encoded.u(1))
        assertEquals(1,encoded.u(2))
        val stream=object:ByteArrayInputStream(bytes(2,3)+hello+encoded) {
            override fun read(b:ByteArray,off:Int,len:Int)=super.read(b,off,minOf(2,len))
        }
        val reader=OppoReader(stream)
        assertEquals(0x0100,reader.read().command)
        assertArrayEquals(long.data,reader.read().data)
    }
    @Test fun slicesAndPushes(){
        val slices=bytes(0xaa,7,1,0,0,6,0x81,0xf0,4,0xaa,5,2,0,1,0,0,0xaa,6,3,0,2,1,1,62)
        val push=bytes(0xaa,9,8,0,4,2,0xff,2,0,5,1)
        val reader=OppoReader((slices+push).inputStream())
        val battery=reader.read()
        assertEquals(0x8106,battery.command)
        assertEquals(240,battery.sequence)
        assertArrayEquals(bytes(0,1,1,62),battery.data)
        val event=reader.read()
        assertEquals(0x0204,event.command)
        assertArrayEquals(bytes(5,1),event.data)
        assertThrows(IOException::class.java){ OppoReader(slices.copyOf(12).inputStream()).read() }
    }
    @Test fun chargingAndMissingValues(){
        val data=bytes(0,3,1,0x80+72,2,64,3,0xff).pairs(1)!!.cells()
        assertEquals(Cell(72,true),data[1])
        assertEquals(Cell(64,false),data[2])
        assertNull(data[3])
        assertTrue(bytes(1,3,0).pairs(0)!!.cells().isEmpty())
        assertNull(bytes(2,1,85).pairs(0))
        assertNull(bytes(0,2,1,1,2,6).keyTable())
    }
    @Test fun r4GesturesMatchTheModelTable(){
        fun options(action:Int)=TouchKey(1,1,action).options.map {it.code}
        assertEquals(listOf(0,1),options(1))
        assertEquals(listOf(0,1,5,6,3,17),options(2))
        assertEquals(listOf(0,5,6,3,17),options(3))
        assertEquals(listOf(0,11,12),options(6))
        assertTrue(options(4).isEmpty())
        assertEquals(listOf(0,29),TouchKey(4,6,2).options.map{it.code})
        assertEquals(listOf(0,28),TouchKey(4,6,6).options.map{it.code})
    }

    private class Peer {
        val received=Channel<OppoPacket>(Channel.UNLIMITED)
        val sent=mutableListOf<OppoPacket>()
        var id=bytes(0,0x50,0xac,6)
        var features=bytes(0,0xba,4,0x40,8)
        var game=0
        var dual=0
        var mode=0
        var wear=1
        var rejectChanges=false
        var eventOnly=false
        var table=bytes(5,1,1,2,5,2,1,2,6,1,6,2,0,2,6,2,0,2,2,5,7)
        val session=R4Session(received,::respond,{},{})
        fun push(command:Int,data:ByteArray){received.trySend(OppoPacket(command,0xff,data))}
        fun respond(frame:OppoPacket) {
            sent+=frame
            val d=frame.data
            val response=when(frame.command){
                0x0100->features
                0x0103->id
                0x0200->bytes(0,3,1,2,5)
                0x0106->bytes(0,3,1,65,2,89,3,0x80+57)
                0x0109->bytes(0,2,1,wear,2,1)
                0x010d->bytes(0,3,5,0,0x11,dual,6,game)
                0x010f->bytes(0,mode)
                0x0108->bytes(0)+table
                0x0406->{
                    if(!rejectChanges)mode=d.u(0)
                    bytes(0)
                }
                0x0403->{
                    if(!rejectChanges)when(d.u(0)){
                        6->if(eventOnly) push(0x0204,bytes(5,d.u(1))) else game=d.u(1)
                        0x11->dual=d.u(1)
                    }
                    bytes(0)
                }
                0x0401->{
                    if(d.u(0)==1 && d.u(1)==4){table[12]=d[4];table[16]=d[4]}
                    else table=d
                    bytes(0)
                }
                else->bytes(0)
            }
            received.trySend(OppoPacket(0x8000 or frame.command,frame.sequence,response))
        }
    }

    @Test fun wrongProductStopsBeforeControl(){
        val peer=Peer()
        peer.id=bytes(0,1,2,3)
        assertThrows(EarError::class.java){runBlocking { peer.session.start() }}
        assertEquals(listOf(0x0100,0x0103),peer.sent.map{it.command})
    }
    @Test fun negotiationAndVerifiedWrites()=runBlocking {
        val peer=Peer()
        val link=peer.session
        link.start()
        assertEquals(Cell(57,true),link.state.batteries[3])
        assertFalse(link.state.game!!)
        assertTrue(peer.sent.none{it.command in 0x0400..0x04ff})
        assertArrayEquals(bytes(4,5,17,6,27),peer.sent.first{it.command==0x010d}.data)
        link.execute(EarAction.Sound(Preset.BASS))
        assertEquals(2,peer.mode)
        assertEquals(Preset.BASS,link.state.preset)
        link.execute(EarAction.Dual(true))
        assertTrue(link.state.dual!!)
        assertArrayEquals(bytes(8,0,0),peer.sent.first{it.command==0x0413}.data)
        link.execute(EarAction.Game(true))
        assertTrue(link.state.game!!)
        peer.rejectChanges=true
        link.execute(EarAction.Sound(Preset.VOCALS))
        assertEquals(Preset.BASS,link.state.preset)
        assertTrue(link.state.message.contains("未确认"))
        link.execute(EarAction.Dual(false))
        assertTrue(link.state.dual!!)
        assertTrue(link.state.message.contains("未确认"))
    }
    @Test fun aPushCanPrecedeAnAck()=runBlocking {
        val peer=Peer()
        peer.eventOnly=true
        peer.session.start()
        peer.push(0x0204,bytes(1,2,1,30,2,40))
        peer.push(0x0500,bytes(0,0,0,0))
        peer.session.execute(EarAction.Game(true))
        assertTrue(peer.session.state.game!!)
        assertEquals(Cell(30,false),peer.session.state.batteries[1])
        assertNull(peer.session.state.batteries[3])
        assertTrue(peer.sent.any {it.command==0x8500 && it.sequence==0xff})
    }
    @Test fun touchUpdatesPreserveOtherBindingsAndConfirmBothCallRows()=runBlocking {
        val peer=Peer()
        val link=peer.session
        link.start()
        val before=peer.table.copyOf()
        link.execute(EarAction.Touch(TouchKey(1,1,2),TouchFunction.GAME))
        assertArrayEquals(before.apply{this[4]=17},peer.table)
        link.execute(EarAction.Touch(TouchKey(4,6,2),TouchFunction.ANSWER))
        assertArrayEquals(bytes(1,4,6,2,29),peer.sent.last{it.command==0x0401}.data)
        assertEquals(29,link.state.binding(TouchKey(4,6,2)))
    }
    @Test fun capabilityMaskAndWearStateGateRinging()=runBlocking {
        val peer=Peer()
        peer.features=bytes(0,0)
        peer.session.start()
        peer.session.execute(EarAction.Find(true))
        peer.session.execute(EarAction.Game(true))
        assertTrue(peer.sent.none{it.command in 0x400..0x4ff})
        val wear=Peer()
        wear.wear=3
        wear.session.start()
        wear.session.execute(EarAction.Find(true))
        assertTrue(wear.sent.none{it.command==0x0400})
        wear.wear=1
        wear.session.execute(EarAction.Find(true))
        assertTrue(wear.session.state.ringing)
        wear.session.execute(EarAction.Find(false))
        assertFalse(wear.session.state.ringing)
        assertEquals(listOf(1,0),wear.sent.filter{it.command==0x0400}.map{it.data.u(0)})
    }
    @Test fun leavingWhileRingingSendsStop()=runBlocking {
        withTimeout(3000) {
            val peer=Peer()
            val actions=Channel<EarAction>(1)
            val job=launch {peer.session.run(actions)}
            actions.send(EarAction.Find(true))
            while(!peer.session.state.ringing)yield()
            job.cancelAndJoin()
            assertEquals(listOf(1,0),peer.sent.filter{it.command==0x0400}.map{it.data.u(0)})
        }
    }
}

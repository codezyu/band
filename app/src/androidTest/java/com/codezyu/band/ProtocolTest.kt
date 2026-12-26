package com.codezyu.band

import android.content.Context
import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.codezyu.band.ble.*
import com.codezyu.band.data.*
import com.codezyu.band.wire.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.time.LocalDate

/** Replay the post-pairing exchange, including encrypted replies split at ATT boundaries.
 * Test fixtures stay in the instrumentation package and a private temporary database.
 */
@RunWith(AndroidJUnit4::class)
class ProtocolTest {
    private val day = LocalDate.now().minusDays(1)
    private val epoch = day.start().toInt()
    private val identity=PairIdentity("00:00:00:00:00:01","FF:FF:FF:AA:BB:CC","fixture",null)
    private val data=ArrayDeque<ByteArray>()
    private val sent=mutableListOf<Pair<Int,Int>>()
    private val peripheral=HuaweiPacket.ParamsProvider().apply {
        secretKey=ByteArray(16) { it.toByte() }
        sliceSize=60
    }
    private val link=object:BandLink{
        override suspend fun send(bytes:ByteArray,maxBlock:Int) {
            // All expected requests fit a single Huawei frame at the client's negotiated slice size.
            assertEquals(0,bytes[3].toInt())
            sent.add(bytes[4].toInt() to bytes[5].toInt())
        }
        override suspend fun read():ByteArray=data.removeFirst()
        override fun close()=Unit
    }
    private fun reply(service:Int,command:Int,tlv:HuaweiTLV) {
        val packet=HuaweiPacket(peripheral).apply{
            serviceId=service.toByte()
            commandId=command.toByte()
            setTlv(tlv)
        }
        for (piece in packet.serialize()) {
            for(i in piece.indices step 20) data.add(piece.copyOfRange(i,minOf(i+20,piece.size)))
        }
    }
    private fun page(command:Int,content:HuaweiTLV) = reply(7,command,HuaweiTLV().put(0x81,content))
    private fun oneSync() {
        reply(1,7,HuaweiTLV().put(7,"test").put(10,"HUAWEI Band 8"))
        reply(1,5,HuaweiTLV().put(1,epoch))
        reply(1,8,HuaweiTLV().put(1,81.toByte()))
        val services=DeviceConfig.SupportedServices.knownSupportedServices
        reply(1,2,HuaweiTLV().put(2,ByteArray(services.size) { if(services[it].toInt()==7) 1 else 0 }))
        val cmds=HuaweiTLV()
        for(service in listOf(1,7)){
            val flags=DeviceConfig.SupportedCommands.commandsPerService.getValue(service)
            cmds.put(2,service.toByte()).put(4,ByteArray(flags.size){ if(service==7 && flags[it].toInt()==3) 1 else 0 })
        }
        reply(1,3,HuaweiTLV().put(0x81,cmds))
        page(10,HuaweiTLV().put(2,1.toShort()))
        page(11,HuaweiTLV().put(2,0.toShort()).put(3,epoch)
            .put(0x84,HuaweiTLV().put(5,1.toByte()).put(6,byteArrayOf(0xC2.toByte(),3,0,42,71,98,57))))
        page(12,HuaweiTLV().put(2,1.toShort()))
        page(13,HuaweiTLV().put(2,0.toShort())
            .put(0x83,HuaweiTLV().put(4,6.toByte()).put(5,ByteBuffer.allocate(6).putInt(epoch-3600).putShort(120).array()))
            .put(0x83,HuaweiTLV().put(4,7.toByte()).put(5,ByteBuffer.allocate(6).putInt(epoch+3600).putShort(40).array())))
        reply(7,3,HuaweiTLV().put(0x81,HuaweiTLV().put(0x83,HuaweiTLV().put(5,75))))
    }
    @Test fun capturedFlowToSqlite() = runBlocking {
        val ctx=object:ContextWrapper(InstrumentationRegistry.getInstrumentation().targetContext){
            override fun getNoBackupFilesDir()=File(cacheDir,"band-test").apply { mkdirs() }
            override fun getSharedPreferences(name:String,mode:Int)=baseContext.getSharedPreferences("test-$name",mode)
        }
        val store=HealthStore(ctx)
        val session=Session(link,identity){}
        identity.params.secretKey=peripheral.secretKey
        repeat(2) {
            oneSync()
            session.identify()
            assertEquals("test",session.firmware)
            assertEquals(81,session.power)
            assertTrue(session.supports(7,3))
            assertTrue(session.fetchHealth(store).isEmpty())
            assertTrue(data.isEmpty())
            assertEquals(listOf(1 to 7,1 to 5,1 to 8,1 to 2,1 to 3,7 to 10,7 to 11,7 to 12,7 to 13,7 to 3), sent.takeLast(10))
        }
        val health=store.load(day,2)
        assertEquals(160L,health.mainSleep?.exactMinutes)
        // The timestamped page belongs to yesterday. FitnessTotals is a snapshot of today.
        assertEquals(42,health.day.metrics["steps"])
        val today=store.load(localDay(store.lastSync/1000),1)
        assertEquals(75,today.day.metrics["steps"])
        assertNull(today.day.metrics["spo2"])
        assertNull(today.day.metrics["energy"])
        assertNull(today.day.metrics["distance"])
        assertEquals(98,health.day.metrics["spo2"])
        assertEquals(71,health.day.metrics["hr"])
        assertEquals(57,health.day.metrics["rest"])
        assertEquals(1,health.series("steps").size)
    }
}

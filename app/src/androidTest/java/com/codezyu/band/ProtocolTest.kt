package com.codezyu.band

import android.content.Context
import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.codezyu.band.ble.*
import com.codezyu.band.data.*
import com.codezyu.band.transfer.trustedDayplan
import com.codezyu.band.transfer.writeDayplanTransfer
import com.codezyu.band.wire.*
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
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
    private val ctx=object:ContextWrapper(InstrumentationRegistry.getInstrumentation().targetContext){
        override fun getNoBackupFilesDir()=File(cacheDir,"band-test").apply { mkdirs() }
        override fun getSharedPreferences(name:String,mode:Int)=baseContext.getSharedPreferences("test-$name",mode)
    }
    private val store=HealthStore(ctx)
    private var onRequest:(Int,Int)->Unit={_,_->}
    @After fun cleanup(){
        File(ctx.noBackupFilesDir,"band.db").delete()
        ctx.getSharedPreferences("history",Context.MODE_PRIVATE).edit().clear().commit()
    }
    private val peripheral=HuaweiPacket.ParamsProvider().apply {
        secretKey=ByteArray(16) { it.toByte() }
        sliceSize=60
    }
    private val link=object:BandLink{
        override suspend fun send(bytes:ByteArray,maxBlock:Int) {
            // All expected requests fit a single Huawei frame at the client's negotiated slice size.
            assertEquals(0,bytes[3].toInt())
            sent.add(bytes[4].toInt() to bytes[5].toInt())
            onRequest(bytes[4].toInt(),bytes[5].toInt())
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
        reply(7,3,HuaweiTLV().put(0x81,HuaweiTLV().put(0x83,HuaweiTLV().put(5,75))))
        page(12,HuaweiTLV().put(2,1.toShort()))
        page(13,HuaweiTLV().put(2,0.toShort())
            .put(0x83,HuaweiTLV().put(4,6.toByte()).put(5,ByteBuffer.allocate(6).putInt(epoch-3600).putShort(120).array()))
            .put(0x83,HuaweiTLV().put(4,7.toByte()).put(5,ByteBuffer.allocate(6).putInt(epoch+3600).putShort(40).array())))
    }
    @Test fun capturedFlowToSqlite() = runBlocking {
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
            assertEquals(listOf(1 to 7,1 to 5,1 to 8,1 to 2,1 to 3,7 to 10,7 to 11,7 to 3,7 to 12,7 to 13), sent.takeLast(10))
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

    private fun activityPage(index:Int,start:Int,steps:Int,cal:Int){
        val row=ByteBuffer.allocate(5).put(6).putShort(steps.toShort()).putShort(cal.toShort()).array()
        page(11,HuaweiTLV().put(2,index.toShort()).put(3,start)
            .put(0x84,HuaweiTLV().put(5,0.toByte()).put(6,row)))
    }

    @Test fun unadvertisedCounterAndMinutesBecomeVisibleTogether() = runBlocking {
        identity.params.secretKey=peripheral.secretKey
        val session=Session(link,identity){}
        val today=LocalDate.now()
        val start=today.start().toInt()
        assertFalse(session.supports(7,3))
        store.ingest(JSONObject("""{"points":[[$start,"steps",9],[$start,"energy",1400]]}"""))
        ctx.getSharedPreferences("history",Context.MODE_PRIVATE).edit().putLong("activityCheck",start*1000L).apply()
        assertEquals(0L,store.lastActivityCheck)
        onRequest={_,cmd->
            if(cmd==3 || cmd==12) {
                val previous=store.load(today,1).day.metrics
                assertEquals(9,previous["steps"])
                assertEquals(1,previous["energy"])
            }
        }
        page(10,HuaweiTLV().put(2,5.toShort()))
        // An incomplete walking history and a total of 123,456 cal.
        for(i in 0 until 5) activityPage(i,start+i*60,50,if(i==0) 23456 else 25000)
        page(3,HuaweiTLV().put(0x83,HuaweiTLV().put(5,4567).put(6,123.toShort())))
        page(12,HuaweiTLV().put(2,0.toShort()))
        assertTrue(session.fetchHealth(store).isEmpty())
        assertTrue(data.isEmpty())
        val snap=store.load(today,1)
        assertEquals(250,snap.series("steps").sumOf { it.value })
        assertEquals(123456,snap.series("energy").sumOf { it.value })
        val row=snap.dailySummary(today,store.lastSync)
        assertEquals(4567L,row["steps"])
        assertEquals(123L,row["active_energy_kcal"])
        assertTrue(store.lastActivityCheck>0)
        assertTrue(store.lastSync>=store.lastActivityCheck)
    }

    @Test fun brokenPageDoesNotPublishPartialActivityOrAdvanceCheckpoint() = runBlocking {
        identity.params.secretKey=peripheral.secretKey
        val session=Session(link,identity){}
        page(10,HuaweiTLV().put(2,2.toShort()))
        activityPage(0,epoch,250,3456)
        activityPage(2,epoch+60,1,300)
        reply(7,3,HuaweiTLV().put(0x7f,0x000186a4))
        page(12,HuaweiTLV().put(2,0.toShort()))
        assertEquals(listOf("活动与心率","今日汇总"),session.fetchHealth(store))
        assertTrue(store.load(day,1).points.isEmpty())
        assertEquals(0L,store.lastActivityCheck)
        assertEquals(0L,store.lastSync)
    }

    @Test fun rejectedTotalsStillUseTheCompletedMinuteStream() = runBlocking {
        identity.params.secretKey=peripheral.secretKey
        val session=Session(link,identity){}
        page(10,HuaweiTLV().put(2,1.toShort()))
        activityPage(0,epoch,250,3456)
        reply(7,3,HuaweiTLV().put(0x7f,0x000186a4))
        page(12,HuaweiTLV().put(2,0.toShort()))
        assertEquals(listOf("今日汇总"),session.fetchHealth(store))
        val row=store.load(day,1).dailySummary(day,store.lastSync)
        assertEquals(250L,row["steps"])
        assertEquals(3L,row["active_energy_kcal"])
    }

    @Test fun failedReadsReconnectOnceAndRecoverOvernightSleep() = runBlocking {
        identity.params.secretKey=peripheral.secretKey
        val first=Session(link,identity){}
        for(cmd in listOf(10,3,12)) reply(7,cmd,HuaweiTLV().put(0x7f,0x186a4))
        var attempts=0
        val missing=first.fetchHealth(store){
            attempts++
            assertEquals(0L,store.lastActivityCheck)
            oneSync()
            Session(link,identity){}.also { it.identify() }
        }
        assertTrue(missing.isEmpty())
        assertEquals(1,attempts)
        assertEquals(160L,store.load(day,1).mainSleep?.exactMinutes)
        assertEquals(42,store.load(day,1).day.metrics["steps"])
        assertTrue(data.isEmpty())
    }

    @Test fun secondFailureKeepsOriginalDataAndExplainsTheFailedCommand() = runBlocking {
        identity.params.secretKey=peripheral.secretKey
        store.ingest(JSONObject("""{"points":[[$epoch,"steps",83]]}"""))
        repeat(2){ for(cmd in listOf(10,3,12)) reply(7,cmd,HuaweiTLV().put(0x7f,0x186a4)) }
        var attempts=0
        val failure=runCatching {
            Session(link,identity){}.fetchHealth(store){attempts++;Session(link,identity){}}
        }.exceptionOrNull()
        assertTrue(failure is HealthReadFailure)
        assertTrue(failure!!.message!!.contains("07/0A"))
        assertEquals(1,attempts)
        assertEquals(83,store.load(day,1).day.metrics["steps"])
        assertEquals(0L,store.lastSync)
        assertTrue(data.isEmpty())
    }

    @Test fun retryOnlyMissingSleepWithoutResendingCompletedActivity() = runBlocking {
        identity.params.secretKey=peripheral.secretKey
        page(10,HuaweiTLV().put(2,1.toShort()))
        activityPage(0,epoch,250,3456)
        page(3,HuaweiTLV().put(0x83,HuaweiTLV().put(5,700)))
        reply(7,12,HuaweiTLV().put(0x7f,0x186a4))
        page(12,HuaweiTLV().put(2,0.toShort()))
        val missing=Session(link,identity){}.fetchHealth(store){ Session(link,identity){} }
        assertTrue(missing.isEmpty())
        assertEquals(listOf(10,11,3,12,12),sent.map { it.second })
        assertEquals(250,store.load(day,1).day.metrics["steps"])
        assertTrue(store.lastSync>0)
    }

    @Test fun findOnlyAcknowledgesItsOwnCommandAndAlwaysStops()=runBlocking {
        identity.params.secretKey=peripheral.secretKey
        val session=Session(link,identity){}.apply {extensions=ByteArray(10).also { it[9]=0x80.toByte() }}
        reply(0x37,1,HuaweiTLV().put(1,"unrelated").put(0x7f,0x186a4))
        reply(0x37,1,HuaweiTLV().put(1,"findDevice").put(2,"hw.unitedevice.finddevice")
            .put(0x83,HuaweiTLV().put(0x84,HuaweiTLV().put(5,900100002).put(6,2.toByte()))))
        assertTrue(session.locate(400).contains("已回应"))
        assertEquals(listOf(0x37 to 1,0x37 to 1),sent)
        reply(0x37,1,HuaweiTLV().put(1,"findDevice").put(0x7f,0x186a4))
        val error=runCatching {session.locate(400)}.exceptionOrNull()
        assertTrue(error is BandError && error.message!!.contains("37/01"))
        assertEquals(3,sent.size)
    }

    @Test fun handoffContainsVerifiedHealthAndSettingsWithoutModifyingSource(){
        val destination=android.net.Uri.parse("content://com.codezyu.dayplan.band.import/incoming/band.zip")
        assertFalse(ctx.trustedDayplan("another.app",destination))
        assertFalse(ctx.trustedDayplan(null,destination))
        assertFalse(ctx.trustedDayplan("com.codezyu.dayplan",android.net.Uri.parse("content://other.app/")))
        val device=ctx.getSharedPreferences("device",Context.MODE_PRIVATE)
        val archive=File(ctx.noBackupFilesDir,"test-transfer.zip")
        val snapshot=File(ctx.noBackupFilesDir,"test-snapshot.db")
        try {
            device.edit().putString("name","Band fixture").putStringSet("features",setOf("1","2")).commit()
            store.publish(JSONObject("""{"points":[[$epoch,"steps",52]]}"""),epoch*1000L,true)
            archive.outputStream().use {writeDayplanTransfer(ctx,store,it)}
            java.util.zip.ZipFile(archive).use { zip->
                val settings=JSONObject(zip.getInputStream(zip.getEntry("settings.json")).bufferedReader().readText())
                assertEquals("Band fixture",settings.getJSONObject("device").getJSONArray("name").getString(1))
                assertEquals(2,settings.getJSONObject("device").getJSONArray("features").getJSONArray(1).length())
                assertEquals(store.lastSync,settings.getJSONObject("history").getJSONArray("lastSync").getLong(1))
                assertFalse(settings.has("timeline-grants"))
                assertNotNull(zip.getEntry("complete"))
                zip.getInputStream(zip.getEntry("band.db")).use {input->snapshot.outputStream().use { input.copyTo(it) }}
            }
            val head=JSONObject(BandCore.run(snapshot.path,"sync_heads",epoch.toString()))
            assertEquals(epoch,head.getInt("activity"))
            assertEquals(52,store.load(day,1).day.metrics["steps"])
        } finally {
            device.edit().clear().commit()
            archive.delete()
            snapshot.delete()
        }
    }
}

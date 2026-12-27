package com.codezyu.band

import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.codezyu.band.ble.*
import com.codezyu.band.data.*
import com.codezyu.band.weather.*
import com.codezyu.band.wire.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class WeatherAndFacesTest {
    private val app get()=InstrumentationRegistry.getInstrumentation().targetContext

    private class PeripheralFixture:BandLink {
        val identity=PairIdentity("00:00:00:00:00:01","FF:FF:FF:01:02:03","fixture",null)
        private val peer=HuaweiPacket.ParamsProvider().apply {secretKey=ByteArray(16){it.toByte()}}
        private val frames=Frames(peer)
        val sent=mutableListOf<HuaweiPacket>()
        val session=Session(this,identity) {}
        init { identity.params.secretKey=peer.secretKey }
        override suspend fun send(bytes:ByteArray,maxBlock:Int) { sent.addAll(frames.accept(bytes)) }
        override suspend fun read():ByteArray {
            val command=sent.last()
            val fields=when(command.serviceId.toInt() to command.commandId.toInt()){
                15 to 9 -> HuaweiTLV().put(127,100003)
                15 to 2 -> HuaweiTLV().put(1,0x79.toByte())
                15 to 6 -> HuaweiTLV().put(1,7.toShort())
                39 to 2 -> HuaweiTLV().put(0x81,HuaweiTLV().put(0x82,
                    HuaweiTLV().put(3,"000002345").put(4,"1.0.0").put(5,3.toByte())))
                39 to 6 -> HuaweiTLV().put(0x82,HuaweiTLV().put(0x83,
                    HuaweiTLV().put(4,"000002345").put(5,"测试表盘")))
                else -> HuaweiTLV().put(127,100000)
            }
            return HuaweiPacket(peer).apply {
                serviceId=command.serviceId
                commandId=command.commandId
                setTlv(fields)
            }.serialize().single()
        }
        override fun close()=Unit
    }

    @Test fun weatherNegotiatesCapabilitiesAndSendsOnlyWhenEnabled()=runBlocking {
        val device=PeripheralFixture()
        val report=Forecast(HourForecast(1798351200,-2,sky(61)),
            listOf(DayForecast(-4,3,sky(71))),emptyList(),8.0,0,55,-3)
        val weather=WeatherSync(object:ContextWrapper(app){
            override fun getSharedPreferences(name:String,mode:Int)=
                baseContext.getSharedPreferences("test-weather-$name",mode)
        })
        weather.enable(false)
        assertNull(weather.load(false))
        assertEquals("",weather.push(device.session,report))
        assertTrue(device.sent.isEmpty())
        weather.enable(true)
        try {
            assertTrue(weather.push(device.session,report).contains("没有报告"))
            assertTrue(device.sent.isEmpty())
            device.session.commands[15]=setOf(1,5,6,8)
            assertEquals("已更新手环天气",weather.push(device.session,report))
            assertEquals(listOf(9,5,2,6,1,8),device.sent.map {it.commandId.toInt()})
            val current=device.sent[4].tlv
            assertEquals(-2,current.getByte(9).toInt())
            assertEquals(0,current.getAsInteger(0x0a))
            assertEquals("当前位置",current.getString(8))
            assertEquals(1,device.sent[5].tlv.getObject(0x90).getObjects(0x91).size)
        }finally { weather.enable(false) }
    }

    @Test fun nameLookupKeepsTheIdentifierAndDeviceFlags()=runBlocking {
        val device=PeripheralFixture()
        val face=device.session.faces().single()
        assertEquals("000002345",face.name)
        assertEquals("测试表盘",face.title)
        assertTrue(face.current && face.factory)
        assertEquals("000002345",device.sent.last().tlv.getObject(0x82).getObject(0x83).getString(4))
    }

    @Test fun spectrumHasRealCoverAndEmbeddedThumbnailAndCanBeRemembered(){
        val context=object:ContextWrapper(app){
            override fun getNoBackupFilesDir()=File(baseContext.cacheDir,"test-face")
            override fun getSharedPreferences(name:String,mode:Int)=
                baseContext.getSharedPreferences("test-face-$name",mode)
        }
        val library=FaceLibrary(context)
        val pack=library.read(Uri.parse(SPECTRUM))
        val preview=pack.preview("unknown")
        assertEquals("光谱",preview.title)
        assertEquals("HWHD07",preview.screen)
        assertEquals(506,preview.image?.width)
        assertEquals(960,preview.image?.height)
        val embedded=pack.copy(cover=null).preview("none").image
        assertEquals(126,embedded?.width)
        assertEquals(238,embedded?.height)
        assertNull(embeddedThumbnail(byteArrayOf(1,2,3)))
        val face=Face("000012345","1.0.0",false,false)
        try {
            library.save(face,preview)
            val saved=FaceLibrary(context).installed(face.copy(current=true))
            assertEquals("光谱",saved.title)
            assertNotNull(saved.image)
            assertNull(library.installed(face.copy(version="1.0.1")).image)
        } finally { library.remove(face) }
        assertNull(library.installed(face).image)
    }
}

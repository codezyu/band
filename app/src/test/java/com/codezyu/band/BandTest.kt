package com.codezyu.band

import com.codezyu.band.ble.*
import com.codezyu.band.data.Snapshot
import com.codezyu.band.update.parseRelease
import com.codezyu.band.update.transfer
import com.codezyu.band.update.hashOf
import com.codezyu.band.update.Release
import com.codezyu.band.update.DownloadSource
import com.codezyu.band.update.allowedUpdateUrl
import java.io.File
import java.net.URL
import com.codezyu.band.wire.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.ZipOutputStream
import java.util.zip.ZipEntry

class BandTest {
    @Test fun onlyBand8(){
        assertTrue(isBand8("HUAWEI Band 8-123"))
        assertTrue(isBand8("Huawei Band 8"))
        assertFalse(isBand8("HUAWEI Band 8 Pro"))
        assertFalse(isBand8("HUAWEI Band 9-123"))
        assertFalse(isBand8("HUAWEI Band 80"))
    }
    private fun battery(level:Int):ByteArray {
        val params=HuaweiPacket.ParamsProvider()
        return HuaweiPacket(params).apply {
            serviceId=1
            commandId=8
            setEncryption(false)
            setTlv(HuaweiTLV().put(1,level.toByte()))
        }.serialize().single()
    }
    @Test fun fragmentedAndCoalesced() {
        val decoder=Frames(HuaweiPacket.ParamsProvider())
        val raw=battery(77)+battery(90)
        assertTrue(decoder.accept(raw.copyOfRange(0,1)).isEmpty())
        assertTrue(decoder.accept(raw.copyOfRange(1,4)).isEmpty())
        val parsed=decoder.accept(raw.copyOfRange(4,raw.size)).map {
            it.parseTlv()
            (it as DeviceConfig.BatteryLevel.Response).level.toInt()
        }
        assertEquals(listOf(77,90),parsed)
    }
    @Test fun crcError(){
        val raw=battery(50)
        raw[raw.lastIndex]=(raw.last().toInt() xor 1).toByte()
        assertThrows(HuaweiPacket.ChecksumIncorrectException::class.java) {
            Frames(HuaweiPacket.ParamsProvider()).accept(raw)
        }
    }
    @Test fun requestWaitsForMatchingReply() = runBlocking {
        val raw=battery(42)
        val received=ArrayDeque(listOf(raw.copyOfRange(0,4),raw.copyOfRange(4,raw.size)))
        val io=object:BandLink{
            override suspend fun read()=received.removeFirst()
            override suspend fun send(bytes:ByteArray,maxBlock:Int){}
            override fun close(){}
        }
        val session=Session(io,PairIdentity("00:00:00:00:00:00","FF:FF:FF:01:02:03","TEST",null)){}
        val reply=session.receive(1,8) as DeviceConfig.BatteryLevel.Response
        assertEquals(42,reply.level.toInt())
    }
    private fun archive(file:String,bytes:ByteArray):ByteArray {
        val buf=ByteArrayOutputStream()
        ZipOutputStream(buf).use { it.putNextEntry(ZipEntry(file));it.write(bytes);it.closeEntry() }
        return buf.toByteArray()
    }
    @Test fun hwtNestedAndDirect(){
        val data=byteArrayOf(1,2,3,4)
        for(item in listOf(data,archive("watchface.bin",data))){
            assertArrayEquals(data,watchfaceBytes(archive("com.huawei.watchface",item).inputStream()))
        }
        assertThrows(BandError::class.java){watchfaceBytes(archive("other",data).inputStream())}
    }
    @Test fun releaseContract(){
        val payload="""{"tag_name":"v1.2.10","assets":[{"name":"Band-v1.2.10.apk","size":83,"browser_download_url":"https://github.com/codezyu/band/releases/download/v1.2.10/Band-v1.2.10.apk","digest":"sha256:example"}]}"""
        val update=parseRelease(payload,10209)!!
        assertEquals(10210,update.code)
        assertEquals("example",update.digest)
        assertEquals(listOf(update.url),update.downloadUrls)
        val withId=parseRelease(payload.replace("\"size\":83","\"size\":83,\"id\":521"),10209)!!
        assertEquals(listOf("https://api.github.com/repos/codezyu/band/releases/assets/521",update.url), withId.downloadUrls)
        assertNull(parseRelease(payload,10210))
        assertNull(parseRelease(payload,20100))
        assertNull(parseRelease(payload.replaceFirst("{","{\"prerelease\":true,"),10000))
        assertThrows(IOException::class.java){parseRelease(payload.replace("codezyu","other"),0)}
    }
    @Test fun acceleratedUrlUsesThePublishedApkAndNeverTheLinkInTheNotes(){
        val url="https://github.com/codezyu/band/releases/download/v1.0.5/Band-v1.0.5.apk"
        val payload="""{"tag_name":"v1.0.5","body":"更新说明\n\n[加速下载](https://example.org/wrong.apk)",
            "assets":[{"id":123,"name":"Band-v1.0.5.apk","size":3,"browser_download_url":"$url","digest":"sha256:abc"}]}"""
        val release=parseRelease(payload,10004)!!
        assertEquals("更新说明",release.notes)
        assertEquals("https://gh-proxy.com/$url",release.acceleratedUrl)
        assertTrue(release.downloadUrls.all { allowedUpdateUrl(URL(it),DownloadSource.GITHUB) })
        assertNull(parseRelease(payload,10005))
    }
    @Test fun thirdPartyHostOnlyAllowedForAnExplicitAcceleratedDownload(){
        val proxy=URL("https://gh-proxy.com/https://github.com/codezyu/band/releases/download/v1.0.5/Band-v1.0.5.apk")
        assertTrue(allowedUpdateUrl(proxy,DownloadSource.ACCELERATED))
        assertFalse(allowedUpdateUrl(proxy,DownloadSource.GITHUB))
        for(source in DownloadSource.entries){
            assertTrue(allowedUpdateUrl(URL("https://release-assets.githubusercontent.com/asset"),source))
            assertFalse(allowedUpdateUrl(URL("https://gh-proxy.com.example.org/asset"),source))
            assertFalse(allowedUpdateUrl(URL("http://gh-proxy.com/asset"),source))
        }
    }
    @Test fun acceleratedDownloadUsesTheSameDigestAndDeletesInvalidContent(){
        val file=File.createTempFile("band-proxy","tmp")
        try {
            file.writeText("apk")
            val release=Release("1.0.5",10005,"https://github.com/codezyu/band/releases/download/v1.0.5/Band-v1.0.5.apk",
                3,hashOf(file),"",123)
            val attempts=mutableListOf<String>()
            transfer(release,file,DownloadSource.ACCELERATED){ url,out->attempts+=url;out.writeText("apk") }
            assertEquals(listOf(release.acceleratedUrl),attempts)
            assertEquals("apk",file.readText())
            for(invalid in listOf("bad","partial")){
                attempts.clear()
                assertThrows(IOException::class.java) {
                    transfer(release,file,DownloadSource.ACCELERATED){ url,out->attempts+=url;out.writeText(invalid) }
                }
                assertEquals(listOf(release.acceleratedUrl),attempts)
                assertFalse(file.exists())
            }
        }finally {file.delete()}
    }
    @Test fun preferGitHubAssetApiAndRetryFailedDownload(){
        val file=File.createTempFile("band-update","tmp")
        try {
            file.writeText("apk")
            val release=Release("1.2.3",10203,"https://github.com/codezyu/band/releases/download/v1.2.3/Band-v1.2.3.apk",3,hashOf(file),"",123)
            val attempts=mutableListOf<String>()
            transfer(release,file) { source,target->
                attempts+=source
                if(source!=release.url){
                    target.writeText("partial")
                    throw java.net.SocketException("Connection reset")
                }
                assertFalse(target.exists())
                target.writeText("apk")
            }
            assertEquals(release.downloadUrls,attempts)
            assertEquals("apk",file.readText())
            attempts.clear()
            transfer(release,file){src,out->attempts+=src;out.writeText("apk")}
            assertEquals(listOf(release.downloadUrls.first()),attempts)
            assertThrows(IOException::class.java){
                transfer(release,file){_,out->out.writeText("abc")}
            }
            assertFalse(file.exists())
        }finally {file.delete()}
    }
    @Test fun ambiguousSleepIsNotSharedAsExact(){
        val record=Snapshot.read("""{"days":[{"start":86400,"metrics":{"steps":0},"nights":3600,"nap":0}],"sessions":[{"start":84000,"end":87600,"recorded":3600,"awake":0,"unspecified":3600,"nap":false,"phases":[[84000,87600,0,0]]}],"points":[]}""")
        assertNull(record.mainSleep!!.exactMinutes)
        assertEquals(0,record.day.metrics["steps"])
        assertNull(record.day.metrics["hr"])
    }
}

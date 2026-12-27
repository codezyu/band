// SPDX-License-Identifier: AGPL-3.0-or-later
// Adapted from Gadgetbridge's HuaweiFwHelper and Huawei upload transaction (service 0x28).
package com.codezyu.band.ble

import com.codezyu.band.wire.FileUpload
import com.codezyu.band.wire.Watchface
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import java.io.InputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.ZipInputStream
import kotlin.random.Random

private fun zipEntry(input:InputStream,name:String):ByteArray? {
    ZipInputStream(input.buffered()).use { zip ->
        while(true){
            val entry=zip.nextEntry ?: break
            if (entry.name==name) return zip.readBytes()
        }
    }
    return null
}

internal data class FacePackage(val data:ByteArray,val description:ByteArray?,val cover:ByteArray?)

internal fun readFacePackage(input:InputStream):FacePackage {
    var face:ByteArray?=null
    var description:ByteArray?=null
    var cover:ByteArray?=null
    ZipInputStream(input.buffered()).use { zip->
        while(true){
            val entry=zip.nextEntry ?: break
            when(entry.name.lowercase(Locale.ROOT)){
                "com.huawei.watchface" -> face=zip.readBytes()
                "description.xml" -> description=zip.readBytes()
                "preview/cover.jpg","preview/cover.png" -> cover=zip.readBytes()
                "preview/icon_small.jpg","preview/icon_small.png" -> if(cover==null)cover=zip.readBytes()
            }
        }
    }
    val raw=face ?: throw BandError("请选择含 com.huawei.watchface 的华为 .hwt 表盘包")
    val payload=if(raw.size>=2 && raw[0].toInt()==0x50 && raw[1].toInt()==0x4b)
        zipEntry(raw.inputStream(),"watchface.bin") ?: throw BandError("表盘包缺少 watchface.bin")
        else raw
    if (payload.isEmpty()) throw BandError("表盘文件为空")
    return FacePackage(payload,description,cover)
}

fun watchfaceBytes(input:InputStream):ByteArray = readFacePackage(input).data

internal data class InstalledFace(val face:Face,val list:List<Face>)

internal suspend fun Session.installFace(data:ByteArray):InstalledFace {
    val name=String.format(Locale.ROOT,"%09d_1.0.0",Random.nextInt(1_000_000_000))
    val info=FileUpload.FileInfoSend.Request(params,data.size,name,FileUpload.Filetype.watchface,null,null,null,null)
    send(info.serialize())
    var fileId:Byte?=null
    var transfer:FileUpload.FileUploadParams?=null
    while(true){
        val packet=withTimeoutOrNull(30_000) { next() } ?: throw BandError("等待表盘传输响应超时")
        if (packet.serviceId!=FileUpload.id) continue
        packet.parseTlv()
        when (packet) {
            is FileUpload.FileInfoSend.Response -> if(packet.result!=100000) throw BandError("手环拒绝安装（${packet.result}）")
            is FileUpload.FileHashSend.Response -> {
                fileId=packet.fileId
                val sha=MessageDigest.getInstance("SHA-256").digest(data)
                send(FileUpload.FileHashSend.Request(params,sha,packet.fileId).serialize())
            }
            is FileUpload.FileUploadConsultAck.Response -> {
                transfer=packet.fileUploadParams
                fileId=transfer.file_id
                send(FileUpload.FileUploadConsultAck.Request(params,transfer.no_encrypt,transfer.file_id).serialize())
            }
            is FileUpload.FileNextChunkParams -> {
                val config=transfer ?: throw BandError("未完成传输协商")
                val pos=packet.bytesUploaded
                if(pos !in data.indices || packet.nextchunkSize<=0 || config.unit_size<=0) throw BandError("表盘传输进度异常")
                val end=minOf(pos+packet.nextchunkSize,data.size)
                val chunks=FileUpload.FileNextChunkSend(params).serializeFileChunk(
                    data.copyOfRange(pos,end),pos,config.unit_size,config.file_id,config.no_encrypt.toInt()==0)
                send(chunks)
                report("正在传输表盘 · ${end*100L/data.size}%")
            }
            is FileUpload.FileUploadResult.Response -> {
                send(FileUpload.FileUploadResult.Request(params,fileId ?: throw BandError("缺少表盘编号")).serialize())
                break
            }
            is FileUpload.FileUploadDeviceResponse.Response -> throw BandError("传输失败（${packet.code}）")
        }
    }
    delay(750)
    val installed=faces()
    val added=installed.firstOrNull { it.name==name.substringBefore('_') }
        ?: throw BandError("传输已结束，手环尚未确认安装，请刷新表盘列表")
    return InstalledFace(added,installed)
}

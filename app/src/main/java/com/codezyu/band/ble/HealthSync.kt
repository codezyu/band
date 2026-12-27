// SPDX-License-Identifier: AGPL-3.0-or-later
// Health page and file transfers, adapted from Gadgetbridge's Huawei requests.
package com.codezyu.band.ble

import com.codezyu.band.data.HealthStore
import com.codezyu.band.wire.*
import com.codezyu.band.wire.FileDownloadService0A as Old
import com.codezyu.band.wire.FileDownloadService2C as New
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.time.Instant

private suspend fun Session.oldFile(name:String, start:Int, end:Int, sleep:Boolean):ByteArray {
    val init=if(sleep) Old.FileDownloadInit.SleepFilesRequest(params,start,end)
        else Old.FileDownloadInit.RriFileRequest(params,start,end)
    val files=ask(init) as Old.FileDownloadInit.Response
    if(name !in files.fileNames) return byteArrayOf()
    val limits=ask(Old.FileParameters.Request(params,if(sleep) 1 else 4)) as Old.FileParameters.Response
    val meta=ask(Old.FileInfo.Request(params,name)) as Old.FileInfo.Response
    val max=limits.maxBlockSize.toInt() and 0xffff
    if(max==0) throw BandError("手环未提供有效的文件分块大小")
    val buf=ByteArrayOutputStream()
    while(buf.size()<meta.fileLength){
        val count=minOf(meta.fileLength-buf.size(),max)
        val until=buf.size()+count
        val ack=ask(Old.RequestBlock.Request(params,name,buf.size(),count)) as Old.RequestBlock.Response
        if(!ack.isOk) throw BandError("手环文件尚不可用")
        var packet=0
        while(buf.size()<until){
            val block=receive(10,5) as Old.BlockResponse
            if(block.number!=packet++.toByte() || block.data.isNullOrEmptyBytes())
                throw BandError("手环文件传输不完整")
            buf.write(block.data)
        }
    }
    if(buf.size()!=meta.fileLength) throw BandError("手环记录长度不匹配")
    send(Old.FileDownloadCompleteRequest(params).serialize())
    return buf.toByteArray()
}
private fun ByteArray?.isNullOrEmptyBytes()=this==null || isEmpty()

private suspend fun Session.newFile(name:String,type:New.FileType,start:Int,end:Int,dict:Int=0):ByteArray{
    val init=ask(New.FileDownloadInit.Request(params,name,type,start,end,dict)) as New.FileDownloadInit.Response
    if(init.fileType!=type || init.fileName!=name) throw BandError("手环返回了其他文件")
    val id=init.fileId
    val buf=ByteArrayOutputStream()
    if(init.fileSize>0){
        val info=ask(New.FileInfo.Request(params,id)) as New.FileInfo.Response
        if(info.fileId!=id || info.maxBlockSize<=0) throw BandError("手环文件参数异常")
        while(buf.size()<init.fileSize){
            val count=minOf(init.fileSize-buf.size(),info.maxBlockSize)
            val until=buf.size()+count
            send(New.RequestBlock(params,id,buf.size(),count,info.noEncrypt,dict).serialize())
            while(buf.size()<until){
                val b=receive(0x2c,5) as New.BlockResponse
                if(b.fileId!=id || b.data.isNullOrEmptyBytes()) throw BandError("手环文件传输中断")
                buf.write(b.data)
            }
        }
    }
    if(buf.size()!=init.fileSize) throw BandError("手环文件长度不符")
    send(New.FileDownloadCompleteRequest(params,id,1).serialize())
    return buf.toByteArray()
}

private suspend fun Session.syncTruSleep(store:HealthStore, start:Int,end:Int) {
    if(hasExtension(143)) {
        val sequence=optional {
            newFile("sequence_data",New.FileType.SEQUENCE_DATA,start,end,700013)
        }
        if(sequence!=null && sequence.isNotEmpty()){
            val file=HuaweiSequenceDataFileParser.parseSequenceFileData(sequence)
            val data=JSONArray()
            val points=JSONArray()
            for (record in file?.sequenceDataList.orEmpty()){
                val summary=HuaweiTrueSleepSequenceDataParser().parseData(file,record) ?: continue
                HuaweiTrueSleepSequenceDataParser.correctSummary(summary)
                val time=HuaweiTrueSleepSequenceDataParser.getTime(summary.fallAsleepTime,summary.bedTime,
                    summary.validData,hasExtension(199))
                val wake=summary.wakeupTime.takeIf { it>0 } ?: record.endTime.toLong()
                if(wake>0 && summary.avgHrv>0) points.put(JSONArray().put(wake).put("hrv").put(summary.avgHrv))
                if(wake>0 && summary.sleepScore in 1..100) points.put(JSONArray().put(wake).put("score").put(summary.sleepScore))
                val details=record.details ?: continue
                if(time>0 && details.isNotEmpty()) data.put(JSONArray().put(time).put(GB.hexdump(details)))
            }
            if(data.length()>0){
                store.ingest(JSONObject().put("sequences",data).put("points",points))
                return
            }
        }
    }
    val name="sleep_state.bin"
    val bytes=if(sleepFileV2) newFile(name,New.FileType.SLEEP_STATE,start,end) else oldFile(name,start,end,true)
    if(bytes.isNotEmpty()) store.ingest(JSONObject().put("status",GB.hexdump(bytes)))
}

private suspend fun Session.syncStress(store:HealthStore,start:Int,end:Int) {
    val name="rrisqi_data.bin"
    val bytes=if(stressFileV2) newFile(name,New.FileType.RRI,start,end) else oldFile(name,start,end,false)
    if (bytes.isEmpty()) return
    val list=JSONArray()
    val records=HuaweiStressParser.parseRri(bytes)?.stressData.orEmpty()
    records.filter { it.score.toInt() in 1..100 && it.features?.size==12 }.maxByOrNull { it.endTime }?.let {
        store.calibration=HuaweiStressParser.stressDataToJsonStr(it)
    }
    for(row in records){
        if (row.score.toInt() in 1..100) list.put(JSONArray().put(row.startTime/1000).put("stress").put(row.score.toInt()))
    }
    store.ingest(JSONObject().put("points",list))
}

private suspend fun Session.pages(store:HealthStore,sleep:Boolean,start:Int,end:Int) {
    val countCmd=if(sleep) FitnessData.MessageCount.sleepId else FitnessData.MessageCount.stepId
    val pageCmd=if(sleep) FitnessData.MessageData.sleepId else FitnessData.MessageData.stepId
    val count=(ask(FitnessData.MessageCount.Request(params,countCmd,start,end),18000) as FitnessData.MessageCount.Response).count.toInt()
    val name=if(sleep) "睡眠" else "活动与心率"
    for(i in 0 until count){
        report("$name · ${i+1} / $count")
        val page=ask(FitnessData.MessageData.Request(params,pageCmd,i.toShort()))
        val rows=JSONArray()
        if(sleep){
            val reply=page as FitnessData.MessageData.SleepResponse
            if(reply.number.toInt()!=i) throw BandError("睡眠页序号不符")
            for(r in reply.containers) rows.put(JSONArray().put(r.type.toInt() and 255).put(GB.hexdump(r.timestamp)))
        } else {
            val reply=page as FitnessData.MessageData.StepResponse
            if(reply.number.toInt()!=i) throw BandError("活动页序号不符")
            for(r in reply.containers){
                if(r.data.isEmpty()) continue
                rows.put(JSONArray().put(reply.timestamp.toLong()+60L*(r.timestampOffset.toInt() and 255)).put(GB.hexdump(r.data)))
            }
        }
        store.ingest(JSONObject().put(if(sleep) "legacy" else "minutes",rows))
    }
}

internal data class SyncWindows(val activity:Int,val sleep:Int,val sleepFile:Int,val stress:Int)

internal fun syncWindows(end:Int, heads:JSONObject, checkedActivity:Long, lastComplete:Long):SyncWindows {
    // Page timestamps are in seconds. Repeat the last minute so a partial sample can be replaced.
    val initial=end-3*86400
    val oldest=end-7*86400
    fun resume(value:Int, fallback:Int):Int = if(value in 1..end) maxOf(oldest,value) else fallback
    val checked=resume((checkedActivity/1000).toInt(),initial)
    val complete=resume((lastComplete/1000).toInt(),initial)
    val minute=resume(heads.optInt("activity"),checked)
    // Legacy sleep pages and the optional TruSleep files have independent clocks.
    // When there is no record yet, let the band return a night that started before yesterday's sync.
    val noSleep=minOf(complete,end-36*3600)
    return SyncWindows(
        activity=minute-minute%60,
        sleep=resume(heads.optInt("sleep"),noSleep),
        sleepFile=resume(heads.optInt("sleepFile"),noSleep),
        stress=resume(heads.optInt("stress"),complete)
    )
}

suspend fun Session.fetchHealth(store:HealthStore):List<String>{
    val end=Instant.now().epochSecond.toInt()
    val from=syncWindows(end,store.syncHeads(end),store.lastActivityCheck,store.lastSync)
    val missing=mutableListOf<String>()
    suspend fun part(name:String,block:suspend ()->Unit):Boolean {
        report("正在同步$name")
        try {block(); return true}
        catch(e:BandError){missing.add(name)}
        catch(e:HuaweiPacket.ParseException){missing.add(name)}
        return false
    }
    val activity=part("活动与心率"){pages(store,false,from.activity,end)}
    if(activity) store.lastActivityCheck=end*1000L
    val sleep=part("睡眠"){pages(store,true,from.sleep,end)}
    val sleepFile=if(supports(7,0x16) || hasExtension(143)) part("科学睡眠"){syncTruSleep(store,from.sleepFile,end)} else false
    if(supports(0x20,9)) part("压力"){syncStress(store,from.stress,end)}
    if (supports(7,3)) part("今日汇总") {
        val sums=ask(FitnessData.FitnessTotals.Request(params)) as FitnessData.FitnessTotals.Response
        val totals=JSONArray()
        val groups=sums.tlv.getObject(0x81).getObjects(0x83)
        val fields=listOf(Triple(5,"steps",sums.totalSteps),Triple(6,"energy",sums.totalCalories),Triple(7,"distance",sums.totalDistance))
        for((tag,k,v) in fields){
            if(v>=0 && groups.any { it.contains(tag) }) totals.put(JSONArray().put(end).put("total_$k").put(v))
        }
        store.ingest(JSONObject().put("points",totals))
    }
    if(!activity && !sleep && !sleepFile) throw BandError("手环已连接，但未能读取活动与睡眠记录")
    if(activity && (sleep || sleepFile)) store.lastSync=end*1000L
    return missing
}

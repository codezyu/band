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

private suspend fun Session.syncTruSleep(batch:JSONObject, start:Int,end:Int) {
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
                batch.put("sequences",data)
                for(i in 0 until points.length()) batch.getJSONArray("points").put(points.get(i))
                return
            }
        }
    }
    val name="sleep_state.bin"
    val bytes=if(sleepFileV2) newFile(name,New.FileType.SLEEP_STATE,start,end) else oldFile(name,start,end,true)
    if(bytes.isNotEmpty()) batch.put("status",GB.hexdump(bytes))
}

private suspend fun Session.syncStress(store:HealthStore,points:JSONArray,start:Int,end:Int) {
    val name="rrisqi_data.bin"
    val bytes=if(stressFileV2) newFile(name,New.FileType.RRI,start,end) else oldFile(name,start,end,false)
    if (bytes.isEmpty()) return
    val records=HuaweiStressParser.parseRri(bytes)?.stressData.orEmpty()
    records.filter { it.score.toInt() in 1..100 && it.features?.size==12 }.maxByOrNull { it.endTime }?.let {
        store.calibration=HuaweiStressParser.stressDataToJsonStr(it)
    }
    for(row in records){
        if (row.score.toInt() in 1..100) points.put(JSONArray().put(row.startTime/1000).put("stress").put(row.score.toInt()))
    }
}

private suspend fun Session.pages(sleep:Boolean,start:Int,end:Int):JSONArray {
    val countCmd=if(sleep) FitnessData.MessageCount.sleepId else FitnessData.MessageCount.stepId
    val pageCmd=if(sleep) FitnessData.MessageData.sleepId else FitnessData.MessageData.stepId
    val count=(ask(FitnessData.MessageCount.Request(params,countCmd,start,end),18000) as FitnessData.MessageCount.Response).count.toInt()
    val name=if(sleep) "睡眠" else "活动与心率"
    val rows=JSONArray()
    for(i in 0 until count){
        report("$name · ${i+1} / $count")
        val page=ask(FitnessData.MessageData.Request(params,pageCmd,i.toShort()))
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
    }
    return rows
}

private suspend fun Session.todayTotals(points:JSONArray):Boolean {
    val sums=ask(FitnessData.FitnessTotals.Request(params)) as FitnessData.FitnessTotals.Response
    // A sync can straddle midnight. The counter belongs to the day of this reply.
    val at=Instant.now().epochSecond
    val groups=sums.tlv.getObject(0x81).getObjects(0x83)
    fun add(tag:Int,key:String,value:Int):Boolean {
        if(value<0 || groups.none { it.contains(tag) }) return false
        points.put(JSONArray().put(at).put(key).put(value))
        return true
    }
    val steps=add(5,"total_steps",sums.totalSteps)
    add(6,"total_energy",sums.totalCalories)
    add(7,"total_distance",sums.totalDistance)
    return steps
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
    // Older versions committed partial pages. Revisit the initial window once
    // before trusting a high-water mark from that database or a restored backup.
    val activity=if(checkedActivity==0L) minOf(minute,initial) else minute
    // Legacy sleep pages and the optional TruSleep files have independent clocks.
    // When there is no record yet, let the band return a night that started before yesterday's sync.
    val noSleep=minOf(complete,end-36*3600)
    return SyncWindows(
        activity=activity-activity%60,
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
    val points=JSONArray()
    val batch=JSONObject().put("points",points)
    val activity=part("活动与心率"){batch.put("minutes",pages(false,from.activity,end))}
    // As in Gadgetbridge, try the read-only 07/03 even if it wasn't advertised.
    // A missing counter must not discard the completed minute stream.
    val totals=part("今日汇总"){
        if(!todayTotals(points)) missing.add("今日累计步数")
    }
    val sleep=part("睡眠"){batch.put("legacy",pages(true,from.sleep,end))}
    val sleepFile=if(supports(7,0x16) || hasExtension(143)) part("科学睡眠"){syncTruSleep(batch,from.sleepFile,end)} else false
    if(supports(0x20,9)) part("压力"){syncStress(store,points,from.stress,end)}
    if(!activity && !sleep && !sleepFile && !(totals && points.length()>0))
        throw BandError("手环已连接，但未能读取活动与睡眠记录")
    store.publish(batch,if(activity) end*1000L else null,activity && (sleep || sleepFile))
    return missing
}

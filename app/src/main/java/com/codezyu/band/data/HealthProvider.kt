package com.codezyu.band.data

import android.app.Activity
import android.app.AlertDialog
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import java.time.LocalDate

// Keep each receiving app's approved scope separate from Android's existing /summary URI grant.
private fun Context.sampleGrants()=getSharedPreferences("summary-sample-grants",Context.MODE_PRIVATE)
private val sampledFields=setOf("latest_hr_bpm","latest_hr_ms","last_step_minute_ms","activity_sample_ms")

class GrantActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val caller = callingPackage ?: return finish()
        val label = runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(caller,0)) }
            .getOrNull()?.toString() ?: caller
        val timeline=intent.getBooleanExtra(Timeline.KEY,false)
        val details=if(timeline) {
            val linkage=if(caller==Timeline.DAYPLAN) "Band 同步、恢复备份或撤权时会通知日序。日序可在本机保存记录，平时直接读取本地副本。" else "对方可将记录保存在本机。"
            "「$label」\n$caller\n\n允许读取已同步的每日摘要、心率和采样时间，以及全部历史和今后的分时记录。包括步数、距离、消耗、心率、血氧、压力、HRV、睡眠评分和睡眠阶段。\n\n$linkage\n\n不含位置和配对信息。可在 Band → 设备 → 数据管理撤销。撤销会停止后续读取，已复制的记录由对方管理。"
        } else "「$label」\n$caller\n\n允许按日期读取睡眠、静息与睡眠心率、压力、夜间 HRV、血氧、步数、活动时长和消耗、最后同步时间。\n\n还包括当天最近一次心率及测量时间、最近有步数的时间和最近活动采样时间。只提供已同步的摘要，不提供逐分钟明细或位置。\n\n对方可持续读取、处理或分享数据。可在 Band → 设备 → 数据管理中撤销。"
        AlertDialog.Builder(this)
            .setTitle(if(timeline) "允许读取分时健康记录？" else "允许读取每日摘要与采样时间？")
            .setMessage(details)
            .setPositiveButton("允许读取") { _,_ ->
                sampleGrants().edit().putBoolean(caller,true).apply()
                Timeline.allow(this,caller,timeline)
                setResult(RESULT_OK, Intent().setData(HealthProvider.SUMMARY)
                    .apply { if(timeline) putExtra(Timeline.KEY,true) }
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION))
                finish()
            }
            .setNegativeButton("取消") { _,_ -> finish() }
            .setOnCancelListener { finish() }.show()
    }
}

internal fun Snapshot.dailySummary(date:LocalDate,lastSync:Long,includeSamples:Boolean=false):Map<String,Any?> {
    val main=mainSleep
    val metrics=day.metrics
    val row=linkedMapOf<String,Any?>(
        "date" to date.toString(), "sleep_start_ms" to main?.start?.times(1000),
        "sleep_end_ms" to main?.end?.times(1000), "sleep_minutes" to main?.exactMinutes,
        "steps" to metrics["steps"]?.toLong(), "active_minutes" to metrics["active"]?.toLong(),
        "last_sync_ms" to lastSync.takeIf { it>0 }
    )
    val hr=main?.let { series("hr",it.start,it.end) }.orEmpty()
    fun phaseMinutes(kind:Int)=main?.phases?.filter { it.kind==kind }?.takeIf { it.isNotEmpty() }
        ?.sumOf { it.end-it.start }?.div(60)
    row["resting_hr_bpm"]=metrics["rest"]?.toLong()
    row["sleep_avg_hr_bpm"]=if(hr.isEmpty()) null else (hr.sumOf { it.value.toLong() }+hr.size/2)/hr.size
    row["stress_avg"]=metrics["stress"]?.toLong()
    row["hrv_avg_ms"]=metrics["hrv"]?.toLong()
    row["spo2_avg_pct"]=metrics["spo2"]?.toLong()
    row["deep_sleep_minutes"]=phaseMinutes(3)
    row["light_sleep_minutes"]=phaseMinutes(1)
    row["rem_sleep_minutes"]=phaseMinutes(2)
    row["awake_minutes"]=phaseMinutes(4)
    row["nap_minutes"]=if(sessions.any { it.nap }) day.nap/60L else null
    row["active_energy_kcal"]=metrics["energy"]?.toLong()
    if(includeSamples){
        // A cross-midnight sleep may have brought in samples from the previous day.
        val from=date.start()
        val until=date.plusDays(1).start()
        val samples=points.asSequence().filter { it.at>=from && it.at<until }
        val latest=samples.filter { it.metric=="hr" && it.value in 1..254 }.maxByOrNull { it.at }
        val lastStep=samples.filter { it.metric=="steps" && it.value>0 }.maxOfOrNull { it.at }
        val movement=samples.filter { it.metric=="steps" || it.metric=="distance" || it.metric=="energy" }
            .maxOfOrNull { it.at }
        row["latest_hr_bpm"]=latest?.value?.toLong()
        row["latest_hr_ms"]=latest?.at?.times(1000)
        row["last_step_minute_ms"]=lastStep?.times(1000)
        row["activity_sample_ms"]=movement?.times(1000)
    }
    return row
}

/** Android enforces the URI grant. The two extra scopes are opt-in per caller. */
class HealthProvider : ContentProvider() {
    companion object {
        val SUMMARY: Uri = Uri.parse("content://com.codezyu.band.health/summary")

        fun revokeAll(ctx:Context) {
            ctx.sampleGrants().edit().clear().apply()
            Timeline.revokeAll(ctx)
        }
    }

    override fun onCreate() = true
    override fun getType(uri: Uri) = if (uri==SUMMARY) "vnd.android.cursor.item/vnd.codezyu.band.day" else null
    override fun query(uri:Uri,projection:Array<out String>?,queryArgs:Bundle?,cancellationSignal:CancellationSignal?):Cursor? {
        if(queryArgs==null || !queryArgs.getBoolean(Timeline.KEY,false))
            return super.query(uri,projection,queryArgs,cancellationSignal)
        require(uri==SUMMARY)
        val ctx=requireNotNull(context)
        if(!Timeline.allowed(ctx,callingPackage)) throw SecurityException("请先确认读取分时健康记录")
        return Timeline.query(HealthStore(ctx),queryArgs,cancellationSignal)
    }
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
                       selectionArgs: Array<out String>?, sortOrder: String?): MatrixCursor {
        require(uri==SUMMARY)
        val day=selectionArgs?.singleOrNull()?.let(LocalDate::parse) ?: LocalDate.now()
        val ctx=requireNotNull(context)
        val includeSamples=callingPackage?.let { ctx.sampleGrants().getBoolean(it,false) }==true
        if(!includeSamples && projection?.any { it in sampledFields }==true)
            throw SecurityException("请先确认读取最近心率和采样时间")
        val store = HealthStore(ctx)
        val row=synchronized(BandCore) { store.load(day,1).dailySummary(day,store.lastSync,includeSamples) }
        val keys=projection?.toList() ?: row.keys.toList()
        require(keys.all { it in row })
        return MatrixCursor(keys.toTypedArray(),1).apply { addRow(keys.map { row.getValue(it) }) }
    }
    override fun insert(uri: Uri, values: ContentValues?): Uri = throw UnsupportedOperationException()
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException()
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException()
}

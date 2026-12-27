package com.codezyu.band.data

import android.app.Activity
import android.app.AlertDialog
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import java.time.LocalDate

class GrantActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val caller = callingPackage ?: return finish()
        val label = runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(caller,0)) }
            .getOrNull()?.toString() ?: caller
        val expanded=intent.getIntExtra("summary_version",1)==2
        val target=if(expanded) HealthProvider.DAYS_V2 else HealthProvider.DAYS
        val extra=if(expanded)
            "还包括静息与睡眠心率、压力、夜间 HRV、血氧、深睡、浅睡、REM、清醒、午睡时长和活动消耗的每日汇总。" else ""
        AlertDialog.Builder(this)
            .setTitle(if(expanded)"允许读取扩展健康摘要？" else "允许读取每日健康摘要？")
            .setMessage("「$label」\n$caller\n\n允许它按日期读取睡眠起止与时长、步数、活动分钟和最后同步时间。${extra}对方可持续读取，也可能自行处理或分享这些数据。可在 Band → 设备 → 数据管理中撤销。")
            .setPositiveButton("允许读取") { _,_ ->
                setResult(RESULT_OK, Intent().setData(target)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION))
                finish()
            }
            .setNegativeButton("取消") { _,_ -> finish() }
            .setOnCancelListener { finish() }.show()
    }
}

internal fun Snapshot.dailySummary(date:LocalDate,lastSync:Long,expanded:Boolean):Map<String,Any?> {
    val main=mainSleep
    val metrics=day.metrics
    val row=linkedMapOf<String,Any?>(
        "date" to date.toString(), "sleep_start_ms" to main?.start?.times(1000),
        "sleep_end_ms" to main?.end?.times(1000), "sleep_minutes" to main?.exactMinutes,
        "steps" to metrics["steps"]?.toLong(), "active_minutes" to metrics["active"]?.toLong(),
        "last_sync_ms" to lastSync.takeIf { it>0 }
    )
    if(!expanded) return row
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
    return row
}

/** Android enforces per-URI grants because the provider is not exported. No raw sensor access. */
class HealthProvider : ContentProvider() {
    companion object {
        val DAYS: Uri = Uri.parse("content://com.codezyu.band.health/days")
        val DAYS_V2: Uri = Uri.parse("content://com.codezyu.band.health/days-v2")
        val grantUris = setOf(DAYS,DAYS_V2)
    }

    override fun onCreate() = true
    override fun getType(uri: Uri) = if (uri in grantUris) "vnd.android.cursor.item/vnd.codezyu.band.day" else null
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
                       selectionArgs: Array<out String>?, sortOrder: String?): MatrixCursor {
        require(uri in grantUris)
        val day=selectionArgs?.singleOrNull()?.let(LocalDate::parse) ?: LocalDate.now()
        val store = HealthStore(requireNotNull(context))
        val row=store.load(day,1).dailySummary(day,store.lastSync,uri==DAYS_V2)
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

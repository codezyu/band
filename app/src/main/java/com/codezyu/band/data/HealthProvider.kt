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
        AlertDialog.Builder(this)
            .setTitle("允许读取每日健康摘要？")
            .setMessage("「$label」\n$caller\n\n允许它按日期读取睡眠起止与时长、步数、活动分钟和最后同步时间。对方可持续读取，也可能自行处理或分享这些数据。可在 Band → 设备 → 数据管理中撤销。")
            .setPositiveButton("允许读取") { _,_ ->
                setResult(RESULT_OK, Intent().setData(HealthProvider.DAYS)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION))
                finish()
            }
            .setNegativeButton("取消") { _,_ -> finish() }
            .setOnCancelListener { finish() }.show()
    }
}

/** Android enforces per-URI grants because the provider is not exported. No raw sensor access. */
class HealthProvider : ContentProvider() {
    companion object {
        val DAYS: Uri = Uri.parse("content://com.codezyu.band.health/days")
        private val columns = arrayOf("date","sleep_start_ms","sleep_end_ms","sleep_minutes",
            "steps","active_minutes","last_sync_ms")
    }

    override fun onCreate() = true
    override fun getType(uri: Uri) = if (uri == DAYS) "vnd.android.cursor.item/vnd.codezyu.band.day" else null
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
                       selectionArgs: Array<out String>?, sortOrder: String?): MatrixCursor {
        require(uri == DAYS)
        val day=selectionArgs?.singleOrNull()?.let(LocalDate::parse) ?: LocalDate.now()
        val store = HealthStore(requireNotNull(context))
        val snap=store.load(day,1)
        val main=snap.mainSleep
        val values = arrayOf<Any?>(day.toString(),main?.start?.times(1000),main?.end?.times(1000),
            main?.exactMinutes,snap.day.metrics["steps"]?.toLong(),snap.day.metrics["active"]?.toLong(),
            store.lastSync.takeIf { it>0 })
        val keys = projection?.map { columns.indexOf(it).also { index -> require(index>=0) } } ?: columns.indices.toList()
        return MatrixCursor(keys.map { columns[it] }.toTypedArray(),1).apply { addRow(keys.map { values[it] }) }
    }
    override fun insert(uri: Uri, values: ContentValues?): Uri = throw UnsupportedOperationException()
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException()
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException()
}

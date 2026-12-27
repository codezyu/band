package com.codezyu.band.data

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.CrossProcessCursorWrapper
import android.database.Cursor
import android.database.MatrixCursor
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import java.io.File

/** Separate opt-in on the existing, Android-protected summary URI. */
internal object Timeline {
    const val KEY="com.codezyu.band.health.TIMELINE"
    const val DAYPLAN="com.codezyu.dayplan"
    private val callback=Uri.parse("content://com.codezyu.dayplan.band")
    private val columns=arrayOf("t","metric","v","source","phase")

    private fun grants(ctx:Context)=ctx.getSharedPreferences("timeline-grants",Context.MODE_PRIVATE)

    fun allow(ctx:Context,caller:String,enabled:Boolean) {
        grants(ctx).edit().putBoolean(caller,enabled).apply()
    }

    fun allowed(ctx:Context,caller:String?)=caller!=null && grants(ctx).getBoolean(caller,false)

    private fun subscribed(ctx:Context):Boolean {
        if(!allowed(ctx,DAYPLAN)) return false
        val uid=try { ctx.packageManager.getPackageUid(DAYPLAN,0) }
        catch(_:PackageManager.NameNotFoundException) { return false }
        return ctx.checkUriPermission(HealthProvider.SUMMARY,-1,uid,Intent.FLAG_GRANT_READ_URI_PERMISSION)==
            PackageManager.PERMISSION_GRANTED
    }

    // Calls run on the sync/restore/revoke IO thread, outside BandCore's database lock.
    // Only a method name crosses this boundary. The recipient must query with its own grant.
    fun notifyDayplan(ctx:Context,method:String) {
        if(subscribed(ctx)) call(ctx,method)
    }

    fun revokeAll(ctx:Context) {
        val notify=subscribed(ctx)
        grants(ctx).edit().clear().apply()
        ctx.revokeUriPermission(HealthProvider.SUMMARY,Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if(notify) call(ctx,"revoked")
    }

    private fun call(ctx:Context,method:String) {
        try {
            ctx.contentResolver.call(callback,method,null,null)
        } catch(_:RuntimeException) {
            // A missing/unavailable consumer must not turn a committed sync into a failure.
        }
    }

    // Let Android page a large history through CursorWindows. No SQLite handle, file or
    // arbitrary query is shared with the caller. Sleep ranges are selected by their start.
    private const val QUERY="""
        SELECT t,metric,v,NULL AS source,NULL AS phase FROM points
        WHERE t>=? AND t<? AND metric IN
          ('steps','distance','energy','hr','rest','spo2','stress','hrv','score',
           'total_steps','total_distance','total_energy')
        UNION ALL
        SELECT start AS t,'stage' AS metric,end AS v,source,phase FROM stages
        WHERE start>=? AND start<?
        ORDER BY t,metric,source
    """

    fun query(store:HealthStore,args:Bundle,signal:CancellationSignal?):Cursor {
        val from=args.getLong("from_s",-1)
        val until=args.getLong("until_s",-1)
        require(from>=0 && until>=from)
        signal?.throwIfCanceled()
        return synchronized(BandCore) {
            val meta=Bundle().apply {
                putBoolean(KEY,true)
                putLong("last_sync_ms",store.lastSync)
                putLong("last_activity_check_ms",store.lastActivityCheck)
            }
            if(!File(store.file).exists()) return@synchronized MatrixCursor(columns,0).apply { extras=meta }
            val db=SQLiteDatabase.openDatabase(store.file,null,
                SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS)
            try {
                val bounds=arrayOf(from.toString(),until.toString())
                val rows=db.rawQuery(QUERY,bounds+bounds,signal)
                rows.extras=meta
                object:CrossProcessCursorWrapper(rows) {
                    override fun close() {
                        try { super.close() } finally { db.close() }
                    }
                }
            } catch(e:Throwable) {
                db.close()
                throw e
            }
        }
    }
}

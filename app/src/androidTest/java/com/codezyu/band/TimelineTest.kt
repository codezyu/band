package com.codezyu.band

import android.content.Context
import android.content.ContextWrapper
import android.os.Bundle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.codezyu.band.data.HealthProvider
import com.codezyu.band.data.HealthStore
import com.codezyu.band.data.Timeline
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class TimelineTest {
    private val app=InstrumentationRegistry.getInstrumentation().targetContext
    private val ctx=object:ContextWrapper(app){
        override fun getNoBackupFilesDir()=File(cacheDir,"timeline-test").apply { mkdirs() }
        override fun getSharedPreferences(name:String,mode:Int)=baseContext.getSharedPreferences("range-$name",mode)
    }
    private val store=HealthStore(ctx)
    private fun range(from:Long,until:Long)=Bundle().apply {
        putBoolean(Timeline.KEY,true)
        putLong("from_s",from)
        putLong("until_s",until)
    }

    @After fun cleanup(){
        File(ctx.noBackupFilesDir,"band.db").delete()
        ctx.getSharedPreferences("history",Context.MODE_PRIVATE).edit().clear().commit()
        ctx.getSharedPreferences("timeline-grants",Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test fun summaryDoesNotGrantTimeline(){
        val resolver=app.contentResolver
        val uri=HealthProvider.SUMMARY
        resolver.query(uri,null,null,arrayOf("1970-01-03"),null)!!.use {
            assertTrue(it.moveToFirst())
            assertEquals("1970-01-03",it.getString(0))
            assertFalse(it.extras.getBoolean(Timeline.KEY))
        }
        try {
            resolver.query(uri,null,range(0,1000),null)?.close()
            fail("summary reader gained access to minute records")
        } catch (_:SecurityException) {}
        Timeline.allow(ctx,"reader.one",true)
        assertTrue(Timeline.allowed(ctx,"reader.one"))
        assertFalse(Timeline.allowed(ctx,"reader.two"))
        assertFalse(Timeline.allowed(ctx,null))
        Timeline.allow(ctx,"reader.one",false)
        assertFalse(Timeline.allowed(ctx,"reader.one"))
    }

    @Test fun rangeReturnsOnlyHealthRecordsWithRawUnitsAndSleepSource(){
        Timeline.query(store,range(0,999),null).use {
            assertEquals(0,it.count)
            assertTrue(it.extras.getBoolean(Timeline.KEY))
            assertEquals(0L,it.extras.getLong("last_sync_ms"))
        }
        val batch=JSONObject("""{"points":[[99,"steps",2],[100,"energy",3456],[120,"total_steps",4567],
            [121,"total_energy",123],[150,"other",1],[160,"steps",3]],
            "stages":[[80,103,1,1],[110,190,3,2],[160,210,2,1]]}""")
        store.publish(batch,160000L,true)
        Timeline.query(store,range(100,160),null).use {
            assertArrayEquals(arrayOf("t","metric","v","source","phase"),it.columnNames)
            assertEquals(4,it.count)
            assertTrue(it.extras.getBoolean(Timeline.KEY))
            assertEquals(160000L,it.extras.getLong("last_activity_check_ms"))
            assertEquals(store.lastSync,it.extras.getLong("last_sync_ms"))
            assertTrue(it.moveToFirst())
            assertEquals(100L,it.getLong(0))
            assertEquals("energy",it.getString(1))
            assertEquals(3456L,it.getLong(2))
            assertTrue(it.isNull(3) && it.isNull(4))
            assertTrue(it.moveToNext())
            assertEquals("stage",it.getString(1))
            assertEquals(110L,it.getLong(0))
            assertEquals(190L,it.getLong(2))
            assertEquals(2,it.getInt(3))
            assertEquals(3,it.getInt(4))
            assertTrue(it.moveToNext())
            assertEquals("total_steps",it.getString(1))
            assertEquals(4567L,it.getLong(2))
            assertTrue(it.moveToNext())
            assertEquals("total_energy",it.getString(1))
            assertEquals(123L,it.getLong(2))
        }
    }

    @Test fun readsBeyondOneCursorWindowWithoutTruncation(){
        val points=JSONArray()
        repeat(28000) { points.put(JSONArray().put(60L*it).put("steps").put(it)) }
        store.ingest(JSONObject().put("points",points))
        Timeline.query(store,range(0,28_000L*60),null).use {
            var n=0
            while(it.moveToNext()){
                assertEquals(n.toLong()*60,it.getLong(0))
                assertEquals(n++,it.getInt(2))
            }
            assertEquals(28000,n)
        }
    }
}

package com.codezyu.band

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.codezyu.band.data.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
class DeviceTest {
    private val app get()=InstrumentationRegistry.getInstrumentation().targetContext
    @Test fun nativeStoreAndReplay(){
        val file=File.createTempFile("band-test-", ".db",app.cacheDir)
        try {
            repeat(2){
                BandCore.run(file.path,"ingest","""{"minutes":[[100000,"4200074b"]],"stages":[[86100,86600,1,1],[86600,86800,4,2]]}""")
            }
            val snap=Snapshot.read(BandCore.run(file.path,"dashboard","[86400,172800]"))
            assertEquals(7,snap.day.metrics["steps"])
            assertEquals(75,snap.day.metrics["hr"])
            assertEquals(8L,snap.mainSleep!!.exactMinutes)
            assertEquals(200,snap.mainSleep!!.awake)
        }finally{file.delete()}
    }
    @Test fun readOnlyProvider(){
        app.contentResolver.query(HealthProvider.DAYS,null,null,arrayOf("1970-01-03"),null)!!.use {
            assertTrue(it.moveToFirst())
            assertEquals(7,it.columnCount)
            assertEquals("1970-01-03",it.getString(0))
            assertTrue(it.isNull(it.getColumnIndexOrThrow("steps")))
        }
    }

    @Test fun summaryVersionsKeepTheOriginalContractAndRespectMissingData(){
        val file=File.createTempFile("summary-", ".db",app.cacheDir)
        val date=LocalDate.of(1970,1,2)
        try {
            val fixture="""{"points":[[85901,"hr",60],[86400,"hr",61],[88700,"hr",99],
                [86430,"rest",55],[86490,"rest",56],[86460,"hrv",42],[87000,"stress",35],
                [90200,"spo2",98],[87000,"energy",13],[87300,"energy",12],[87500,"total_energy",220]],
                "stages":[[85800,86400,3,2],[86400,86700,1,2],[86700,87000,2,2],[87000,87060,4,2],
                [87060,87120,1,2],[110000,110900,5,1]]}"""
            BandCore.run(file.path,"ingest",fixture)
            val snap=Snapshot.read(BandCore.run(file.path,"dashboard","[86400,172800]"))
            val basic=snap.dailySummary(date,42,false)
            val extra=snap.dailySummary(date,42,true)
            assertEquals(7,basic.size)
            assertEquals(basic.entries.toList(),extra.entries.take(7))
            assertEquals(listOf(56L,61L,35L,42L,98L,10L,6L,5L,1L,15L,220L),extra.values.drop(7))
            val empty=Snapshot.read(BandCore.run(file.path,"dashboard","[172800,259200]"))
            assertTrue(empty.dailySummary(date.plusDays(1),0,true).values.drop(1).all { it==null })
        }finally { file.delete() }
        app.contentResolver.query(HealthProvider.DAYS_V2,null,null,arrayOf("1970-01-03"),null)!!.use {
            assertEquals(18,it.columnCount)
            assertTrue(it.moveToFirst())
            assertTrue(it.isNull(it.getColumnIndexOrThrow("hrv_avg_ms")))
        }
    }

    /** Only runs when explicitly selected on a disposable emulator. No samples are bundled with Band. */
    @Test fun screenshots(){
        if (InstrumentationRegistry.getArguments().getString("screenshots")!="yes") return
        val start=LocalDate.now().start()
        val points=JSONArray()
        val phases=JSONArray()
        for (d in 0 until 30){
            val t=start-d*86400
            for (i in 0 until 1440 step 10){
                val a=t+i*60
                val hr=if(i<420) 54+(i%11) else 65+(i*7%25)
                points.put(JSONArray().put(a).put("hr").put(hr))
                points.put(JSONArray().put(a).put("rest").put(55+d%5))
                points.put(JSONArray().put(a).put("spo2").put(96+(i%5+1)%4))
                points.put(JSONArray().put(a).put("stress").put(23+i%21))
                points.put(JSONArray().put(a).put("steps").put(if(i<450)0 else i%157))
                points.put(JSONArray().put(a).put("energy").put(if(i<450)0 else i%8))
                points.put(JSONArray().put(a).put("distance").put(if(i<450)0 else i%121))
            }
            var a=t-1800L-d%5*600
            for((k,duration) in listOf(1 to 35,3 to 57,1 to 31,2 to 23,1 to 62,3 to 40,4 to 8,
                    1 to 40,2 to 30,1 to 27,3 to 28,2 to 39,1 to 26+d%7*4)){
                val b=a+duration*60
                phases.put(JSONArray().put(a).put(b).put(k).put(2))
                a=b
            }
            points.put(JSONArray().put(a).put("hrv").put(53+d%16))
        }
        HealthStore(app).ingest(JSONObject().put("points",points).put("stages",phases))
    }
}

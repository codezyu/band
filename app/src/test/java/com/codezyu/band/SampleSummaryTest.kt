package com.codezyu.band

import com.codezyu.band.data.*
import com.codezyu.band.ui.sampleValue
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class SampleSummaryTest {
    @Test fun minuteAndHourlyEnergyLabelsRetainFractionalKcal(){
        assertEquals("3.456",sampleValue("energy",3456))
        assertEquals("0.005",sampleValue("energy",5))
        assertEquals("123.456",sampleValue("energy",123456))
        assertEquals("1",sampleValue("energy",1000))
        assertEquals("250",sampleValue("steps",250))
    }

    private val date=LocalDate.of(2026,12,26)
    private val start=date.start()
    private fun snapshot(vararg samples:Point)=Snapshot(
        listOf(Day(date,start,mapOf("steps" to 9876),0,0)),emptyList(),samples.toList()
    )

    @Test fun distinctTimestampsAndUnchangedOriginalColumns(){
        val data=snapshot(
            Point(start+500,"hr",75),Point(start+40,"hr",65),
            Point(start+300,"steps",7),Point(start+420,"steps",0),
            Point(start+540,"energy",0),Point(start+600,"distance",10),
            Point(start+800,"total_steps",9876),Point(start+900,"rest",60)
        )
        val lastSync=(start+1234)*1000
        val original=data.dailySummary(date,lastSync)
        val updated=data.dailySummary(date,lastSync,true)
        assertEquals(18,original.size)
        assertEquals(22,updated.size)
        assertEquals(original.entries.toList(),updated.entries.take(18))
        assertEquals(listOf("latest_hr_bpm","latest_hr_ms","last_step_minute_ms","activity_sample_ms"),
            updated.keys.drop(18))
        assertEquals(75L,updated["latest_hr_bpm"])
        assertEquals((start+500)*1000,updated["latest_hr_ms"])
        assertEquals((start+300)*1000,updated["last_step_minute_ms"])
        assertEquals((start+600)*1000,updated["activity_sample_ms"])
    }

    @Test fun dailyTotalsSleepsAndSyncTimesAreNotSamples(){
        val data=snapshot(Point(start-1,"hr",52),Point(start-1,"steps",7),
            Point(start,"hr",255),Point(start+5,"hr",0),Point(start+10,"total_energy",240),
            Point(start+20,"total_steps",2000),Point(date.plusDays(1).start(),"hr",70))
        assertTrue(data.dailySummary(date,1234,true).values.drop(18).all {it==null})
    }

    @Test fun zeroStepsAreAnActivitySampleOnly(){
        val row=snapshot(Point(start,"steps",0)).dailySummary(date,0,true)
        assertNull(row["last_step_minute_ms"])
        assertEquals(start*1000,row["activity_sample_ms"])
        assertNull(row["latest_hr_ms"])
    }
}

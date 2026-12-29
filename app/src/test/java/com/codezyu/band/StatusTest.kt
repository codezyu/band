package com.codezyu.band

import com.codezyu.band.ui.Page
import com.codezyu.band.ui.statusFor
import org.junit.Assert.*
import org.junit.Test

class StatusTest {
    @Test fun savedFaceErrorsNeverReplaceFindOrSyncResults(){
        val state=BandState(message="手环已回应，查找结束",edits=DeviceEdits(failures=mapOf(
            "读取表盘" to "27/02","安装表盘" to "100004","读取闹钟" to "超时")))
        assertEquals(state.message to false,state.statusFor(Page.DEVICE))
        assertEquals("同步完成" to false,state.copy(message="同步完成").statusFor(Page.SLEEP))
        assertEquals("查找未确认" to true,state.copy(message="查找未确认",failed=true).statusFor(Page.DEVICE))
        val faces=state.statusFor(Page.FACES)
        assertTrue(faces.second)
        assertTrue(faces.first.contains("100004"))
        assertFalse(faces.first.contains("闹钟"))
        assertFalse(state.statusFor(Page.ALARMS).first.contains("表盘"))
    }
}

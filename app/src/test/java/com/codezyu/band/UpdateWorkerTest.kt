package com.codezyu.band

import androidx.work.Data
import androidx.work.WorkInfo
import androidx.work.workDataOf
import com.codezyu.band.update.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.io.IOException
import java.util.UUID

class UpdateWorkerTest {
    private val release=Release("2.0.0",20000,"https://github.com/codezyu/band/releases/download/v2.0.0/Band-v2.0.0.apk",
        5300000,"a".repeat(64),"新".repeat(2000),12345678901L)
    private val version="installed-${BuildConfig.VERSION_CODE}"
    private fun work(state:WorkInfo.State,output:Data=Data.EMPTY,source:DownloadSource?=null,progress:Int=-1)=
        WorkInfo(UUID.randomUUID(),state,setOfNotNull(version,source?.name),output,workDataOf("percent" to progress))

    @Test fun navigationCanRestoreTheCurrentSourceAndProgress()=runBlocking {
        val check=work(WorkInfo.State.RUNNING).updateState { error("No file during check") }
        assertTrue(check.running && check.summary.contains("查询"))
        for(source in DownloadSource.entries){
            val running=work(WorkInfo.State.RUNNING,source=source,progress=47)
            val page=running.updateState { error("No installer while downloading") }
            assertEquals(page,running.updateState { null })
            assertTrue(page.running && page.summary.contains("47%"))
            assertEquals(source==DownloadSource.ACCELERATED,page.summary.contains("加速"))
            assertNull(page.apk)
        }
    }

    @Test fun completedDownloadRechecksTheCacheWithoutAnotherNetworkRequest()=runBlocking {
        val data=release.asUpdateData()
        assertEquals(release,data.updateRelease())
        val job=work(WorkInfo.State.SUCCEEDED,data,DownloadSource.GITHUB)
        val apk=File("Band.apk")
        assertEquals(apk,job.updateState { assertEquals(release,it);apk }.apk)
        val evicted=job.updateState { null }
        assertEquals(release,evicted.release)
        assertNull(evicted.apk)
        val invalid=job.updateState { throw IOException("安装包的版本或签名不匹配") }
        assertNull(invalid.apk)
        assertTrue(invalid.failed && invalid.message.contains("签名"))
    }

    @Test fun failureKeepsTheAlternativeDownloadAndUpgradeHidesOldResults()=runBlocking {
        val reason=updateError(IOException("offline"),DownloadSource.ACCELERATED)
        val failure=Data.Builder().putAll(release.asUpdateData()).putString("error",reason).build()
        val page=work(WorkInfo.State.FAILED,failure).updateState { error("Failed file") }
        assertTrue(page.failed && !page.running && page.message.contains("GitHub 原始下载"))
        assertEquals(release,page.release)
        val old=WorkInfo(UUID.randomUUID(),WorkInfo.State.SUCCEEDED,setOf("installed-1"),release.asUpdateData())
        assertEquals(UpdateState(),old.updateState { error("Old version") })
        assertNull(work(WorkInfo.State.SUCCEEDED).updateState { error("No release") }.release)
    }
}

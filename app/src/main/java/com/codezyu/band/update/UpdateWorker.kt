package com.codezyu.band.update

import android.content.Context
import android.os.Build
import androidx.work.*
import com.codezyu.band.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.map
import java.io.File
import java.io.IOException

private const val UPDATE_WORK="band-app-update"
private const val PROGRESS="percent"
private const val ERROR="error"
private val versionTag="installed-${BuildConfig.VERSION_CODE}"

// Only the selected public release crosses the worker boundary. No pairing or health state.
internal fun Release.asUpdateData()=workDataOf(
    "version" to version,"code" to code,"url" to url,"size" to size,
    "digest" to digest,"notes" to notes,"assetId" to assetId
)

internal fun Data.updateRelease():Release? {
    val version=getString("version") ?: return null
    return Release(version,getInt("code",0),getString("url") ?: return null,
        getLong("size",0),getString("digest").orEmpty(),getString("notes").orEmpty(),getLong("assetId",0))
}

internal fun updateError(error:Exception,source:DownloadSource?):String {
    val message=when {
        error is IOException && error.message?.any { it.code>255 }==true -> error.message!!
        source==DownloadSource.ACCELERATED -> "加速下载失败"
        error is IOException -> "连接 GitHub 失败，请检查网络后重试。"
        else -> "无法完成更新，请重试。"
    }
    return if(source==DownloadSource.ACCELERATED) "$message，可改用 GitHub 原始下载。" else message
}

private fun Set<String>.source()=DownloadSource.entries.firstOrNull { it.name in this }

class UpdateWorker(ctx:Context,params:WorkerParameters):CoroutineWorker(ctx,params) {
    override suspend fun doWork():Result {
        if(versionTag !in tags)return Result.success()
        val source=tags.source()
        val release=inputData.updateRelease()
        return try {
            if(source==null) {
                val latest=checkLatest()
                Result.success(latest?.asUpdateData() ?: Data.EMPTY)
            } else {
                if(release==null || release.code<=BuildConfig.VERSION_CODE)return Result.success()
                var previous=-1
                download(applicationContext,release,source){ percent->
                    if(percent!=previous){
                        previous=percent
                        setProgressAsync(workDataOf(PROGRESS to percent))
                    }
                }
                Result.success(inputData)
            }
        } catch(e:CancellationException) {
            throw e
        } catch(e:Exception) {
            // Preserve the release after a failed transfer so the other route stays available.
            Result.failure(Data.Builder().putAll(inputData).putString(ERROR,updateError(e,source)).build())
        }
    }
}

internal fun enqueueUpdate(context:Context,release:Release?=null,source:DownloadSource?=null){
    val request=OneTimeWorkRequestBuilder<UpdateWorker>().addTag(versionTag).apply {
        if(release!=null && source!=null) {
            setInputData(release.asUpdateData())
            addTag(source.name)
        }
        if(Build.VERSION.SDK_INT>=31) setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
    }.build()
    WorkManager.getInstance(context).enqueueUniqueWork(UPDATE_WORK,ExistingWorkPolicy.KEEP,request)
}

internal data class UpdateState(
    val running:Boolean=false,
    val progress:Int?=null,
    val message:String="",
    val release:Release?=null,
    val apk:File?=null,
    val failed:Boolean=false
) {
    val status get()=if(progress==null) message else "$message $progress%"
    val summary get()=when {
        running -> status
        failed -> "更新未完成，点按查看"
        apk!=null -> "Band ${release?.version} 已下载，待安装"
        release!=null -> "发现新版本 ${release.version}"
        else -> "Band ${BuildConfig.VERSION_NAME}"
    }
}

internal suspend fun WorkInfo.updateState(cached:suspend (Release)->File?):UpdateState {
    if(versionTag !in tags)return UpdateState()
    if(!state.isFinished){
        val source=tags.source()
        val percent=progress.getInt(PROGRESS,-1).takeIf { it>=0 }
        val message=when {
            state!=WorkInfo.State.RUNNING -> if(source==null)"等待检查更新…" else "等待后台下载…"
            source==null -> "正在查询 GitHub…"
            percent==100 -> "正在校验安装包和签名…"
            source==DownloadSource.ACCELERATED -> "正在加速下载"
            else -> "正在从 GitHub 下载"
        }
        return UpdateState(true,percent,message)
    }
    val release=outputData.updateRelease()
    if(state!=WorkInfo.State.SUCCEEDED) return UpdateState(failed=true,
        message=outputData.getString(ERROR) ?: "更新已中断，请重试。",release=release)
    if(release==null)return UpdateState(message="当前已是最新版本")
    // Page re-entry only inspects a local file, even after the process was reclaimed.
    return try {
        val apk=cached(release)
        val message=if(apk==null)"发现新版本" else "已下载，安装包和签名校验通过"
        UpdateState(message=message,release=release,apk=apk)
    } catch(e:CancellationException){
        throw e
    } catch(e:Exception){
        UpdateState(message=updateError(e,null),release=release,failed=true)
    }
}

internal fun updates(context:Context)=WorkManager.getInstance(context)
    .getWorkInfosForUniqueWorkFlow(UPDATE_WORK).map { jobs->
        jobs.firstOrNull { versionTag in it.tags }?.updateState { cachedUpdate(context,it) } ?: UpdateState()
    }

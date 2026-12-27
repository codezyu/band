@file:Suppress("DEPRECATION")
package com.codezyu.band.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import com.codezyu.band.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ensureActive
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.URL
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

internal const val ACCELERATOR_HOST="gh-proxy.com"
internal enum class DownloadSource { GITHUB, ACCELERATED }

data class Release(val version:String,val code:Int,val url:String,val size:Long,val digest:String,val notes:String,
                   val assetId:Long) {
    val acceleratedUrl get()="https://$ACCELERATOR_HOST/$url"
    val downloadUrls:List<String> get() = if (assetId>0) listOf(
        "https://api.github.com/repos/$repo/releases/assets/$assetId",url
    ) else listOf(url)
}
private const val repo="codezyu/band"
private const val latest="https://api.github.com/repos/$repo/releases/latest"
private val versionSyntax=Regex("""v(\d+)\.(\d{1,2})\.(\d{1,2})""")

fun parseRelease(json:String,current:Int):Release? {
    val info=JSONObject(json)
    if (info.optBoolean("draft") || info.optBoolean("prerelease")) return null
    val tag=info.getString("tag_name")
    val (major,minor,patch)=versionSyntax.matchEntire(tag)?.destructured
        ?: throw IOException("无法识别版本号")
    val code=major.toInt()*10000+minor.toInt()*100+patch.toInt()
    if(code<=current) return null
    val files=info.getJSONArray("assets")
    val filename="Band-$tag.apk"
    val file=(0 until files.length()).map { files.getJSONObject(it) }.firstOrNull { it.optString("name")==filename }
        ?: throw IOException("新版本尚未提供安装包")
    val url="https://github.com/$repo/releases/download/$tag/$filename"
    if(file.getString("browser_download_url")!=url) throw IOException("安装包地址与发布仓库不一致")
    val notes=info.optString("body").lineSequence()
        .filterNot { it.trimStart().startsWith("[加速下载](") }.joinToString("\n").trim().take(2000)
    return Release(tag.removePrefix("v"),code,url,file.getLong("size"),
        file.optString("digest").removePrefix("sha256:"),notes,
        file.optLong("id",0L))
}

internal fun allowedUpdateUrl(address:URL,source:DownloadSource):Boolean {
    val host=address.host.lowercase()
    return address.protocol=="https" && (host=="api.github.com" || host=="github.com" ||
        host.endsWith(".githubusercontent.com") ||
        (source==DownloadSource.ACCELERATED && host==ACCELERATOR_HOST))
}

/** No application data is passed to this module. Only opened by explicit update actions. */
private fun <T> updateRequest(url:String,source:DownloadSource,block:(HttpsURLConnection)->T):T {
    var address=URL(url)
    repeat(5){
        if(!allowedUpdateUrl(address,source)) throw IOException("更新地址无效")
        val service=if(address.host.equals(ACCELERATOR_HOST,true)) "加速服务" else "GitHub"
        val c=address.openConnection() as HttpsURLConnection
        try {
            c.instanceFollowRedirects=false
            c.useCaches=false
            c.connectTimeout=15000
            c.readTimeout=30000
            c.setRequestProperty("User-Agent","Band-Android")
            if (address.host=="api.github.com" && address.path.startsWith("/repos/$repo/releases/assets/"))
                c.setRequestProperty("Accept","application/octet-stream")
            when(val code=c.responseCode) {
                200 -> return block(c)
                301,302,303,307,308 -> address=URL(address,c.getHeaderField("Location"))
                403,429 -> throw IOException("${service} 请求受限，请稍后重试")
                404 -> throw IOException("暂未找到发布版本")
                else -> throw IOException("${service} 返回 $code")
            }
        } finally { c.disconnect() }
    }
    throw IOException("下载跳转次数过多")
}

suspend fun checkLatest()=withContext(Dispatchers.IO){
    updateRequest(latest,DownloadSource.GITHUB){c->
        c.inputStream.bufferedReader().use { parseRelease(it.readText(),BuildConfig.VERSION_CODE) }
    }
}

internal fun hashOf(file: File): String {
    val hash = MessageDigest.getInstance("SHA-256")
    file.inputStream().buffered().use { input ->
        val b=ByteArray(65536)
        while(true){
            val n=input.read(b)
            if(n<0) break
            hash.update(b,0,n)
        }
    }
    return hash.digest().joinToString("") { "%02x".format(it) }
}

// A permission screen can recreate the activity. Reuse only the verified, matching download.
suspend fun cachedUpdate(context: Context, release: Release):File? = withContext(Dispatchers.IO) {
    val apk=File(context.cacheDir,"updates/Band.apk")
    if(!apk.isFile || apk.length()!=release.size || hashOf(apk)!=release.digest) return@withContext null
    verifyPackage(context,apk,release)
    apk
}

internal fun transfer(release:Release,tmp:File,source:DownloadSource=DownloadSource.GITHUB,
                      fetch:(String, File)->Unit){
    val routes=when(source){
        DownloadSource.GITHUB -> release.downloadUrls
        DownloadSource.ACCELERATED -> listOf(release.acceleratedUrl)
    }
    for((i,url) in routes.withIndex()){
        try {
            fetch(url,tmp)
            if(tmp.length()!=release.size || hashOf(tmp)!=release.digest)
                throw IOException("安装包校验失败，请重新下载")
            return
        } catch(e:IOException){
            tmp.delete()
            if (i==routes.lastIndex) throw e
        }
    }
}

internal suspend fun download(context:Context,release:Release,source:DownloadSource,
                              progress:(Int)->Unit)=withContext(Dispatchers.IO){
    val folder=File(context.cacheDir,"updates").apply { mkdirs() }
    val tmp=File.createTempFile("download-", ".part",folder)
    val apk=File(folder,"Band.apk")
    try {
        transfer(release,tmp,source){url,target->
            ensureActive()
            progress(0)
            updateRequest(url,source){c->
                c.inputStream.use { input -> target.outputStream().buffered().use { out ->
                    val b=ByteArray(65536)
                    var total=0L
                    while(true){
                        ensureActive()
                        val length=input.read(b)
                        if(length<0) break
                        out.write(b,0,length)
                        total+=length
                        if(release.size>0) progress((total*100/release.size).toInt())
                    }
                }}
            }
        }
        if(!tmp.renameTo(apk)) throw IOException("无法写入安装包")
        verifyPackage(context,apk,release)
        apk
    } finally {tmp.delete()}
}

internal fun verifyPackage(context:Context, apk:File, release:Release) {
    val pm=context.packageManager
    val info=pm.getPackageArchiveInfo(apk.path,PackageManager.GET_SIGNATURES)
    val installed=pm.getPackageInfo(context.packageName,PackageManager.GET_SIGNATURES)
    if(info==null || info.packageName!=context.packageName || info.versionCode!=release.code ||
        info.versionCode<=installed.versionCode || info.signatures.isNullOrEmpty() ||
        !info.signatures.contentEquals(installed.signatures)) throw IOException("安装包的版本或签名不匹配")
}

fun requestInstall(context:Context, apk:File) {
    if(!context.packageManager.canRequestPackageInstalls()){
        context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:${context.packageName}")))
        return
    }
    val uri=FileProvider.getUriForFile(context,"${context.packageName}.updates",apk)
    context.startActivity(Intent(Intent.ACTION_VIEW)
        .setDataAndType(uri,"application/vnd.android.package-archive")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
}

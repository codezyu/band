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
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.URL
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

data class Release(val version:String,val code:Int,val url:String,val size:Long,val digest:String,val notes:String)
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
    return Release(tag.removePrefix("v"),code,url,file.getLong("size"),
        file.optString("digest").removePrefix("sha256:"),info.optString("body").trim().take(2000))
}

/** No application data is passed to this module. Only opened by explicit update actions. */
private fun <T> github(url:String,block:(HttpsURLConnection)->T):T {
    var address=URL(url)
    repeat(5){
        val host=address.host.lowercase()
        if(address.protocol!="https" || !(host in setOf("api.github.com","github.com") || host.endsWith(".githubusercontent.com")))
            throw IOException("更新地址无效")
        val c=address.openConnection() as HttpsURLConnection
        try {
            c.instanceFollowRedirects=false
            c.useCaches=false
            c.connectTimeout=15000
            c.readTimeout=30000
            c.setRequestProperty("User-Agent","Band-Android")
            when(val code=c.responseCode) {
                200 -> return block(c)
                301,302,303,307,308 -> address=URL(address,c.getHeaderField("Location"))
                403,429 -> throw IOException("GitHub 请求受限，请稍后重试")
                404 -> throw IOException("暂未找到发布版本")
                else -> throw IOException("GitHub 返回 $code")
            }
        } finally { c.disconnect() }
    }
    throw IOException("下载跳转次数过多")
}

suspend fun checkLatest()=withContext(Dispatchers.IO){
    github(latest){c->c.inputStream.bufferedReader().use { parseRelease(it.readText(),BuildConfig.VERSION_CODE) }}
}

suspend fun download(context: Context,release: Release,progress:(Int)->Unit)=withContext(Dispatchers.IO){
    val folder=File(context.cacheDir,"updates").apply { mkdirs() }
    val tmp=File(folder,"download.part")
    val apk=File(folder,"Band.apk")
    try {
        val hash=MessageDigest.getInstance("SHA-256")
        github(release.url){c->
            c.inputStream.use { input -> tmp.outputStream().buffered().use { out ->
                val b=ByteArray(65536)
                var total=0L
                while(true){
                    val length=input.read(b)
                    if(length<0) break
                    hash.update(b,0,length)
                    out.write(b,0,length)
                    total+=length
                    if(release.size>0) progress((total*100/release.size).toInt())
                }
            }}
        }
        val digest=hash.digest().joinToString("") { "%02x".format(it) }
        if(tmp.length()!=release.size || digest!=release.digest) throw IOException("安装包校验失败，请重新下载")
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

package com.codezyu.band.transfer

import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.codezyu.band.BandApp
import com.codezyu.band.BuildConfig
import com.codezyu.band.data.BandCore
import com.codezyu.band.data.HealthStore
import com.codezyu.band.ui.BandTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.OutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal const val DAYPLAN="com.codezyu.dayplan"
private const val DAYPLAN_CERT="8920794ae207fee1660e9ee1ed0091d85e85ed3a7c5bd9d6f8b0ebd0a51e33be"
private const val DAYPLAN_ANDROID_8_CERT="6259721b9c312e0d1aac3a48924d37132ef54427a5e73144af64d51d2e892058"

@Suppress("DEPRECATION")
internal fun Context.trustedDayplan(caller:String?,output:Uri?):Boolean {
    if(caller!=DAYPLAN || output?.scheme!="content" || output.authority!="$DAYPLAN.band.import" ||
        output.path!="/incoming/band.zip") return false
    return runCatching {
        // Dayplan's V3 lineage rotates at API 28. GET_SIGNATURES otherwise returns its oldest signer.
        val signature=if(Build.VERSION.SDK_INT>=28)
            packageManager.getPackageInfo(caller,PackageManager.GET_SIGNING_CERTIFICATES)
                .signingInfo!!.apkContentsSigners.single()
        else packageManager.getPackageInfo(caller,PackageManager.GET_SIGNATURES).signatures!!.single()
        val digest=MessageDigest.getInstance("SHA-256").digest(signature.toByteArray())
            .joinToString("") { (it.toInt() and 255).toString(16).padStart(2,'0') }
        val expected=if(Build.VERSION.SDK_INT>=28) DAYPLAN_CERT else DAYPLAN_ANDROID_8_CERT
        digest==expected || (BuildConfig.DEBUG && packageManager.checkSignatures(packageName,caller)==PackageManager.SIGNATURE_MATCH)
    }.getOrDefault(false)
}

/** Never put a pairing secret in an intent, shared storage or an exported backup. */
internal fun writeDayplanTransfer(ctx:Context,store:HealthStore,output:OutputStream) {
    val copy=File.createTempFile("transfer-",".db",ctx.noBackupFilesDir)
    try {
        BandCore.run(store.file,"sqlite",copy.path)
        ZipOutputStream(output.buffered()).use { zip ->
            fun put(name:String,write:()->Unit){
                zip.putNextEntry(ZipEntry(name))
                write()
                zip.closeEntry()
            }
            val prefs=JSONObject()
            for(group in listOf("device","preferences","history","forwarding","face-titles")){
                val values=JSONObject()
                for((key,value) in ctx.getSharedPreferences(group,Context.MODE_PRIVATE).all){
                    if(group=="preferences" && key=="handedOff") continue
                    val field=when(value){
                        is Set<*> -> JSONArray().put("set").put(JSONArray(value))
                        is Long -> JSONArray().put("long").put(value)
                        is Int -> JSONArray().put("int").put(value)
                        is String -> JSONArray().put("string").put(value)
                        is Boolean -> JSONArray().put("boolean").put(value)
                        is Float -> JSONArray().put("float").put(value.toDouble())
                        else -> error("无法读取本机偏好")
                    }
                    values.put(key,field)
                }
                prefs.put(group,values)
            }
            put("band.db"){copy.inputStream().use { it.copyTo(zip) }}
            for(group in listOf("face-covers","face-photos")){
                for(file in File(ctx.noBackupFilesDir,group).listFiles().orEmpty()){
                    if(file.isFile && file.extension=="png")
                        put("$group/${file.name}"){file.inputStream().use { it.copyTo(zip) }}
                }
            }
            put("settings.json"){zip.write(prefs.toString().toByteArray())}
            put("complete"){zip.write("band-1".toByteArray())}
        }
    } finally { copy.delete() }
}

class DayplanTransferActivity:ComponentActivity(){
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        val uri=intent.data
        if(uri==null || !trustedDayplan(callingPackage,uri)){
            setResult(Activity.RESULT_CANCELED)
            finish()
            return
        }
        val band=(application as BandApp).band
        setContent {
            BandTheme {
                val state by band.state.collectAsStateWithLifecycle()
                var writing by remember { mutableStateOf(false) }
                var error by remember { mutableStateOf(false) }
                val scope=rememberCoroutineScope()
                BackHandler(writing){}
                Surface(Modifier.fillMaxSize()){
                    Column(Modifier.safeDrawingPadding().padding(24.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement=Arrangement.spacedBy(18.dp)){
                        Text("将手环迁移到日序",style=MaterialTheme.typography.headlineSmall)
                        Text("允许日序在这台手机上接管手环连接，并接收配对凭据、健康与睡眠记录、设备偏好、通知转发选择和本机表盘图片。")
                        Text("资料通过本机一次性交接，不上传云端。交接完成后 Band 会停止连接和自动同步，原数据仍在。系统权限需要在日序中单独授予。")
                        if(state.occupied || state.scanning) Text("请等当前手环操作结束。")
                        if(error) Text("交接未完成。请检查可用空间后重试，原记录已保留。",color=MaterialTheme.colorScheme.error)
                        if(writing) LinearProgressIndicator(Modifier.fillMaxWidth())
                        Button(onClick={
                            writing=true
                            error=false
                            scope.launch {
                                try{
                                    band.transfer(uri)
                                    setResult(Activity.RESULT_OK)
                                    finish()
                                } catch(e:CancellationException){throw e}
                                catch(_:Exception){error=true;writing=false}
                            }
                        },enabled=!writing && !state.occupied && !state.scanning,modifier=Modifier.fillMaxWidth()){
                            Text(if(writing)"正在交接…" else "允许迁移并交给日序")
                        }
                        TextButton({finish()},enabled=!writing){ Text("暂不迁移") }
                    }
                }
            }
        }
    }
}

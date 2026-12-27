package com.codezyu.band.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.codezyu.band.Band
import com.codezyu.band.BandState
import com.codezyu.band.weather.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable fun WeatherPage(band:Band,device:BandState,refresh:()->Unit){
    val ctx=LocalContext.current
    val weather=band.weather
    val state by weather.state.collectAsStateWithLifecycle()
    var foreground by remember { mutableStateOf(ctx.hasWeatherLocation()) }
    var background by remember { mutableStateOf(ctx.hasBackgroundWeatherLocation()) }
    var denied by remember { mutableStateOf(false) }
    LifecycleResumeEffect(ctx) {
        foreground=ctx.hasWeatherLocation()
        background=ctx.hasBackgroundWeatherLocation()
        onPauseOrDispose {}
    }
    fun settings()=ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:${ctx.packageName}")))
    fun enable(){
        denied=false
        weather.enable(true)
        refresh()
    }
    val location=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){ allowed->
        foreground=allowed
        if(allowed) enable() else denied=true
    }
    val always=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){ background=it }
    CardBox(padding=0){
        LineItem("同步当前位置天气","随同步更新气温和预报",Icons.Rounded.WbSunny,tail={
            Switch(state.enabled,{ on->
                if(!on) weather.enable(false)
                else if(ctx.hasWeatherLocation()) enable()
                else location.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
            })
        })
        if(denied || (state.enabled && !foreground)){
            DividerLine()
            LineItem("位置权限","请允许大致位置，再开启天气同步",Icons.Rounded.LocationOn,click=::settings)
        } else if(state.enabled && Build.VERSION.SDK_INT>=29){
            DividerLine()
            LineItem("后台定位",if(background)"已允许，点按管理" else "仅在使用时定位 · 点按设置",
                Icons.Rounded.LocationOn,click={
                    if(Build.VERSION.SDK_INT==29 && !background) always.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                    else settings()
                })
        }
    }
    Caption("每次更新时，Band 将大致经纬度保留两位小数发给 Open-Meteo。不持续定位，不保存坐标，不发送健康记录。")
    if(state.enabled && foreground){
        if(!background) Caption("如需锁屏更新，请点「后台定位」，在权限设置中选择「位置 → 始终允许」。仅在前台使用也可以。",color=accent)
        if(device.busy || device.failed) Status(device)
        CardBox {
            val data=state.data
            if(data!=null){
                val at=Instant.ofEpochSecond(data.now.time.toLong()).atZone(ZoneId.systemDefault())
                Row(verticalAlignment=Alignment.CenterVertically){
                    Text(data.summary,Modifier.weight(1f),fontWeight=FontWeight.Bold,fontSize=24.sp,color=ink)
                    Caption(at.format(DateTimeFormatter.ofPattern("MM/dd HH:mm")))
                }
                Caption("今日 ${data.today.low}° 至 ${data.today.high}°",Modifier.padding(top=6.dp))
            }
            if(state.loading) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top=10.dp))
            if(state.message.isNotBlank()) Caption(state.message,Modifier.padding(vertical=10.dp),accent)
            Primary("立即更新天气",!state.loading && !device.occupied,Icons.Rounded.Refresh,refresh)
        }
        if(device.period==0) Caption("定时同步已关闭。可在「设备 → 同步方式」设置更新间隔。")
        else Caption("约每 ${device.period} 小时随定时同步更新。温度使用摄氏度，表盘需支持天气显示。")
    }
    val links=LocalUriHandler.current
    TextButton({links.openUri("https://open-meteo.com/")}){Text("天气数据由 Open-Meteo 提供 · CC BY 4.0")}
}

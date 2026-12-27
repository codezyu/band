package com.codezyu.band.ui

import android.app.TimePickerDialog
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.BluetoothSearching
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import com.codezyu.band.*
import com.codezyu.band.ble.*
import com.codezyu.band.data.HealthProvider
import com.codezyu.band.update.*
import kotlinx.coroutines.*
import java.io.File
import java.time.LocalTime

enum class Page(val title:String) {
    HEALTH("健康"),SLEEP("睡眠"),DEVICE("设备"),PAIR("添加手环"),METRIC(""),
    ALARMS("闹钟"),FACES("表盘"),MONITOR("健康监测"),WEAR("佩戴与提醒"),
    FORWARD("通知转发"),WEATHER("天气同步"),DATA("数据管理"),UPDATE("应用更新"),SYNC("同步方式"),ABOUT("关于 Band")
}

enum class DeviceTab(val title:String,val icon:ImageVector) {
    BAND("手环",Icons.Rounded.Watch), EARBUDS("耳机",Icons.Rounded.Headphones)
}

@Composable fun DeviceTabs(selected:DeviceTab,onSelect:(DeviceTab)->Unit) {
    Row(Modifier.fillMaxWidth().padding(bottom=12.dp).selectableGroup()
        .clip(RoundedCornerShape(16.dp)).background(mutedBox).padding(3.dp)){
        DeviceTab.entries.forEach { tab->
            val active=selected==tab
            val color=if(active) accent else soft
            Row(Modifier.weight(1f).heightIn(min=44.dp).clip(RoundedCornerShape(13.dp))
                .background(if(active) scheme.surface else Color.Transparent)
                .selectable(active,role=Role.Tab){onSelect(tab)},
                horizontalArrangement=Arrangement.spacedBy(7.dp,Alignment.CenterHorizontally),
                verticalAlignment=Alignment.CenterVertically){
                Icon(tab.icon,null,Modifier.size(19.dp),tint=color)
                Text(tab.title,color=color,fontSize=15.sp,fontWeight=if(active) FontWeight.Bold else FontWeight.Medium)
            }
        }
    }
}

@Composable fun AppLinks(go:(Page)->Unit){
    LineItem("应用更新","Band ${BuildConfig.VERSION_NAME}",Icons.Rounded.SystemUpdateAlt,click={go(Page.UPDATE)})
    DividerLine()
    LineItem("关于 Band",icon=Icons.Rounded.Info,color=soft,click={go(Page.ABOUT)})
}

@Composable fun Status(s:BandState){
    val waiting=s.edits.pending.size
    val errors=s.edits.failures
    val message=when {
        waiting>0 -> {
            val status=if(s.busy && !s.holdingLink)s.message else "已排队，等待连接手环"
            "$status · 待确认 $waiting 项。可离开页面。"
        }
        s.failed || s.busy -> s.message
        errors.isNotEmpty() -> errors.entries.joinToString("\n") { "${it.key}未确认：${it.value}" }
        else -> s.message
    }
    val failed=waiting==0 && !s.busy && (s.failed || errors.isNotEmpty())
    if(message.isNotEmpty() || s.busy){
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
            .background(if(failed)scheme.errorContainer else scheme.surface)
            .padding(14.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
            if (waiting>0 || (s.busy && !s.holdingLink) || s.scanning) CircularProgressIndicator(Modifier.size(17.dp),strokeWidth=2.dp)
            else Icon(if(failed)Icons.Rounded.ErrorOutline else Icons.Rounded.Info,null,Modifier.size(18.dp),if(failed)scheme.onErrorContainer else accent)
            Caption(message,color=if(failed)scheme.onErrorContainer else ink)
        }
    }
}

@Composable fun Device(band:Band,s:BandState,go:(Page)->Unit,sync:()->Unit){
    var confirmForget by remember { mutableStateOf(false) }
    val connection by band.connection.state.collectAsStateWithLifecycle()
    val weather by band.weather.state.collectAsStateWithLifecycle()
    val scope=rememberCoroutineScope()
    if(s.address==null) PairCard{go(Page.PAIR)}
    else {
        CardBox {
            Row(verticalAlignment=Alignment.CenterVertically){
                FaceIllustration(Modifier.size(82.dp,116.dp),s.connected)
                Column(Modifier.weight(1f).padding(start=14.dp)){
                    Text(s.name,fontWeight=FontWeight.Bold,color=ink,fontSize=19.sp)
                    Row(verticalAlignment=Alignment.CenterVertically,modifier=Modifier.padding(vertical=6.dp)){
                        Box(Modifier.size(8.dp).background(if(s.connected)tint(Mint) else soft,CircleShape))
                        Caption("  "+when {
                            connection.forwarding -> "已连接 · 通知转发中"
                            s.connected -> "已连接"
                            !connection.maintain -> "已配对 · 按需连接"
                            else -> connection.linkStatus.ifBlank { "等待连接" }
                        })
                        s.power?.let {Caption("   电量 $it%",color=tint(Mint))}
                    }
                    Caption("上次同步  ${syncLabel(s.synced)}")
                    s.firmware?.let {Caption("固件  $it")}
                    Caption(s.address)
                }
            }
            Spacer(Modifier.height(12.dp))
            Primary(if(s.holdingLink)"手环已连接" else if(s.occupied)"正在通信…" else "立即同步",!s.occupied,Icons.Rounded.Sync,sync)
        }
    }
    Status(s)
    if(s.address!=null){
        Section("手环控制")
        CardBox(padding=0){
            LineItem("健康监测","心率、血氧、压力与科学睡眠",Icons.Rounded.MonitorHeart,tint(metrics.first().color),click={go(Page.MONITOR)})
            DividerLine()
            LineItem("佩戴与提醒","抬腕亮屏、久坐提醒、勿扰",Icons.Rounded.Watch,click={go(Page.WEAR)})
            DividerLine()
            LineItem("闹钟",icon=Icons.Rounded.Alarm,color=tint(Color(0xFFD48325)),click={go(Page.ALARMS)})
            DividerLine()
            LineItem("表盘",icon=Icons.Rounded.WatchLater,color=tint(Mint),click={go(Page.FACES)})
            if(s.find){
                DividerLine()
                LineItem("查找手环","让手环振动约 5 秒",Icons.Rounded.Vibration,enabled=!s.occupied,click={scope.launch { band.findBand() }})
            }
        }
    }
    Section("本机设置")
    CardBox(padding=0){
        if(s.address==null){
            LineItem("表盘","预览光谱与本地表盘",Icons.Rounded.WatchLater,tint(Mint),click={go(Page.FACES)})
            DividerLine()
        }
        LineItem("通知转发",connection.description,Icons.Rounded.NotificationsActive,tint(Color(0xFFD48325)),click={go(Page.FORWARD)})
        DividerLine()
        LineItem("天气同步",weather.summary,Icons.Rounded.WbSunny,tint(Color(0xFF397CD7)),click={go(Page.WEATHER)})
        DividerLine()
        val mode=if(connection.maintain) "保持连接" else "按需连接"
        val period=if(s.period==0)"关闭定时同步" else "约每 ${s.period} 小时同步"
        LineItem("同步方式","$mode · $period",Icons.Rounded.Sync,click={go(Page.SYNC)})
        DividerLine()
        LineItem("数据管理","导出、备份、恢复与只读授权",Icons.Rounded.Storage,tint(Mint),click={go(Page.DATA)})
        DividerLine()
        AppLinks(go)
    }
    if(s.address!=null){
        TextButton({confirmForget=true},enabled=!s.occupied,modifier=Modifier.fillMaxWidth()){Text("移除本机配对",color=scheme.error)}
    }
    if(confirmForget) Confirmation("移除本机配对？","将删除本机的连接凭据，保留健康记录。此操作不会重置手环。重新连接时可能需要在手环端重新配对。","移除",{confirmForget=false}){band.forget()}
}

@Composable fun Confirmation(title:String,message:String,ok:String,cancel:()->Unit,confirm:()->Unit) {
    AlertDialog(onDismissRequest=cancel,title={Text(title)},text={Text(message)},confirmButton={
        TextButton({cancel();confirm()}){Text(ok)}
    },dismissButton={TextButton(cancel){Text("取消")}})
}

@Composable fun PairPage(s:BandState,scan:()->Unit,pair:(Peripheral)->Unit){
    CardBox{
        Box(Modifier.fillMaxWidth(),contentAlignment=Alignment.Center){ FaceIllustration(Modifier.size(120.dp,164.dp),false) }
        Text("华为手环 8",fontSize=21.sp,fontWeight=FontWeight.Bold,color=ink)
        Caption("打开手机蓝牙，点亮手环并将它靠近手机。请在手环上确认首次配对。",Modifier.padding(vertical=12.dp))
        Primary(if(s.scanning)"正在搜索…" else "搜索附近手环", !s.scanning && !s.busy,Icons.AutoMirrored.Rounded.BluetoothSearching,scan)
    }
    Status(s)
    if(s.found.isNotEmpty()){
        CardBox(padding=0){
            s.found.forEachIndexed { i,d ->
                if(i>0)DividerLine()
                LineItem(d.name,d.address+(d.rssi?.let { "   $it dBm" } ?: " · 系统已配对"),Icons.Rounded.Watch,
                    enabled=!s.busy,click={pair(d)})
            }
        }
    }
    CardBox {
        Text("已绑定了其他应用？",color=ink,fontWeight=FontWeight.SemiBold)
        Caption("先停止其他运动应用的蓝牙连接。部分固件需要先在手环上选择连接新手机。Band 不会重置手环，也不会读取华为账号。",Modifier.padding(top=8.dp))
        Caption("恢复出厂设置会清除手环上的数据，请勿为了搜索设备直接重置。",Modifier.padding(top=6.dp))
    }
}

@Composable fun SyncPage(band:Band,s:BandState) {
    val mode by band.connection.state.collectAsStateWithLifecycle()
    CardBox(padding=0){
        val hint=when {
            mode.keepConnected -> "配对后在后台保持蓝牙连接，断开时自动重连"
            mode.wantsNotices -> "转发通知期间保持连接，关闭转发后按需连接"
            else -> "按需连接，完成同步或设置后断开"
        }
        LineItem("保持连接",hint,tail={
            Switch(mode.keepConnected,band.connection::keepConnected)
        })
        DividerLine()
        LineItem("打开时同步","上次活动同步超过 15 分钟后增量读取",tail={
            Switch(s.onOpen,{band.options(onOpen=it)})
        })
    }
    Section("定时同步")
    CardBox(padding=0){
        listOf(0,1,2,4,8,12,24).forEachIndexed {i,n->
            if(i>0) DividerLine()
            LineItem(if(n==0)"关闭" else "每 $n 小时",click={band.options(period=n)},tail={
                if(n==s.period) Icon(Icons.Rounded.CheckCircle,"已选",tint=accent)
            })
        }
    }
    Caption("保持连接与同步频率相互独立。开启通知转发期间需要保持连接。系统省电策略可能影响后台连接和定时同步。",Modifier.padding(horizontal=5.dp))
}

@Composable fun DataPage(band:Band,s:BandState) {
    val ctx=LocalContext.current
    val scope=rememberCoroutineScope()
    var status by remember {mutableStateOf("")}
    var running by remember {mutableStateOf(false)}
    var restore by remember {mutableStateOf<Uri?>(null)}
    var format by remember {mutableStateOf("sqlite")}
    fun transfer(done:String,op:()->Unit){
        scope.launch{
            running=true;status="正在处理…"
            try { withContext(Dispatchers.IO){ op() }; status=done }
            catch(e:Exception){ status="操作失败，请检查文件格式和存储位置。" }
            finally { running=false }
        }
    }
    val create=rememberLauncherForActivityResult(CreateDocument("application/octet-stream")){ uri->
        if(uri!=null)transfer("已导出 ${format.uppercase()}"){band.store.export(uri,format)}
    }
    val read=rememberLauncherForActivityResult(OpenDocument()){ restore=it }
    val ready=!s.busy && !running
    Section("健康记录")
    CardBox(padding=0){
        for((type,label) in listOf("sqlite" to "备份 SQLite 数据库","json" to "导出 JSON","csv" to "导出 CSV")){
            LineItem(label,icon=Icons.Rounded.FileDownload,enabled=ready,click={
                format=type;create.launch("Band-${java.time.LocalDate.now()}.$type")
            })
            DividerLine()
        }
        LineItem("恢复 SQLite 备份",icon=Icons.Rounded.Restore,enabled=ready,click={read.launch(arrayOf("*/*"))})
    }
    if(status.isNotBlank())Caption(status,color=accent)
    Caption("导出包含健康与睡眠记录，不包含蓝牙配对凭据。文件由你选择保存位置，保存在本地即可离线使用。")
    Section("本地共享")
    CardBox {
        Text("每日健康摘要",fontWeight=FontWeight.Bold,color=ink)
        Caption("仅授权的应用可读取睡眠、心率、压力、HRV、血氧和活动汇总。旧授权需重新确认后才能读取最近心率及采样时间。",Modifier.padding(vertical=9.dp))
        var granted by remember {mutableStateOf(ctx.contentResolver.outgoingPersistedUriPermissions.any{it.uri==HealthProvider.SUMMARY})}
        Caption(if(granted)"已有应用获得持续读取授权" else "暂无持续授权")
        OutlinedButton({
            HealthProvider.revokeAll(ctx)
            granted=ctx.contentResolver.outgoingPersistedUriPermissions.any { it.uri==HealthProvider.SUMMARY }
            status=if(granted)"请稍后重试" else "已撤销读取授权"
        },modifier=Modifier.fillMaxWidth().padding(top=10.dp)){Text("撤销全部读取授权")}
    }
    restore?.let { uri->
        Confirmation("恢复记录？","将以备份中的健康和睡眠记录替换当前本地记录。设备配对保持不变。","恢复",{restore=null}){
            transfer("已恢复健康记录"){ band.store.restore(uri);band.feedback("已恢复健康记录") }
        }
    }
}

@Composable fun UpdatePage(){
    val ctx=LocalContext.current
    val scope=rememberCoroutineScope()
    var latest by remember {mutableStateOf<Release?>(null)}
    var apk by remember {mutableStateOf<File?>(null)}
    var running by remember { mutableStateOf(false) }
    var progress by remember { mutableIntStateOf(-1) }
    var status by remember {mutableStateOf("")}
    fun launch(source:DownloadSource?=null,block:suspend ()->Unit) {
        scope.launch {
            running=true
            try { block() }
            catch(e:CancellationException) { throw e }
            catch(e:Exception) {
                status=when {
                    e is java.io.IOException && e.message?.any{it.code>255}==true -> e.message!!
                    source==DownloadSource.ACCELERATED -> "加速下载失败"
                    e is java.io.IOException -> "连接 GitHub 失败，请检查网络后重试。"
                    else -> "无法完成更新，请检查安装权限后重试。"
                }
                if(source==DownloadSource.ACCELERATED) status+="，可改用 GitHub 原始下载。"
            }
            finally { running=false;progress=-1 }
        }
    }
    fun fetch(release:Release,source:DownloadSource)=launch(source){
        status=if(source==DownloadSource.ACCELERATED) "正在加速下载" else "正在从 GitHub 下载"
        apk=download(ctx,release,source){progress=it}
        status="安装包和签名校验通过"
    }
    CardBox{
        Glyph(Icons.Rounded.SystemUpdateAlt,size=50)
        Spacer(Modifier.height(14.dp))
        Text("Band ${BuildConfig.VERSION_NAME}",color=ink,fontWeight=FontWeight.Bold,fontSize=24.sp)
        Caption("手动检查更新时访问 GitHub。仅在选择加速下载时使用第三方服务 $ACCELERATOR_HOST。更新请求不含手环信息或健康记录。",Modifier.padding(vertical=12.dp))
        Primary("检查更新",!running,Icons.Rounded.Refresh){
            launch{
                latest=null;apk=null;status="正在查询 GitHub…"
                latest=checkLatest()
                apk=latest?.let { cachedUpdate(ctx,it) }
                status=when{
                    latest==null -> "当前已是最新版本"
                    apk!=null -> "已下载，安装包和签名校验通过"
                    else -> "发现新版本"
                }
            }
        }
        if(running && progress>=0) LinearProgressIndicator(progress={progress/100f},modifier=Modifier.fillMaxWidth().padding(top=14.dp))
        if(status.isNotEmpty()) Caption(if(progress>=0)"$status $progress%" else status,Modifier.padding(top=12.dp),accent)
    }
    latest?.let { r->
        CardBox{
            Text("Band ${r.version}   ·   ${"%.1f".format(r.size/1048576.0)} MB",fontWeight=FontWeight.Bold,color=ink)
            Spacer(Modifier.height(14.dp))
            if(apk==null){
                Primary("加速下载（$ACCELERATOR_HOST）",!running,Icons.Rounded.Bolt){
                    fetch(r,DownloadSource.ACCELERATED)
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton({fetch(r,DownloadSource.GITHUB)},enabled=!running,
                    modifier=Modifier.fillMaxWidth().heightIn(min=50.dp),shape=RoundedCornerShape(16.dp)){
                    Icon(Icons.Rounded.Download,null,Modifier.size(19.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("GitHub 原始下载",fontSize=16.sp,fontWeight=FontWeight.SemiBold)
                }
            }else{
                Primary("安装更新",!running,Icons.Rounded.InstallMobile){
                    launch{
                        if(!ctx.packageManager.canRequestPackageInstalls()) status="允许 Band 安装应用后，请返回再次点击安装更新。"
                        requestInstall(ctx,apk!!)
                    }
                }
            }
            if(r.notes.isNotBlank()) Caption(r.notes,Modifier.padding(top=14.dp))
        }
    }
}

@Composable fun AboutPage(){
    CardBox{
        Text("Band",fontSize=30.sp,color=accent,fontWeight=FontWeight.Bold)
        Caption("v${BuildConfig.VERSION_NAME}  ·  华为手环 8 与 OPPO Enco R4")
        Caption("独立开源客户端，与华为和 OPPO 没有隶属关系。无需账号及 HMS Core。健康测量仅供个人参考。",Modifier.padding(top=14.dp))
    }
    Section("数据与权限")
    CardBox{
        Caption("蓝牙权限用于搜索和管理手环，以及连接系统已配对的 Enco R4。Android 11 及以下扫描手环时需要位置权限。耳机控制不使用定位。通知转发默认关闭，开启后只通过蓝牙转发你选中应用的新通知。")
        Caption("启用天气同步后，Band 使用手机大致位置向 Open-Meteo 查询天气，不保存经纬度。后台定位可单独授权。天气查询不包含健康记录或设备标识。",Modifier.padding(top=10.dp))
        Caption("健康数据仅保存在手机上。除天气同步外，仅在手动更新应用时联网。安装权限用于更新。移除应用前请先备份。",Modifier.padding(top=10.dp))
    }
    Section("开源许可")
    CardBox{
        Text("GNU AGPL v3 或更高版本",color=ink,fontWeight=FontWeight.Bold)
        Caption("协议实现基于 Gadgetbridge 0.95.1 的华为模块，版权归 Gadgetbridge 贡献者及各文件所列作者所有。",Modifier.padding(vertical=10.dp))
        SelectionContainer { Caption("github.com/codezyu/band\ncodeberg.org/Freeyourgadget/Gadgetbridge",color=accent) }
        val ctx=LocalContext.current
        var license by remember {mutableStateOf(false)}
        TextButton({license=!license}){Text(if(license)"收起许可" else "查看许可与来源")}
        if(license) Caption(remember {listOf("NOTICE.md","LICENSE").joinToString("\n\n"){ file->
            ctx.assets.open(file).bufferedReader().use{it.readText()}
        }})
    }
}

package com.codezyu.band.ui

import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.codezyu.band.ble.requiredPermissions
import com.codezyu.band.enco.*

@Composable fun R4Page(){
    val ctx=LocalContext.current
    val scope=rememberCoroutineScope()
    val link=remember { R4Connection(ctx.applicationContext,scope) }
    val state by link.state.collectAsStateWithLifecycle()
    val grant=rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()){
        if(!state.connecting && state.status==null)link.discover()
    }
    LifecycleStartEffect(link){
        link.discover()
        onStopOrDispose {link.disconnect()}
    }
    val buds=state.status
    if(buds!=null) {
        R4Controls(buds,link::submit)
        TextButton(link::disconnect,Modifier.fillMaxWidth(),enabled=!buds.ringing){
            Text("断开控制连接")
        }
        Caption("切换到手环或离开此页时会关闭耳机控制连接，蓝牙音频和手环连接不受影响。")
        return
    }
    CardBox {
        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(14.dp)){
            Glyph(Icons.Rounded.Headphones,size=52)
            Column(Modifier.weight(1f)){
                Text(state.device?.label ?: "OPPO Enco R4",fontSize=19.sp,fontWeight=FontWeight.Bold,color=ink)
                Caption(state.note,Modifier.padding(top=4.dp))
            }
        }
        Spacer(Modifier.height(14.dp))
        when {
            state.connecting -> {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                TextButton(link::disconnect,Modifier.fillMaxWidth()){Text("取消连接")}
            }
            state.needsPermission -> Primary("允许访问附近设备",icon=Icons.Rounded.Bluetooth){
                grant.launch(requiredPermissions(false))
            }
            else -> Primary("刷新已配对设备",icon=Icons.Rounded.Refresh){link.discover()}
        }
    }
    if(!state.connecting){
        if(state.paired.isNotEmpty()){
            Section("已配对的候选耳机")
            CardBox(padding=0) {
                state.paired.forEachIndexed { i,entry->
                    if(i!=0)DividerLine()
                    LineItem(entry.label,if(entry.exact)"点按连接" else "型号待确认",Icons.Rounded.Headphones,
                        click={link.connect(entry)})
                }
            }
        }
        Caption("打开充电盒，在手机蓝牙设置中配对并连接 OPPO Enco R4，再返回此页。电量、音效和手势以耳机实际返回为准。")
        OutlinedButton({ctx.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))},Modifier.fillMaxWidth()){
            Text("打开系统蓝牙设置")
        }
    }
}

@Composable private fun BatteryDial(label:String,cell:Cell?){
    Column(horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(7.dp)){
        Box(Modifier.size(68.dp),contentAlignment=Alignment.Center){
            val color=if(cell?.charging==true) tint(Mint) else accent
            CircularProgressIndicator(progress={ (cell?.percent ?: 0)/100f },modifier=Modifier.fillMaxSize(),
                color=color,trackColor=mutedBox,strokeWidth=5.dp)
            Text(cell?.let{"${it.percent}%"} ?: "—",fontSize=16.sp,fontWeight=FontWeight.Bold,color=ink)
        }
        Caption(if(cell?.charging==true)"$label · 充电中" else label)
    }
}

@Composable internal fun R4Controls(buds:R4Status,submit:(EarAction)->Unit){
    var confirmFind by remember { mutableStateOf(false) }
    val ready=!buds.busy && !buds.ringing
    CardBox {
        Row(verticalAlignment=Alignment.CenterVertically){
            Text("OPPO Enco R4",Modifier.weight(1f),fontWeight=FontWeight.Bold,fontSize=18.sp,color=ink)
            TextButton({submit(EarAction.Refresh)},enabled=ready){Text("刷新")}
        }
        Row(Modifier.fillMaxWidth().padding(vertical=9.dp),horizontalArrangement=Arrangement.SpaceBetween){
            BatteryDial("左耳",buds.batteries[1])
            BatteryDial("右耳",buds.batteries[2])
            BatteryDial("充电盒",buds.batteries[3])
        }
        if(buds.batteries[3]==null)Caption("未上报的电量显示为横线。打开盒盖后可刷新充电盒电量。",Modifier.padding(top=8.dp))
        if(buds.busy)LinearProgressIndicator(Modifier.fillMaxWidth().padding(top=10.dp))
        if(buds.message.isNotBlank())Caption(buds.message,Modifier.padding(top=8.dp),accent)
    }
    if(buds.canFind){
        if(buds.ringing){
            Button({submit(EarAction.Find(false))},Modifier.fillMaxWidth().heightIn(min=50.dp),
                enabled=!buds.busy,colors=ButtonDefaults.buttonColors(containerColor=scheme.error)){Text("停止响铃")}
        }else OutlinedButton({confirmFind=true},Modifier.fillMaxWidth().heightIn(min=48.dp),enabled=ready){
            Icon(Icons.AutoMirrored.Rounded.VolumeUp,null,Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text("查找耳机")
        }
    }
    Section("音效与连接")
    CardBox(padding=0){
        Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
            Text("音效预设",fontWeight=FontWeight.Medium,color=ink)
            val selected=buds.preset
            if(buds.soundId==null) Caption("耳机尚未返回音效状态")
            else {
                if(selected==null)Caption("正在使用其他音效")
                Segments(Preset.entries.map { it to it.label },selected){choice->
                    if(ready && choice!=null && selected!=choice)submit(EarAction.Sound(choice))
                }
            }
        }
        DividerLine()
        SwitchLine("游戏低延迟",buds.game,ready && buds.canSwitch){submit(EarAction.Game(it))}
        DividerLine()
        SwitchLine("双设备连接",buds.dual,ready && buds.canSwitch){submit(EarAction.Dual(it))}
    }
    Section("触控手势")
    TouchSettings(buds,ready,submit)
    if(!buds.canFind && !buds.busy) Caption("当前耳机未报告查找功能。")
    if(confirmFind) Confirmation("让双耳响铃？","请将两只耳机都从耳朵上取下。确认后双耳会发出提示音，找到后请点「停止响铃」，确认声音已停止再佩戴。","已取下，响铃",
        {confirmFind=false}){submit(EarAction.Find(true))}
}

@Composable private fun SwitchLine(title:String,value:Boolean?,enabled:Boolean,onChange:(Boolean)->Unit){
    LineItem(title,if(value==null) "耳机未返回状态" else null,tail={
        if(value==null) Caption("—") else Switch(value,onChange,enabled=enabled)
    })
}

@Composable private fun TouchSettings(buds:R4Status,ready:Boolean,submit:(EarAction)->Unit){
    val keys=buds.touchKeys
    if(keys.isEmpty()){
        Caption(if(buds.busy)"正在读取手势…" else "耳机没有返回可配置的手势")
        return
    }
    val groups=listOf(1 to "左耳",2 to "右耳",4 to "通话").filter { (id,_)->keys.any{ it.side==id } }
    var side by remember(groups) { mutableIntStateOf(groups.first().first) }
    var editing by remember { mutableStateOf<TouchKey?>(null) }
    Segments(groups,side){side=it}
    if(side==4) Caption("通话手势对左右耳同时生效。")
    CardBox(padding=0) {
        keys.filter { it.side==side }.sortedBy { it.action }.forEachIndexed { i,key->
            if(i!=0)DividerLine()
            val code=buds.binding(key)
            val function=TouchFunction.entries.find { it.code==code }
            LineItem(key.label,function?.label ?: if(code==null)"左右耳设置不同" else "其他操作",
                enabled=ready,click={editing=key})
        }
    }
    editing?.let { key->
        val code=buds.binding(key)
        AlertDialog(onDismissRequest={editing=null},title={Text(groups.first{it.first==key.side}.second+" · "+key.label)},
            text={Column(Modifier.verticalScroll(rememberScrollState())){
                for(action in key.options){
                    TextButton({
                        if(action.code!=code) submit(EarAction.Touch(key,action))
                        editing=null
                    },Modifier.fillMaxWidth(),enabled=ready){
                        Text(action.label,Modifier.weight(1f),fontSize=16.sp,color=ink)
                        if(code==action.code) Icon(Icons.Rounded.CheckCircle,null,tint=accent)
                    }
                }
            }},confirmButton={TextButton({editing=null}){Text("取消")}})
    }
}

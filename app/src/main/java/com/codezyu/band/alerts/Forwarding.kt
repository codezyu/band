package com.codezyu.band.alerts

import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationManagerCompat
import com.codezyu.band.Band
import com.codezyu.band.ble.permitted
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.selects.select

data class ForwardingState(
    val options:ForwardingOptions,
    val access:Boolean,
    val connected:Boolean=false,
    val status:String=""
) {
    val description:String get()=when {
        !options.enabled -> "已关闭"
        !access -> "等待通知使用权"
        options.packages.isEmpty() -> "请选择应用"
        status.isNotEmpty() -> status
        else -> "等待连接"
    }
}

internal fun Context.listenerAllowed():Boolean =
    if(Build.VERSION.SDK_INT>=27) getSystemService(NotificationManager::class.java)
        .isNotificationListenerAccessGranted(ComponentName(this,BandListener::class.java))
    else packageName in NotificationManagerCompat.getEnabledListenerPackages(this)

class Forwarding(private val app:Context,private val band:Band) {
    private val prefs=app.getSharedPreferences("forwarding",Context.MODE_PRIVATE)
    private val initial=ForwardingOptions(prefs.getBoolean("enabled",false),
        prefs.getStringSet("packages",null)?.toSet().orEmpty(),prefs.getBoolean("showContent",false))
    private val current=MutableStateFlow(ForwardingState(initial,app.listenerAllowed()))
    val state=current.asStateFlow()
    val connected get()=state.value.connected
    @Volatile private var inbox:Channel<BandNotice>?=null
    private var started=false

    fun configure(options:ForwardingOptions){
        prefs.edit().putBoolean("enabled",options.enabled)
            .putStringSet("packages",options.packages)
            .putBoolean("showContent",options.showContent).apply()
        current.update { it.copy(options=options) }
        refresh()
    }
    fun disable()=configure(current.value.options.copy(enabled=false))

    internal fun shouldRun():Boolean {
        val s=state.value
        return s.options.enabled && s.options.packages.isNotEmpty() && s.access &&
            band.state.value.address!=null && app.permitted(false)
    }

    /** Called on the main thread when the user changes preferences or returns to Band. */
    fun refresh() {
        val access=app.listenerAllowed()
        current.update { it.copy(access=access) }
        val intent=Intent(app,NotificationLinkService::class.java)
        if(!shouldRun()){
            if(started) app.stopService(intent)
            serviceStopped(if(app.permitted(false)) "" else "请先允许 Band 访问附近设备")
        }else if(!started){
            try {
                app.startForegroundService(intent)
                started=true
            } catch (_:IllegalStateException) {
                current.update { it.copy(status="请回到 Band 重新开启连接") }
            }
        }
    }

    fun checkRevocation() {
        if(!app.listenerAllowed()){
            current.update { it.copy(access=false) }
            if(started) app.stopService(Intent(app,NotificationLinkService::class.java))
            serviceStopped()
        }
    }

    internal fun serviceStarted() { started=true }
    internal fun serviceStopped(reason:String=""){
        started=false
        inbox?.cancel()
        inbox=null
        current.update { it.copy(connected=false,status=reason) }
    }

    internal fun accept(notice:BandNotice){
        notice.forDelivery(state.value.options)?.let { inbox?.trySend(it) }
    }

    /** Do not persist, log or replay Android notification text after a disconnect. */
    internal suspend fun listen():String {
        var pause=3000L
        var sequence=0
        while(currentCoroutineContext().isActive && shouldRun()){
            current.update { it.copy(status="正在连接手环…",connected=false) }
            try {
                band.holdForNotifications { session,maxBytes->
                    pause=3000
                    val queue=Channel<BandNotice>(32,onBufferOverflow=BufferOverflow.DROP_OLDEST)
                    inbox=queue
                    current.update {it.copy(status="手环已连接",connected=true)}
                    try {
                        coroutineScope {
                            val closed=async { session.link.awaitDisconnect() }
                            try {
                                while(isActive && shouldRun()){
                                    val next=select<BandNotice?> {
                                        closed.onAwait { null }
                                        queue.onReceiveCatching { it.getOrNull() }
                                    } ?: break
                                    band.onRetainedLink {
                                        val content=next.forDelivery(state.value.options) ?: return@onRetainedLink
                                        if(!app.listenerAllowed()) return@onRetainedLink
                                        sequence=sequence%255+1
                                        val packet=content.asPacket(params,sequence.toShort(),maxBytes,
                                            hasExtension(77),hasExtension(94)||hasExtension(120))
                                        send(packet.serialize())
                                        // Consume acknowledgement or incidental device events between messages.
                                        optional { receive(2,1,600) }
                                    }
                                }
                            } finally { closed.cancel() }
                        }
                    } finally {
                        if(inbox===queue) inbox=null
                        queue.cancel()
                        current.update {it.copy(connected=false)}
                    }
                }
            }catch(e:CancellationException){throw e}
            catch(e:NotificationsUnavailable){
                return e.message.orEmpty()
            }catch(_:Exception){
                // Reconnect the peripheral only. No payload is replayed.
            }
            if(!shouldRun()) break
            current.update {it.copy(status="连接中断，等待重连",connected=false)}
            delay(pause)
            pause=minOf(pause*2,60_000L)
        }
        return ""
    }
}

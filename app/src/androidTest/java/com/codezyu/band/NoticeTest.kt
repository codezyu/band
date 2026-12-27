package com.codezyu.band

import android.Manifest
import android.app.Notification
import android.content.ComponentName
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Process
import android.service.notification.StatusBarNotification
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.codezyu.band.alerts.*
import com.codezyu.band.ble.*
import com.codezyu.band.wire.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NoticeTest {
    @Suppress("DEPRECATION") // The public SDK exposes the constructor with the legacy score field.
    private fun message(source:String="demo",summary:Boolean=false):StatusBarNotification {
        val content=Notification().apply {
            extras.putCharSequence(Notification.EXTRA_TITLE,"小明")
            extras.putCharSequence(Notification.EXTRA_TEXT,"简短内容")
            extras.putCharSequence(Notification.EXTRA_BIG_TEXT,"你好")
            if(summary) flags=flags or Notification.FLAG_GROUP_SUMMARY
        }
        return StatusBarNotification(source,source,1,null,Process.myUid(),Process.myPid(),0,
            content,Process.myUserHandle(),System.currentTimeMillis())
    }

    @Test fun onlySelectedNotificationsAreProcessed() {
        val options=ForwardingOptions(enabled=true,packages=setOf("demo"),showContent=true)
        assertNull(ForwardingOptions().capture(message()){error("disabled")})
        assertNull(options.capture(message("other")){error("not selected")})
        assertNull(options.capture(message(summary=true)){error("group summary")})
    }

    @Test fun receiverRequiresSystemBinding() {
        val ctx=InstrumentationRegistry.getInstrumentation().targetContext
        val pm=ctx.packageManager
        val listener=pm.getServiceInfo(ComponentName(ctx,BandListener::class.java),0)
        assertFalse(listener.exported)
        assertEquals(Manifest.permission.BIND_NOTIFICATION_LISTENER_SERVICE,listener.permission)
        val link=pm.getServiceInfo(ComponentName(ctx,NotificationLinkService::class.java),0)
        assertFalse(link.exported)
        if(Build.VERSION.SDK_INT>=29){
            assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,link.foregroundServiceType)
        }
    }

    @Test fun configureAndForwardOnlyTheSelectedPreview()=runBlocking {
        val identity=PairIdentity("00:00:00:00:00:01","FF:FF:FF:01:02:03","fixture",null)
        identity.params.secretKey=ByteArray(16){it.toByte()}
        val peer=HuaweiPacket.ParamsProvider().apply{secretKey=identity.params.secretKey}
        val received=mutableListOf<HuaweiPacket>()
        val frames=Frames(peer)
        val link=object:BandLink {
            override suspend fun send(bytes:ByteArray,maxBlock:Int) {received.addAll(frames.accept(bytes))}
            override suspend fun read():ByteArray {
                return HuaweiPacket(peer).apply{
                    serviceId=2
                    commandId=2
                    setTlv(HuaweiTLV().put(0x81,HuaweiTLV().put(0x82,HuaweiTLV().put(0x90,
                        HuaweiTLV().put(0x91,HuaweiTLV().put(0x12,1.toByte()).put(0x14,48.toShort()))))))
                }.serialize().single()
            }
            override fun close()=Unit
        }
        val session=Session(link,identity){}
        session.commands[2]=setOf(1,4)
        val limit=session.configureNotices()
        assertEquals(48,limit)
        val options=ForwardingOptions(enabled=true,packages=setOf("demo"))
        val sbn=message()
        val preview=options.capture(sbn){"应用名"}!!
        val full=options.copy(showContent=true).capture(sbn){"应用名"}!!
        for ((i,n) in listOf(preview,full).withIndex()) {
            session.send(n.asPacket(identity.params,(i+1).toShort(),limit,false,false).serialize())
        }
        assertEquals(listOf(2,4,1,1),received.map {it.commandId.toInt()})
        fun content(index:Int)=received[index].tlv.getObject(0x84).getObject(0x8c).getObjects(0x8d)
            .mapNotNull {if(it.contains(0x10)) it.getString(0x10) else null}
        assertEquals(listOf("应用名","收到新通知"),content(2))
        assertEquals(listOf("小明","你好"),content(3))
    }
}

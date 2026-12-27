package com.codezyu.band

import com.codezyu.band.alerts.*
import com.codezyu.band.ble.SessionGate
import com.codezyu.band.wire.HuaweiPacket
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class NotificationTest {
    private val messages="demo.messages"
    private val allowed=ForwardingOptions(enabled=true,packages=setOf(messages))
    private val details=allowed.copy(showContent=true)

    @Test fun defaultAndUnselectedApplicationsNeverReadText() {
        assertFalse(ForwardingOptions().enabled)
        assertFalse(ForwardingOptions().showContent)
        assertNull(ForwardingOptions().capture(messages,"应用"){error("must not read")})
        assertNull(details.capture("other","应用"){error("must not read")})
    }

    @Test fun hiddenNotificationExcludesBothTitleAndBody() {
        val notice=allowed.capture(messages,"测试应用"){error("private extras were read")}!!
        val packet=notice.asPacket(HuaweiPacket.ParamsProvider(),3,160,false,false)
        assertEquals(2,packet.serviceId.toInt())
        assertEquals(1,packet.commandId.toInt())
        assertEquals(messages,packet.tlv.getString(0x11))
        val fields=packet.tlv.getObject(0x84).getObject(0x8c).getObjects(0x8d)
        assertEquals("测试应用",fields[0].getString(0x10))
        assertFalse(fields[1].contains(0x10))
        assertEquals("收到新通知",fields[2].getString(0x10))
    }

    @Test fun changesToPrivacyAreAppliedAgainAtDelivery() {
        val notice=details.capture(messages,"应用"){"私密标题" to "私密正文"}!!
        assertEquals("私密正文",notice.forDelivery(details)?.text)
        assertEquals("",notice.forDelivery(allowed)?.text)
        assertEquals("",notice.forDelivery(allowed)?.title)
        assertNull(notice.forDelivery(ForwardingOptions()))
        assertNull(notice.forDelivery(details.copy(packages=emptySet())))
        val hidden=allowed.capture(messages,"应用"){error("must not read")}!!
        assertEquals("",hidden.forDelivery(details)?.text)
    }

    @Test fun chineseAndEmojiRespectTheByteBudget(){
        val params=HuaweiPacket.ParamsProvider().apply {secretKey=ByteArray(16){it.toByte()}}
        val packet=details.capture(messages,"应用"){"同事" to "会😀议"}!!
            .asPacket(params,7,7,true,true)
        val fields=packet.tlv.getObject(0x84).getObject(0x8c).getObjects(0x8d)
        assertEquals("同事",fields.first().getString(0x10))
        assertEquals("会😀",fields.last().getString(0x10))
        assertEquals("会","会😀议".fitUtf8(6))
        assertEquals(0x7f,packet.tlv.getAsInteger(2))
        assertTrue(packet.serialize().isNotEmpty())
    }

    @Test fun activeLinkSerializesSettingsAndNotificationsAndWaitsForTeardown()=runBlocking {
        val g=SessionGate<String>()
        val ready=CompletableDeferred<Unit>()
        val close=CompletableDeferred<Unit>()
        val log=mutableListOf<String>()
        withTimeout(5000){
            val owner=launch {
                g.retain(open={hold->
                    log.add("open")
                    hold("same")
                    log.add("close")
                }) {
                    ready.complete(Unit)
                    close.await()
                }
            }
            ready.await()
            val started=CompletableDeferred<Unit>()
            val finish=CompletableDeferred<Unit>()
            val settings=launch {
                g.access { link->
                    assertEquals("same",link)
                    log.add("write"); started.complete(Unit); finish.await(); log.add("ack")
                }
            }
            started.await()
            val notification=launch(start=CoroutineStart.UNDISPATCHED) {
                g.access { link->assertEquals("same",link);log.add("notify") }
            }
            close.complete(Unit)
            yield()
            assertEquals(listOf("open","write"),log)
            finish.complete(Unit)
            joinAll(owner,settings,notification)
            assertEquals(listOf("open","write","ack","notify","close"),log)
            g.access { assertNull(it) }
        }
    }

    @Test fun serviceCancellationReleasesTheLinkForNormalSync()=runBlocking {
        val g=SessionGate<String>()
        val ready=CompletableDeferred<Unit>()
        val owner=launch {
            g.retain(open={hold->hold("paired")}) {ready.complete(Unit);awaitCancellation()}
        }
        withTimeout(5000){
            ready.await()
            owner.cancelAndJoin()
            g.access {assertNull(it)}
        }
    }
}

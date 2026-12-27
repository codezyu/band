package com.codezyu.band

import android.content.Context
import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.codezyu.band.ble.*
import com.codezyu.band.wire.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EditTransferTest {
    private val ctx=object:ContextWrapper(InstrumentationRegistry.getInstrumentation().targetContext) {
        override fun getSharedPreferences(name:String,mode:Int)=
            baseContext.getSharedPreferences("edit-test-$name",mode)
    }
    private val device=ctx.getSharedPreferences("device",Context.MODE_PRIVATE)
    private val address="00:00:00:00:00:01"
    private val on=DeviceEdit.Write(Setting.SLEEP,SettingValue(true))
    private val off=on.copy(value=SettingValue(false))

    @Test fun oneSessionDrainsPendingEditsAndConfirmsOnlyAcknowledgedValues()=runBlocking {
        device.edit().clear().putString("address",address).commit()
        val sent=Channel<Int>(Channel.UNLIMITED)
        val answers=Channel<ByteArray>(Channel.UNLIMITED)
        val link=object:BandLink {
            override suspend fun send(bytes:ByteArray,maxBlock:Int){
                sent.send(bytes[5].toInt())
            }
            override suspend fun read()=answers.receive()
            override fun close()=Unit
        }
        val identity=PairIdentity(address,"FF:FF:FF:01:02:03","fixture",null)
        val session=Session(link,identity){}
        session.commands[7]=setOf(0x16,0x17)
        val key=ByteArray(16){it.toByte()}
        session.params.secretKey=key
        val peripheral=HuaweiPacket.ParamsProvider().apply { secretKey=key }
        suspend fun ack(command:Int) {
            val p=HuaweiPacket(peripheral).apply{
                serviceId=7
                commandId=command.toByte()
                setTlv(HuaweiTLV().put(127,100000))
            }
            p.serialize().forEach { answers.send(it) }
        }
        var wakeups=0
        val source=Band(ctx){wakeups++}
        source.enqueue(on)
        source.enqueue(DeviceEdit.Write(Setting.HEART,SettingValue(true)))
        assertEquals(1,wakeups)
        val band=Band(ctx){wakeups++}
        assertEquals(2,band.state.value.edits.pending.size)
        withTimeout(10000){
            val drain=async { band.sendPending(session) }
            assertEquals(0x16,sent.receive())
            assertNull(band.state.value.controls[Setting.SLEEP])
            band.enqueue(off)
            ack(0x16)
            assertEquals(0x17,sent.receive())
            assertEquals(on.value,band.state.value.controls[Setting.SLEEP])
            assertEquals(off,band.state.value.edits.latest(Setting.SLEEP))
            ack(0x17)
            assertEquals(0x16,sent.receive())
            ack(0x16)
            drain.await()
        }
        assertTrue(band.state.value.edits.pending.isEmpty())
        val reloaded=Band(ctx){wakeups++}
        assertEquals(2,wakeups)
        assertEquals(off.value,reloaded.state.value.controls[Setting.SLEEP])
        assertEquals(true,reloaded.state.value.controls[Setting.HEART]?.enabled)
    }
}

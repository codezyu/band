package com.codezyu.band.ble

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Keep one authenticated connection for notification forwarding while giving each protocol
 * exchange exclusive access. An idle connection never owns the I/O lock. Teardown waits for
 * the current request before releasing the underlying GATT link.
 */
internal class SessionGate<T:Any> {
    private val io=Mutex()
    private val owner=Mutex()
    private var shared:T?=null

    suspend fun <R> access(block:suspend (T?)->R):R=io.withLock { block(shared) }

    suspend fun retain(open:suspend (suspend (T)->Unit)->Unit, untilClosed:suspend (T)->Unit) {
        owner.withLock {
            io.withLock {
                open { session->
                    shared=session
                    io.unlock()
                    try {
                        untilClosed(session)
                    } finally {
                        withContext(NonCancellable) { io.lock() }
                        shared=null
                    }
                }
            }
        }
    }
}

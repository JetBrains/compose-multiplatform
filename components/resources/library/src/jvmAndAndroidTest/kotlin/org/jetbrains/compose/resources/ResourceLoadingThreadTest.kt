package org.jetbrains.compose.resources

import kotlinx.coroutines.*
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.time.Duration.Companion.milliseconds

class ResourceLoadingThreadTest {

    @Test
    fun testResourceIsLoadedInsideAnActiveUnconfinedEventLoop() {
        runOnUnconfinedThread {
            val callerThread = Thread.currentThread()
            val cache = AsyncCache<String, Thread>()

            val loadingThread = runResourceBlocking {
                cache.getOrLoad("key") { Thread.currentThread() }
            }

            assertSame(callerThread, loadingThread)
        }
    }

    @Test
    fun testSuspendingReaderInsideAnActiveUnconfinedEventLoop() {
        runOnUnconfinedThread {
            val cache = AsyncCache<String, String>()

            val value = runResourceBlocking {
                cache.getOrLoad("key") {
                    withContext(Dispatchers.IO) {
                        delay(10.milliseconds)
                        "a value"
                    }
                }
            }

            assertEquals("a value", value)
        }
    }

    // A coroutine timeout cannot interrupt a thread parked in runResourceBlocking. Use a
    // separate daemon thread and a timeout on the observing thread so a regression fails
    // the test without hanging the test process.
    private fun runOnUnconfinedThread(block: () -> Unit) {
        val result = FutureTask { block() }
        thread(name = "resource-unconfined-reproducer", isDaemon = true) {
            CoroutineScope(Dispatchers.Unconfined).launch {
                result.run()
            }
        }
        result.get(10, TimeUnit.SECONDS)
    }

    @Test
    fun testResourceIsLoadedOnTheCallingThread() {
        val callerThread = Thread.currentThread()
        val cache = AsyncCache<String, Thread>()

        val loadingThread = runResourceBlocking {
            cache.getOrLoad("key") { Thread.currentThread() }
        }

        assertSame(callerThread, loadingThread, "A resource must be loaded on the calling thread")
    }
}

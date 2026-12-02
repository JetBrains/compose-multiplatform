package org.jetbrains.compose.resources

import kotlinx.coroutines.*
import kotlinx.coroutines.test.runTest
import java.util.concurrent.CompletableFuture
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
                    withContext(Dispatchers.IO) { delay(10); "a value" }
                }
            }

            assertEquals("a value", value)
        }
    }

    // A coroutine timeout cannot interrupt a thread parked in runResourceBlocking. Use a
    // separate daemon thread and a timeout on the observing thread so a regression fails
    // the test without hanging the test process.
    private fun runOnUnconfinedThread(block: () -> Unit) {
        val result = CompletableFuture<Unit>()
        thread(name = "resource-unconfined-reproducer", isDaemon = true) {
            CoroutineScope(Dispatchers.Unconfined).launch {
                try {
                    block()
                    result.complete(Unit)
                } catch (e: Throwable) {
                    result.completeExceptionally(e)
                }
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

    @Test
    fun testTheSharedRequestIsNotCancelledByTheFirstCaller() = runTest {
        val cache = AsyncCache<String, String>()
        val allowLoadToFinish = CompletableDeferred<Unit>()

        // Start each caller immediately so both are awaiting the shared request before cancellation.
        val firstCaller = launch(start = CoroutineStart.UNDISPATCHED) {
            cache.getOrLoad("key") {
                allowLoadToFinish.await()
                "a value"
            }
        }
        val secondCaller = async(start = CoroutineStart.UNDISPATCHED) {
            cache.getOrLoad("key") {
                error("must reuse the shared request")
            }
        }

        // Wait for the first caller to unsubscribe while the shared request is still pending.
        firstCaller.cancelAndJoin()
        allowLoadToFinish.complete(Unit)

        assertEquals("a value", secondCaller.await())
    }

    @Test
    fun testWithContextInsideAReaderDoesNotDeadlock() = runTest {
        val cache = AsyncCache<String, String>()

        val value = withTimeoutOrNull(100.milliseconds)  {
            runResourceBlocking {
                cache.getOrLoad("key") {
                    //a custom resource reader is free to move its IO to another dispatcher
                    withContext(Dispatchers.IO) { delay(50); "a value" }
                }
            }
        }

        assertEquals("a value", value)
    }
}

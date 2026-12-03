package org.jetbrains.compose.resources

import kotlinx.coroutines.*
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class AsyncCacheTest {
    @Test
    fun testFailedLoadIsRetried() = runTest {
        val cache = AsyncCache<String, String>()
        val failure = IllegalStateException("load failed")

        val thrown = assertFailsWith<IllegalStateException> {
            cache.getOrLoad("key") { throw failure }
        }
        assertEquals(failure.message, thrown.message)
        assertEquals("retried", cache.getOrLoad("key") { "retried" })
    }

    @Test
    fun testTheSharedRequestIsNotCancelledByTheFirstCaller() = runTest {
        val cache = AsyncCache<String, String>()
        val started = CompletableDeferred<Unit>()
        val allowLoadToFinish = CompletableDeferred<Unit>()
        val firstCaller = launch(start = CoroutineStart.UNDISPATCHED) {
            cache.getOrLoad("key") {
                started.complete(Unit)
                allowLoadToFinish.await()
                "a value"
            }
        }
        started.await()
        // Subscribe the second caller before cancelling the first one.
        val secondCaller = async(start = CoroutineStart.UNDISPATCHED) {
            cache.getOrLoad("key") { error("must reuse the shared request") }
        }

        firstCaller.cancelAndJoin()
        allowLoadToFinish.complete(Unit)

        assertEquals("a value", secondCaller.await())
    }

    @Test
    fun testLastListenerCancelsTheLoader() = runTest {
        val cache = AsyncCache<String, String>()
        val started = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        val caller = launch(start = CoroutineStart.UNDISPATCHED) {
            cache.getOrLoad("key") {
                try {
                    started.complete(Unit)
                    awaitCancellation()
                } finally {
                    cancelled.complete(Unit)
                }
            }
        }
        started.await()

        caller.cancelAndJoin()
        cancelled.await()

        assertEquals("retried", cache.getOrLoad("key") { "retried" })
    }

    @Test
    fun testClearCancelsTheLoaderAndAllListeners() = runTest {
        val cache = AsyncCache<String, String>()
        val started = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        val firstCaller = async(start = CoroutineStart.UNDISPATCHED) {
            cache.getOrLoad("key") {
                try {
                    started.complete(Unit)
                    awaitCancellation()
                } finally {
                    cancelled.complete(Unit)
                }
            }
        }
        started.await()
        val secondCaller = async(start = CoroutineStart.UNDISPATCHED) {
            cache.getOrLoad("key") { error("must reuse the shared request") }
        }

        cache.clear()
        joinAll(firstCaller, secondCaller)
        cancelled.await()

        assertTrue(firstCaller.isCancelled)
        assertTrue(secondCaller.isCancelled)
        assertEquals("reloaded", cache.getOrLoad("key") { "reloaded" })
    }
}

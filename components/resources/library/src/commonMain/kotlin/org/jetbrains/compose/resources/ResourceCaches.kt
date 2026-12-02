package org.jetbrains.compose.resources

import kotlinx.coroutines.*

internal expect val asyncCacheDispatcher: CoroutineDispatcher
internal expect val asyncCacheStart: CoroutineStart

internal class AsyncCache<K, V> {
    private val cacheScope = CoroutineScope(SupervisorJob() + asyncCacheDispatcher)
    private val lock = ResourceLock()
    private val cache = mutableMapOf<K, SharedRequest<V>>()

    private class SharedRequest<V>(val deferred: CompletableDeferred<V>) {
        var listenersCount = 0
    }

    init {
        ResourceCaches.registerCache(this)
    }

    private fun getAllActiveJobs(): List<Job> = lock.withLock {
        cache.values.map { it.deferred }.filter { it.isActive }
    }

    suspend fun getOrLoad(key: K, load: suspend () -> V): V {
        var startLoad = false
        val request = lock.withLock {
            var cached = cache[key]
            if (cached == null || cached.deferred.isCancelled) {
                cached = SharedRequest(CompletableDeferred<V>(cacheScope.coroutineContext[Job]))
                cache[key] = cached
                startLoad = true
            }
            cached.listenersCount++
            cached
        }
        return try {
            if (startLoad) {
                // Start outside the lock. On blocking targets UNDISPATCHED also bypasses an
                // active Unconfined event loop, which cannot drain while the caller is parked.
                // Making the loader a child of the result keeps cancellation of the shared
                // request (the last listener leaving, or clear()) connected to the loader.
                val loaderScope = CoroutineScope(cacheScope.coroutineContext + request.deferred)
                loaderScope.launch(start = asyncCacheStart) {
                    try {
                        ensureActive()
                        request.deferred.complete(load())
                    } catch (e: Throwable) {
                        request.deferred.completeExceptionally(e)
                    }
                }
            }
            request.deferred.await()
        } finally {
            lock.withLock {
                request.listenersCount--
                if (request.listenersCount == 0 && request.deferred.isActive) {
                    request.deferred.cancel()
                }
            }
        }
    }

    fun clear() {
        lock.withLock {
            cache.forEach { (_, v) -> v.deferred.cancel() }
            cache.clear()
        }
    }
}

object ResourceCaches {
    private val caches = mutableListOf<AsyncCache<*, *>>()

    internal fun registerCache(cache: AsyncCache<*, *>) = caches.add(cache)

    internal fun clear() {
        caches.toList().forEach { it.clear() }
    }
}

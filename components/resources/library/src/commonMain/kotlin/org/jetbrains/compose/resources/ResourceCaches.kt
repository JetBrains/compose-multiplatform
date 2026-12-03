package org.jetbrains.compose.resources

import kotlinx.coroutines.*

internal expect val asyncCacheDispatcher: CoroutineDispatcher
internal expect val asyncCacheStart: CoroutineStart

internal class AsyncCache<K, V> {
    private val cacheRootJob = SupervisorJob()
    private val cacheContext = asyncCacheDispatcher + cacheRootJob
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
        var isNewRequest = false
        val request = lock.withLock {
            var cached = cache[key]
            if (cached == null || cached.deferred.isCancelled) {
                cached = SharedRequest(CompletableDeferred(cacheRootJob))
                cache[key] = cached
                isNewRequest = true
            }
            cached.listenersCount++
            cached
        }
        return try {
            if (isNewRequest) {
                // Start outside the lock
                val loaderScope = CoroutineScope(cacheContext + request.deferred)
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

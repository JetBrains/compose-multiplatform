package org.jetbrains.compose.resources

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers

internal actual val asyncCacheDispatcher: CoroutineDispatcher = Dispatchers.Unconfined

internal actual val asyncCacheStart: CoroutineStart = CoroutineStart.UNDISPATCHED

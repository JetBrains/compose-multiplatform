import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.asComposeCanvas
import org.jetbrains.skia.Surface
import kotlin.time.Duration
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.ExperimentalTime
import kotlinx.coroutines.*
import org.jetbrains.skia.Color
import org.jetbrains.skia.PictureRecorder
import org.jetbrains.skia.Rect
import kotlin.time.DurationUnit
import kotlin.time.TimeSource.Monotonic.markNow
import kotlin.time.measureTime

const val nanosPerSecond = 1E9.toLong()

actual interface GraphicsContext {
    fun surface(width: Int, height: Int): Surface

    suspend fun awaitGPUCompletion()

    fun present() {}

    fun cleanup() {}
}

expect fun runGC()

suspend inline fun preciseDelay(duration: Duration) {
    val liveDelay: Duration
    if (duration.inWholeMilliseconds > 2) {
        //experiments have shown that for precise delay we should do live delay at least 2 ms
        val delayMillis = duration.inWholeMilliseconds - 2
        val delayStart = markNow()
        delay(delayMillis)
        liveDelay = duration - delayStart.elapsedNow()
    } else {
        liveDelay = duration
    }
    val liveDelayStart = markNow()
    while (liveDelayStart.elapsedNow() < liveDelay){}
}

/**
 * Some of the benchmarks involved an asynchronous fetch operation for resources when running in a browser.
 * To let the fetch operation result be handled by compose, the benchmark loop must yield the event loop.
 * Otherwise, such benchmark do not run a part of workload, making the stats less meaningful.
 *
 * It makes sense for all platforms, since there could be some work scheduled to run on the same Thread
 * as the benchmarks runner. But without yielding, it won't be dispatched.
 */
private suspend inline fun yieldEventLoop() {
    yield()
}

@OptIn(ExperimentalTime::class)
internal actual suspend fun measureComposable(
    name: String,
    warmupCount: Int,
    frameCount: Int,
    width: Int,
    height: Int,
    targetFps: Int,
    graphicsContext: GraphicsContext?,
    content: @Composable () -> Unit
): BenchmarkResult  {
    // Fall back to an in-memory raster surface when graphicsContext is null (e.g., in headless or Web/Wasm runs)
    // so that Skia actively executes CPU software rasterization instead of discarding draw operations like Surface.makeNull,
    // ensuring benchmark frame times reflect realistic rendering workloads comparable across platforms.
    val surface = graphicsContext?.surface(width, height)
        ?: Surface.makeRasterN32Premul(width, height)
    val scene = createBenchmarkComposeScene(width, height)
    try {
        val nanosPerFrame = (1.0 / targetFps.toDouble() * nanosPerSecond).toLong()
        scene.setContent(content)

        // warmup
        repeat(warmupCount) {
            scene.mimicSkikoRender(surface, it * nanosPerFrame, width, height)
            surface.flushAndSubmit(false)
            graphicsContext?.awaitGPUCompletion()
            if (Config.swap) {
                graphicsContext?.present()
            }
            yieldEventLoop()
        }

        MemoryProfiler.forceGC()
        val baselineMemory = MemoryProfiler.snapshot()
        var peakHeap = baselineMemory.heapUsedBytes
        var peakProcess = baselineMemory.totalProcessBytes

        fun sampleMemory() {
            val sample = MemoryProfiler.snapshot()
            if (sample.heapUsedBytes > peakHeap) peakHeap = sample.heapUsedBytes
            if (sample.totalProcessBytes > peakProcess) peakProcess = sample.totalProcessBytes
        }

        var cpuTotalTime = Duration.ZERO
        var gpuTotalTime = Duration.ZERO
        if (Config.isModeEnabled(Mode.SIMPLE)) {
            cpuTotalTime = measureTime {
                repeat(frameCount) {
                    scene.mimicSkikoRender(surface, it * nanosPerFrame, width, height)
                    surface.flushAndSubmit(false)
                    gpuTotalTime += measureTime {
                        graphicsContext?.awaitGPUCompletion()
                    }
                    if (Config.swap) {
                        graphicsContext?.present()
                    }
                    yieldEventLoop()
                    if (it % 20 == 0 || it == frameCount - 1) {
                        sampleMemory()
                    }
                }
            }
            cpuTotalTime -= gpuTotalTime
        }

        val frames = MutableList(frameCount) {
            BenchmarkFrame(Duration.INFINITE, Duration.INFINITE)
        }

        if (Config.isModeEnabled(Mode.REAL)) {
            MemoryProfiler.forceGC()
            repeat(frameCount) {
                val frameStart = markNow()
                scene.mimicSkikoRender(surface, it * nanosPerFrame, width, height)
                surface.flushAndSubmit(false)
                val cpuTime = frameStart.elapsedNow()
                val gpuTime = measureTime {
                    graphicsContext?.awaitGPUCompletion()
                }
                if (Config.swap) {
                    graphicsContext?.present()
                }
                frames[it] = BenchmarkFrame(cpuTime, gpuTime)
                cpuTotalTime += cpuTime
                gpuTotalTime += gpuTime
                yieldEventLoop()
                if (it % 20 == 0 || it == frameCount - 1) {
                    sampleMemory()
                }
            }
        }

        var startupTimeInfo: StartupTimeInfo? = null
        if (Config.isModeEnabled(Mode.STARTUP)) {
            val preStartupMemory = MemoryProfiler.snapshot()
            val initialMemory = mainMemorySnapshot
            val processStart = getProcessStartTime()
            val firstFrameMeasureStart = markNow()
            scene.mimicSkikoRender(surface, 0, width, height)
            surface.flushAndSubmit(false)
            graphicsContext?.awaitGPUCompletion()
            if (Config.swap) {
                graphicsContext?.present()
            }
            val firstFrameMark = markNow()
            val timeOfFirstFrame = firstFrameMark - firstFrameMeasureStart
            val firstFrameMemory = MemoryProfiler.snapshot()
            var startupPeakHeap = maxOf(initialMemory.heapUsedBytes, firstFrameMemory.heapUsedBytes)
            var startupPeakProcess = maxOf(initialMemory.totalProcessBytes, firstFrameMemory.totalProcessBytes)

            val startupFramesCount = Config.startupFrameCount
            val startupFrames = MutableList(startupFramesCount) { Duration.ZERO }
            repeat(startupFramesCount) { i ->
                val frameStart = markNow()
                scene.mimicSkikoRender(surface, (i + 1) * nanosPerFrame, width, height)
                surface.flushAndSubmit(false)
                graphicsContext?.awaitGPUCompletion()
                if (Config.swap) {
                    graphicsContext?.present()
                }
                startupFrames[i] = frameStart.elapsedNow()
                val frameSample = MemoryProfiler.snapshot()
                if (frameSample.heapUsedBytes > startupPeakHeap) startupPeakHeap = frameSample.heapUsedBytes
                if (frameSample.totalProcessBytes > startupPeakProcess) startupPeakProcess = frameSample.totalProcessBytes
            }
            val nthFrameMark = markNow()
            val timeToNthFrame = nthFrameMark - firstFrameMark

            val startupMemoryInfo = StartupMemoryInfo(
                initialHeapBytes = initialMemory.heapUsedBytes,
                firstFrameHeapBytes = firstFrameMemory.heapUsedBytes,
                peakHeapBytes = startupPeakHeap,
                initialProcessBytes = initialMemory.totalProcessBytes,
                firstFrameProcessBytes = firstFrameMemory.totalProcessBytes,
                peakProcessBytes = startupPeakProcess
            )

            startupTimeInfo = StartupTimeInfo(
                timeToMain = processStart?.let { mainTime - it },
                timeFromMainToFirstFrame = firstFrameMark - mainTime,
                timeOfFirstFrame = timeOfFirstFrame,
                timeToNthFrame = timeToNthFrame,
                nthFrameCount = startupFramesCount,
                longestFrames = startupFrames.sortedDescending().take(Config.startupLongestFramesCount),
                memoryInfo = startupMemoryInfo
            )
        }

        if (Config.isModeEnabled(Mode.VSYNC_EMULATION)) {
            var nextVSync = Duration.ZERO
            var missedFrames = 0;

            MemoryProfiler.forceGC()

            val start = markNow()

            repeat(frameCount) {
                val frameStart = start + nextVSync

                scene.mimicSkikoRender(surface, nextVSync.inWholeNanoseconds, width, height)
                surface.flushAndSubmit(false)

                val cpuTime = frameStart.elapsedNow()

                graphicsContext?.awaitGPUCompletion()
                if (Config.swap) {
                    graphicsContext?.present()
                }

                val frameTime = frameStart.elapsedNow()

                frames[it] = BenchmarkFrame(cpuTime, frameTime - cpuTime)

                missedFrames += (frameTime.inWholeNanoseconds / nanosPerFrame).toInt()

                nextVSync = ((it + 1 + missedFrames) * nanosPerFrame).nanoseconds

                val timeUntilNextVSync = nextVSync - start.elapsedNow()

                if (timeUntilNextVSync > Duration.ZERO) {
                    // Emulate waiting for next vsync
                    preciseDelay(timeUntilNextVSync)
                }

                yieldEventLoop()
                if (it % 20 == 0 || it == frameCount - 1) {
                    sampleMemory()
                }
            }
        }

        sampleMemory()
        val postRunMemory = MemoryProfiler.snapshot()
        MemoryProfiler.forceGC()
        val postGcMemory = MemoryProfiler.snapshot()

        val memoryStats = MemoryStats(
            baselineHeapBytes = baselineMemory.heapUsedBytes,
            peakHeapBytes = maxOf(peakHeap, postRunMemory.heapUsedBytes),
            retainedHeapBytes = postGcMemory.heapUsedBytes,
            baselineProcessBytes = baselineMemory.totalProcessBytes,
            peakProcessBytes = maxOf(peakProcess, postRunMemory.totalProcessBytes),
            retainedProcessBytes = postGcMemory.totalProcessBytes
        )

        val totalTime = cpuTotalTime + gpuTotalTime
        val totalSeconds = totalTime.toDouble(DurationUnit.SECONDS)
        val fps = if (totalSeconds > 0.0 && frameCount > 0) frameCount.toDouble() / totalSeconds else 0.0
        val frameInfo = if (frameCount > 0 && totalSeconds > 0.0) {
            FrameInfo(cpuTotalTime / frameCount, gpuTotalTime / frameCount)
        } else {
            startupTimeInfo?.let { FrameInfo(it.timeOfFirstFrame, Duration.ZERO) }
        }

        return BenchmarkResult(
            name,
            nanosPerFrame.nanoseconds,
            BenchmarkConditions(frameCount, warmupCount),
            frameInfo,
            FPSInfo(fps),
            frames,
            startupTimeInfo,
            memoryStats = memoryStats
        )
    } finally {
        scene.close()
        surface.close()
        graphicsContext?.cleanup()
        runGC() // cleanup for next benchmarks
    }
}

private val pictureRecorder = PictureRecorder()

/**
 * Mimic Skiko render logic from
 * https://github.com/JetBrains/skiko/blob/eb1f04ec99d50ff0bdb2f592fdf49711a9251aa7/skiko/src/awtMain/kotlin/org/jetbrains/skiko/SkiaLayer.awt.kt#L531
 *
 * This is a simplified logic and it still can differ from the real cases:
 * - Rendering into an intermediate picture. Benchmarks can show incorrect results without it.
 *   For example, we had a case when they showed an improvement by 10%,
 *   but there was a regression by 10%
 * - Clearing the canvas each frame
 *
 * Beware that this logic can be changed in some new version of Skiko.
 * If Skiko stops using `picture`, we need to remove it here too.
 */
fun BenchmarkComposeScene.mimicSkikoRender(surface: Surface, time: Long, width: Int, height: Int) {
    val pictureCanvas = pictureRecorder.beginRecording(Rect(0f, 0f, width.toFloat(), height.toFloat()))
    render(pictureCanvas.asComposeCanvas(), time)
    val picture = pictureRecorder.finishRecordingAsPicture()

    surface.canvas.clear(Color.TRANSPARENT)
    surface.canvas.drawPicture(picture)
    picture.close()
}

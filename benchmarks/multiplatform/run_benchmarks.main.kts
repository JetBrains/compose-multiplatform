#!/usr/bin/env kotlin
import java.io.File

enum class Platform(val platformName: String) {
    MACOS("macos"),
    DESKTOP("desktop"),
    WEB("web"),
    WASM_SDL("wasm-sdl"),
    WASM_SDL_WASMTIME("wasm-sdl-wasmtime"),
    IOS("ios"),
    ANDROID("android");

    companion object {
        fun fromString(name: String): Platform =
            entries.find {
                it.platformName.equals(name, ignoreCase = true) ||
                    (it == WEB && (
                        name.equals("wasm-web", ignoreCase = true) ||
                        name.equals("wasm_web", ignoreCase = true)
                    )) ||
                    (it == WASM_SDL_WASMTIME && (
                        name.equals("wasmtime", ignoreCase = true) ||
                        name.equals("wasm-sdl-wasmtime", ignoreCase = true) ||
                        name.equals("wasm_sdl_wasmtime", ignoreCase = true) ||
                        name.equals("wasmtime-wasm-sdl", ignoreCase = true) ||
                        name.equals("wasmtime_wasm_sdl", ignoreCase = true)
                    ))
            } ?: throw IllegalArgumentException("Unsupported platform: $name. Supported: ${entries.joinToString { it.platformName }}, wasmtime-wasm-sdl, wasm-web")
    }
}

/**
 * Usage: ./run_benchmarks.main.kts <platform> [runs=1] [benchmarks=<benchmarkName>] [version=<version>] [any other gradle args]
 *
 * Example: ./run_benchmarks.main.kts macos benchmarks=LazyList runs=3 version=1.10.0
 *
 * JSON results are archived to: benchmarks/build/benchmarks/archive/${platform}/${version}_run${runIndex}
 */
fun main(args: Array<String>) {
    if (args.isEmpty()) {
        println("Usage: ./run_benchmarks.main.kts <platform> [runs=1] [benchmarks=<benchmarkName>] [version=<version>] [any other gradle args]")
        println("Platforms: ${Platform.entries.joinToString { it.platformName }}")
        println("Arguments:")
        println("  runs=<number> (default: 1)")
        println("  benchmarks=<name1,name2,...>")
        println("  version=<version>")
        println("  separateProcess=true|false (default: false)")
        println("  any other gradle args")
        return
    }

    val platform = Platform.fromString(args[0])
    val remainingArgs = args.drop(1)
    
    val argMap = remainingArgs.associate {
        val split = it.split("=", limit = 2)
        if (split.size == 2) split[0] to split[1] else it to ""
    }.toMutableMap()

    val runs = argMap.remove("runs")?.toIntOrNull() ?: 1
    val versionArg = argMap.remove("version")
    val version = versionArg ?: getCurrentComposeVersion()
    val benchmarkName = argMap["benchmarks"]
    val startup = argMap["modes"]?.contains("startup", ignoreCase = true) ?: false
    val separateProcess = argMap.remove("separateProcess")?.toBoolean() ?: startup

    println("Running benchmarks for platform: ${platform.platformName}")
    println("Compose version: $version")
    println("Number of runs: $runs")
    println("Separate process: $separateProcess")
    println("Startup mode: $startup")
    println("Run server: ${platform == Platform.WEB}")
    benchmarkName?.let { println("Filtering by benchmark: $it") }

    if (runs <= 0) {
        println("Nothing to run (runs=$runs)")
        return
    }

    val tomlFile = File("gradle/libs.versions.toml")
    val originalTomlContent = if (versionArg != null && tomlFile.exists()) tomlFile.readText() else null

    try {
        if (versionArg != null) {
            updateComposeVersion(version)
        }

        for (i in 1..runs) {
            println("\nRun $i/$runs...")
            // Clean up previous results to ensure we don't archive old ones
            val resultsDir = File("benchmarks/build/benchmarks/json-reports")
            if (resultsDir.exists()) {
                resultsDir.listFiles { f -> f.extension == "json" }?.forEach { it.delete() }
            }
            
            executeBenchmarks(version, i, platform, separateProcess, benchmarkName, argMap)
            collectResults(platform, version, i, benchmarkName, argMap)
        }
    } finally {
        if (originalTomlContent != null) {
            tomlFile.writeText(originalTomlContent)
            println("Restored gradle/libs.versions.toml")
        }
    }
}

fun collectResults(
    platform: Platform,
    version: String,
    runIndex: Int,
    benchmarkName: String? = null,
    extraArgs: Map<String, String> = emptyMap()
) {
    val resultsDir = File("benchmarks/build/benchmarks/json-reports")
    if (!resultsDir.exists()) return

    val reportFiles = resultsDir.listFiles { f -> f.extension == "json" } ?: return
    if (reportFiles.isEmpty()) return

    val frameCount = extraArgs["frameCount"]
    val warmupCount = extraArgs["warmupCount"]
    val forwardedConfig = extraArgs.filterKeys { it !in setOf("benchmarks", "frameCount", "warmupCount") }.toSortedMap()
    val isDefaultRun = benchmarkName == null &&
        (frameCount == null || frameCount == "1000") &&
        (warmupCount == null || warmupCount == "100") &&
        forwardedConfig.isEmpty()

    val archiveDirName = if (isDefaultRun) {
        "${version}_run${runIndex}"
    } else {
        val benchTag = (benchmarkName ?: "all").replace(",", "_")
        val condTag = "${frameCount ?: "1000"}x${warmupCount ?: "100"}"
        val configTag = forwardedConfig.entries.joinToString("_") { (key, value) ->
            "${key}-${value}".replace(Regex("[^A-Za-z0-9.-]"), "_")
        }.takeIf { it.isNotEmpty() }?.let { "_${it}" } ?: ""
        "${version}_${benchTag}_${condTag}${configTag}_run${runIndex}"
    }

    val archiveDir = File("benchmarks/build/benchmarks/archive/${platform.platformName}/$archiveDirName")
    archiveDir.mkdirs()

    reportFiles.forEach { file ->
        val targetFile = File(archiveDir, file.name)
        if (targetFile.exists()) {
            targetFile.delete()
        }
        if (file.renameTo(targetFile)) {
            println("Archived ${file.name} to ${targetFile.path}")
        }
    }
}

fun getCurrentComposeVersion(): String {
    val tomlFile = File("gradle/libs.versions.toml")
    if (!tomlFile.exists()) return "unknown"
    val content = tomlFile.readText()
    val match = Regex("""compose-multiplatform\s*=\s*"([^"]+)"""").find(content)
    return match?.groupValues?.get(1) ?: "unknown"
}

fun updateComposeVersion(version: String) {
    val tomlFile = File("gradle/libs.versions.toml")
    if (!tomlFile.exists()) return
    val content = tomlFile.readText()
    val newContent = content.replace(Regex("""compose-multiplatform\s*=\s*"[^"]+""""), "compose-multiplatform = \"$version\"")
    tomlFile.writeText(newContent)
    println("Updated gradle/libs.versions.toml to version $version")
}

fun executeBenchmarks(
    version: String, 
    runIndex: Int,
    platform: Platform,
    separateProcess: Boolean,
    benchmarkName: String?,
    extraArgs: Map<String, String>
) {
    val runServer = platform == Platform.WEB

    val (versionedExecutable, defaultExecutable, task) = when (platform) {
        Platform.MACOS -> Triple(
            File("benchmarks/build/bin/macosArm64/releaseExecutable/benchmarks-$version.kexe"),
            File("benchmarks/build/bin/macosArm64/releaseExecutable/benchmarks.kexe"),
            ":benchmarks:runReleaseExecutableMacosArm64"
        )
        Platform.DESKTOP -> Triple(
            null, 
            null, 
            ":benchmarks:run"
        )
        Platform.WEB -> Triple(
            null,
            null,
            ":benchmarks:wasmJsBrowserProductionRun"
        )
        Platform.WASM_SDL -> Triple(
            null,
            null,
            ":benchmarks:wasmJsSdlBenchmark"
        )
        Platform.WASM_SDL_WASMTIME -> Triple(
            null,
            null,
            ":benchmarks:wasmJsSdlWasmtimeBenchmark"
        )
        Platform.IOS -> Triple(
            null,
            null,
            "ios"
        )
        Platform.ANDROID -> Triple(
            null,
            null,
            "android"
        )
    }

    val runArgs = mutableListOf(
        "versionInfo=${version}_run${runIndex}"
    )
    if (runServer) {
        runArgs.add("runServer=true")
    }

    // Add extra args provided by user, override defaults if necessary
    extraArgs.forEach { (k, v) ->
        if (v.isNotEmpty()) {
            runArgs.add("$k=$v")
        } else {
            runArgs.add(k)
        }
    }

    if (runServer) {
        println("Starting benchmark server in background...")
        // For web, the server is a desktop application with Config.runServer = true
        val serverRunArgs = mutableListOf("runServer=true")
        if (extraArgs.containsKey("saveStatsToJSON")) serverRunArgs.add("saveStatsToJSON=${extraArgs["saveStatsToJSON"]}")
        if (extraArgs.containsKey("saveStatsToCSV")) serverRunArgs.add("saveStatsToCSV=${extraArgs["saveStatsToCSV"]}")

        val classpathFile = File("benchmarks/build/desktopClasspath.txt")
        if (!classpathFile.exists()) {
            println("Building desktop classpath for benchmark server...")
            ProcessBuilder("./gradlew", ":benchmarks:writeDesktopClasspath").inheritIO().start().waitFor()
        }

        val javaBin = System.getProperty("java.home") + "/bin/java"
        val processBuilder = ProcessBuilder(
            javaBin,
            "-cp",
            "@${classpathFile.absolutePath}",
            "Main_desktopKt",
            *serverRunArgs.toTypedArray()
        ).directory(File("benchmarks")).redirectErrorStream(true)
        val serverProcess = processBuilder.start()
        
        val serverOutput = serverProcess.inputStream.bufferedReader()
        val serverStopped = java.util.concurrent.atomic.AtomicBoolean(false)
        
        // Thread to monitor server output
        val monitorThread = Thread {
            try {
                var line: String?
                while (serverOutput.readLine().also { line = it } != null) {
                    println("[SERVER] $line")
                    if (line?.contains("Benchmark server stopped") == true) {
                        println("Detected server stop signal.")
                        serverStopped.set(true)
                        break
                    }
                }
            } catch (e: Exception) {
                // Ignore
            }
        }
        monitorThread.start()
        
        // Wait for server to start and respond on port 8090
        val serverReadyTimeout = 30000L
        val pollStart = System.currentTimeMillis()
        var serverReady = false
        while (System.currentTimeMillis() - pollStart < serverReadyTimeout) {
            try {
                val conn = (java.net.URI("http://localhost:8090/").toURL().openConnection() as java.net.HttpURLConnection).apply {
                    connectTimeout = 500
                    readTimeout = 500
                }
                if (conn.responseCode == 200) {
                    serverReady = true
                    conn.disconnect()
                    break
                }
                conn.disconnect()
            } catch (_: Exception) {
                Thread.sleep(500)
            }
        }
        if (serverReady) {
            println("Benchmark server is ready and accepting requests.")
        } else {
            println("Warning: Benchmark server did not respond within timeout, proceeding anyway...")
        }
        
        try {
            executeBenchmarksWithPlatform(version, platform, task, runArgs, versionedExecutable, defaultExecutable, separateProcess,
                serverStopped, benchmarkName)
        } finally {
            println("Stopping benchmark server...")
            serverProcess.destroy()
            // Make sure the server is really dead as it might have spawned other processes
            serverProcess.destroyForcibly()
            monitorThread.interrupt()
        }
    } else {
        executeBenchmarksWithPlatform(version, platform, task, runArgs, versionedExecutable, defaultExecutable, separateProcess,
            null, benchmarkName)
    }
}

fun executeBenchmarksWithPlatform(
    version: String,
    platform: Platform,
    task: String,
    runArgs: List<String>,
    versionedExecutable: File?,
    defaultExecutable: File?,
    separateProcess: Boolean,
    serverStopped: java.util.concurrent.atomic.AtomicBoolean?,
    benchmarksToRun: String?
) {
    if (separateProcess) {
        println("Running benchmarks in separate processes...")
        val benchmarks = if (!benchmarksToRun.isNullOrBlank()) {
            benchmarksToRun.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        } else {
            listBenchmarks()
        }
        for (benchmark in benchmarks) {
            println("\n--- Running benchmark: $benchmark ---")
            val benchmarkArgs = runArgs.toMutableList()
            // Replace or add benchmarks parameter
            benchmarkArgs.removeIf { it.startsWith("benchmarks=") }
            benchmarkArgs.add("benchmarks=$benchmark")
            executeBenchmarksOnce(version, platform, task, benchmarkArgs, versionedExecutable, defaultExecutable, serverStopped)
        }
    } else {
        executeBenchmarksOnce(version, platform, task, runArgs, versionedExecutable, defaultExecutable, serverStopped)
    }
}

fun listBenchmarks(): List<String> {
    println("Fetching list of benchmarks using desktop run task...")

    val process = ProcessBuilder(
        "./gradlew", ":benchmarks:run",
        "-PrunArguments=listBenchmarks=true"
    ).start()
    val output = process.inputStream.bufferedReader().readText()
    process.waitFor()
    
    val benchmarks = mutableListOf<String>()
    var inList = false
    output.lines().forEach { line ->
        if (line.contains("AVAILABLE_BENCHMARKS_START")) {
            inList = true
        } else if (line.contains("AVAILABLE_BENCHMARKS_END")) {
            inList = false
        } else if (inList && line.isNotBlank()) {
            benchmarks.add(line.trim())
        }
    }
    
    if (benchmarks.isEmpty()) {
        println("Warning: Could not fetch benchmarks list. Output: $output")
    }
    return benchmarks
}

fun executeBenchmarksOnce(
    version: String, 
    platform: Platform,
    task: String,
    runArgs: List<String>,
    versionedExecutable: File?,
    defaultExecutable: File?,
    serverStopped: java.util.concurrent.atomic.AtomicBoolean?
) {
    if (platform == Platform.ANDROID) {
        println("Running version $version on Android...")
        val processBuilder = ProcessBuilder(
            "./run_android_benchmarks.main.kts",
            *runArgs.toTypedArray()
        ).inheritIO()
        val process = processBuilder.start()
        val exitCode = process.waitFor()
        if (exitCode != 0) {
            println("Warning: Android Benchmark run failed with exit code $exitCode")
        }
        return
    }

    if (platform == Platform.IOS) {
        println("Running version $version on iOS...")
        val processBuilder = ProcessBuilder(
            "./run_ios_benchmarks.main.kts",
            *runArgs.toTypedArray()
        ).inheritIO()
        val process = processBuilder.start()
        val exitCode = process.waitFor()
        if (exitCode != 0) {
            println("Warning: iOS Benchmark run failed with exit code $exitCode")
        }
        return
    }

    if (versionedExecutable != null && versionedExecutable.exists()) {
        println("Using existing executable for version $version: ${versionedExecutable.absolutePath}")

        val process = ProcessBuilder(versionedExecutable.absolutePath, *runArgs.toTypedArray())
            .directory(File("benchmarks")).inheritIO().start()
        
        val exitCode = process.waitFor()
        if (exitCode != 0) {
            println("Warning: Benchmark run failed with exit code $exitCode")
        }
    } else {
        if (versionedExecutable == null) {
            println("Running version $version via gradle task $task...")
        } else {
            println("Executable for version $version not found. Building...")
        }

        val processBuilder = ProcessBuilder(
            "./gradlew", task,
            "-PrunArguments=${runArgs.joinToString(" ")}"
        ).inheritIO()
        
        val process = processBuilder.start()

        val exitCode = if (platform == Platform.WEB) {
            println("Waiting for benchmarks to complete (timeout 5m)...")

            // Background thread to check when webpack is up on 8080 and ensure browser opens
            val browserOpener = Thread {
                val webpackTimeout = 60000L
                val start = System.currentTimeMillis()
                while (System.currentTimeMillis() - start < webpackTimeout && serverStopped?.get() != true) {
                    try {
                        val conn = (java.net.URI("http://localhost:8080/").toURL().openConnection() as java.net.HttpURLConnection).apply {
                            connectTimeout = 500
                            readTimeout = 500
                        }
                        if (conn.responseCode == 200) {
                            conn.disconnect()
                            println("Webpack dev server is ready on port 8080. Opening browser...")
                            val args = runArgs.mapIndexed { index, arg -> "arg$index=$arg" }.joinToString("&")
                            val url = "http://localhost:8080/?$args"
                            try {
                                ProcessBuilder("open", url).start()
                            } catch (_: Exception) {
                                // Ignore if 'open' is not available
                            }
                            break
                        }
                        conn.disconnect()
                    } catch (_: Exception) {
                        Thread.sleep(500)
                    }
                }
            }
            browserOpener.start()

            // Try to find if results were already saved
            val startTime = System.currentTimeMillis()
            val timeout = 5 * 60 * 1000L
            var completed = false
            
            while (System.currentTimeMillis() - startTime < timeout) {
                if (process.waitFor(10, java.util.concurrent.TimeUnit.SECONDS)) {
                    completed = true
                    break
                }
                
                if (serverStopped?.get() == true) {
                    println("Server stopped signal received. Benchmarks should be finished.")
                    completed = true
                    break
                }
            }
            
            if (!completed) {
                println("Timeout reached or task is non-terminating. Stopping benchmark task...")
            } else {
                println("Stopping benchmark task...")
            }
            process.destroy()
            process.destroyForcibly()
            0 
        } else {
            process.waitFor()
        }

        if (exitCode != 0) {
            println("Warning: Benchmark run failed with exit code $exitCode")
            if (platform == Platform.WASM_SDL || platform == Platform.WASM_SDL_WASMTIME) {
                error("${platform.platformName} benchmark run failed with exit code $exitCode")
            }
        } else if (platform == Platform.MACOS) {
            if (defaultExecutable != null && defaultExecutable.exists()) {
                if (defaultExecutable.renameTo(versionedExecutable!!)) {
                    println("Renamed executable to ${versionedExecutable.name}")
                } else {
                    println("Warning: Failed to rename executable to ${versionedExecutable.name}")
                }
            } else {
                println("Warning: Could not find produced executable at ${defaultExecutable?.absolutePath}")
            }
        }
    }
}

main(args)

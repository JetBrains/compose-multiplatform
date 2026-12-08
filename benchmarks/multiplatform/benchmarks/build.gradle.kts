import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl
import org.jetbrains.kotlin.gradle.targets.js.webpack.KotlinWebpack
import org.jetbrains.kotlin.gradle.targets.wasm.d8.D8Exec
import kotlin.text.replace

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.kotlinSerialization)
    alias(libs.plugins.androidApplication)
}

version = "1.0-SNAPSHOT"

repositories {
    mavenLocal()
    google {
        url = uri("https://cache-redirector.jetbrains.com/dl.google.com/dl/android/maven2")
    }
    mavenCentral {
        url = uri("https://cache-redirector.jetbrains.com/maven-central")
    }
    maven("https://packages.jetbrains.team/maven/p/cmp/dev")
}

kotlin {
    jvm("desktop")

    androidTarget()

    listOf(
        iosX64(),
        iosArm64(),
        iosSimulatorArm64()
    ).forEach { iosTarget ->
        iosTarget.binaries.framework {
            baseName = "benchmarks"
            isStatic = true
        }
    }

    listOf(
        macosX64(),
        macosArm64()
    ).forEach { macosTarget ->
        macosTarget.binaries {
            executable {
                entryPoint = "main"
            }
        }
    }

    @OptIn(ExperimentalWasmDsl::class)
    wasmJs {
        compilerOptions {
            freeCompilerArgs.add("-Xwasm-use-new-exception-proposal")
        }
        binaries.executable()
        d8 {
            runTask {
                // It aborts even on coroutine cancellation exceptions:
                // d8Args.add("--abort-on-uncaught-exception")
            }
        }
        browser()
    }

    js {
        browser()
        binaries.executable()
    }

    applyDefaultHierarchyTemplate()

    sourceSets {
        val commonMain by getting {
            dependencies {
                implementation(project(":compose-scene-impl"))
                implementation(compose.ui)
                implementation(compose.foundation)
                implementation(compose.material)
                implementation(compose.runtime)
                implementation(compose.components.resources)
                implementation("org.jetbrains.compose.material:material-icons-core:1.6.11")
                implementation(libs.kotlinx.serialization.json)
                implementation(libs.kotlinx.io)
                implementation(libs.kotlinx.datetime)
                implementation(libs.ktor.client.core)
                implementation(libs.ktor.client.content.negotiation)
                implementation(libs.ktor.serialization.kotlinx.json)
            }
        }

        val androidMain by getting {
            dependencies {
//                implementation(libs.ktor.client.okhttp)
                implementation("androidx.activity:activity-compose:1.9.3")
            }
        }

        // Intermediate source set for all Skia/Skiko targets (non-Android)
        val skikoMain by creating {
            dependsOn(commonMain)
        }

        val desktopMain by getting {
            dependsOn(skikoMain)
            dependencies {
                implementation(compose.desktop.currentOs)
                runtimeOnly(libs.kotlinx.coroutines.swing)
                implementation(libs.ktor.server.core)
                implementation(libs.ktor.server.netty)
                implementation(libs.ktor.server.content.negotiation)
                implementation(libs.ktor.client.java)
                implementation(libs.ktor.server.cors)
            }
        }

        val appleMain by getting {
            dependsOn(skikoMain)
        }

        val webMain by getting {
            dependsOn(skikoMain)
            dependencies {
                implementation(libs.ktor.client.js)
                implementation(libs.ktor.client.content.negotiation)
                implementation(libs.ktor.serialization.kotlinx.json)
                implementation(libs.kotlinx.browser)
            }
        }
    }
}

android {
    namespace = "org.jetbrains.compose.benchmarks"
    compileSdk = 37
    defaultConfig {
        applicationId = "org.jetbrains.compose.benchmarks"
        minSdk = 24
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"
    }
}

compose.desktop {
    application {
        mainClass = "Main_desktopKt"
    }
}

val runArguments: String? by project

val composeVersion = libs.versions.compose.multiplatform
val kotlinVersion = libs.versions.kotlin

// Handle runArguments property
gradle.taskGraph.whenReady {
    var appArgs = runArguments
        ?.split(" ")
        .orEmpty().let {
            it + listOf("versionInfo=\"${composeVersion.get()} (Kotlin ${kotlinVersion.get()})\"")
        }
        .map {
            it.replace(" ", "%20")
        }

    println("runArguments: $appArgs")

    tasks.named<JavaExec>("run") {
        args(appArgs)
    }
    tasks.forEach { t ->
        if ((t is Exec) && t.name.startsWith("runReleaseExecutableMacos")) {
            t.args(appArgs)
        }
    }
    tasks.named<KotlinWebpack>("wasmJsBrowserProductionRun") {
        val args = appArgs
            .mapIndexed { index, arg -> "arg$index=$arg" }
            .joinToString("&")

        val devServer = devServerProperty.get()
        devServerProperty = devServer.copy(
            port = 8080,
            open = "http://localhost:8080?$args"
        )
    }

    @OptIn(ExperimentalWasmDsl::class)
    tasks.withType<D8Exec>().configureEach {
        inputFileProperty.set(rootProject.layout.buildDirectory.file(
            "wasm/packages/compose-benchmarks-benchmarks/kotlin/launcher.mjs")
        )

        args(appArgs)
    }

    tasks.named<Exec>("wasmJsSdlBenchmark") {
        args(appArgs)
    }

    tasks.named<Exec>("wasmJsSdlWasmtimeBenchmark") {
        args(appArgs)
    }
}


tasks.register("writeDesktopClasspath") {
    dependsOn("desktopJar")
    val outputFile = layout.buildDirectory.file("desktopClasspath.txt")
    val runtimeClasspath = configurations.named("desktopRuntimeClasspath")
    inputs.files(runtimeClasspath)
    outputs.file(outputFile)
    doLast {
        val jarTask = tasks.named<Jar>("desktopJar").get()
        val cp = (listOf(jarTask.archiveFile.get().asFile) + runtimeClasspath.get().files)
            .joinToString(File.pathSeparator) { it.absolutePath }
        outputFile.get().asFile.writeText(cp)
    }
}

tasks.register("buildD8Distribution", Zip::class.java) {
    dependsOn("wasmJsProductionExecutableCompileSync")
    from(rootProject.layout.buildDirectory.file("wasm/packages/compose-benchmarks-benchmarks/kotlin"))
    archiveFileName.set("d8-distribution.zip")
    destinationDirectory.set(rootProject.layout.buildDirectory.dir("distributions"))
}

val buildWasmtimeRunner = tasks.register("buildWasmtimeSdlRunner", Exec::class.java) {
    group = "build"
    description = "Builds the native wasmtime-sdl-runner executable using CMake."
    val runtimeDir = file("runtimes/wasmtime")
    val runnerBuildDir = layout.buildDirectory.dir("wasmtime-sdl-runner").get().asFile
    workingDir = runtimeDir
    doFirst {
        runnerBuildDir.mkdirs()
    }
    commandLine(
        "bash",
        "-c",
        "DEVELOPER_DIR=\${DEVELOPER_DIR:-/Library/Developer/CommandLineTools} cmake -B '${runnerBuildDir.absolutePath}' -S '${runtimeDir.absolutePath}' && DEVELOPER_DIR=\${DEVELOPER_DIR:-/Library/Developer/CommandLineTools} cmake --build '${runnerBuildDir.absolutePath}' --config Release"
    )
}

tasks.register<Exec>("wasmJsSdlBenchmark") {
    group = "benchmark"
    description = "Runs the automated Wasm-in-Native Window (SDL2 / Skiko / Node.js) benchmarks."
    dependsOn("wasmJsProductionExecutableCompileSync")

    workingDir = rootProject.layout.buildDirectory.dir("wasm/packages/compose-benchmarks-benchmarks/kotlin").get().asFile
    environment("BENCHMARK_MODE", "true")
    doFirst {
        val nativeSkiko = project.findProperty("benchmark.nativeSkiko")?.toString()
            ?: System.getenv("SKIKO_NATIVE_GL_ADDON")
            ?: throw GradleException("wasmJsSdlBenchmark requires the native Skiko addon. Set SKIKO_NATIVE_GL_ADDON or -Pbenchmark.nativeSkiko=/path/to/native_skiko.node.")
        val nativeSkikoFile = project.file(nativeSkiko)
        if (!nativeSkikoFile.isFile) {
            throw GradleException("Native Skiko addon not found at $nativeSkikoFile (configure SKIKO_NATIVE_GL_ADDON or -Pbenchmark.nativeSkiko).")
        }
        environment("SKIKO_NATIVE_GL_ADDON", nativeSkikoFile.absolutePath)
    }

    val nodeExecutable = project.findProperty("node.executable")?.toString()
        ?: System.getenv("NODE_BINARY")
        ?: sequenceOf(
            System.getenv("PATH")?.split(File.pathSeparatorChar)?.map { File(it, "node") }?.asSequence() ?: emptySequence(),
            sequenceOf(File("/opt/homebrew/bin/node"), File("/usr/local/bin/node"), File("/usr/bin/node"))
        ).flatten().firstOrNull { it.canExecute() }?.absolutePath
        ?: "node"

    executable = nodeExecutable
    args("launcher_sdl.mjs", "--launcher=node")
}

tasks.register("wasmJsSdlNodeBenchmark") {
    group = "benchmark"
    description = "Runs the automated Wasm-in-Native Window benchmarks on the Node.js runtime."
    dependsOn("wasmJsSdlBenchmark")
}

tasks.register<Exec>("wasmJsSdlWasmtimeBenchmark") {
    group = "benchmark"
    description = "Runs the automated Wasm-in-Native Window benchmarks on the Wasmtime runtime."
    dependsOn("wasmJsProductionExecutableCompileSync")
    dependsOn(buildWasmtimeRunner)

    workingDir = rootProject.layout.buildDirectory.dir("wasm/packages/compose-benchmarks-benchmarks/kotlin").get().asFile
    environment("BENCHMARK_MODE", "true")

    val runnerBuildDir = layout.buildDirectory.dir("wasmtime-sdl-runner").get().asFile
    val runnerExe = File(runnerBuildDir, "wasmtime-sdl-runner")
    environment("WASMTIME_SDL_RUNNER", runnerExe.absolutePath)

    val nodeExecutable = project.findProperty("node.executable")?.toString()
        ?: System.getenv("NODE_BINARY")
        ?: sequenceOf(
            System.getenv("PATH")?.split(File.pathSeparatorChar)?.map { File(it, "node") }?.asSequence() ?: emptySequence(),
            sequenceOf(File("/opt/homebrew/bin/node"), File("/usr/local/bin/node"), File("/usr/bin/node"))
        ).flatten().firstOrNull { it.canExecute() }?.absolutePath
        ?: "node"

    executable = nodeExecutable
    args("launcher_sdl.mjs", "--launcher=wasmtime")
}

tasks.register("runBrowserAndSaveStats") {
    fun printProcessOutput(inputStream: java.io.InputStream) {
        Thread {
            inputStream.bufferedReader().use { reader ->
                reader.lines().forEach { line ->
                    println(line)
                }
            }
        }.start()
    }

    fun runCommand(vararg command: String): Process {
        return ProcessBuilder(*command).start().also {
            printProcessOutput(it.inputStream)
            printProcessOutput(it.errorStream)
        }
    }

    doFirst {
        var serverProcess: Process? = null
        var clientProcess: Process? = null
        try {
            serverProcess = runCommand("./gradlew", "benchmarks:run",
                "-PrunArguments=runServer=true saveStatsToJSON=true")

            clientProcess = runCommand("./gradlew", "benchmarks:wasmJsBrowserProductionRun",
                "-PrunArguments=$runArguments saveStatsToJSON=true")

            serverProcess.waitFor()
        } catch (e: Throwable) {
            e.printStackTrace()
        } finally {
            serverProcess?.destroy()
            clientProcess?.destroy()
        }
    }
}

tasks.withType<org.jetbrains.kotlin.gradle.targets.wasm.binaryen.BinaryenExec>().configureEach {
    binaryenArgs.add("-g") // keep the readable names
}

@OptIn(ExperimentalWasmDsl::class)
project.the<org.jetbrains.kotlin.gradle.targets.wasm.binaryen.BinaryenEnvSpec>().apply {
    // version = "122" // change only if needed
}

val jsOrWasmRegex = Regex("js|wasm")

// not needed for now
/*
configurations.all {
    resolutionStrategy.eachDependency {
        if (requested.group.startsWith("org.jetbrains.skiko") &&
            jsOrWasmRegex.containsMatchIn(requested.name)
        ) {
            // to keep the readable names from Skiko
            useVersion(requested.version!! + "+profiling")
        }
    }
}
*/

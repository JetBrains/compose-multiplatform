package org.jetbrains.compose.desktop.application.internal

import org.gradle.api.file.Directory
import org.gradle.process.ExecOperations
import org.jetbrains.compose.desktop.application.dsl.AotConfiguration
import org.jetbrains.compose.internal.utils.OS
import org.jetbrains.compose.internal.utils.currentOS
import org.jetbrains.compose.internal.utils.executePackagedApp
import org.jetbrains.compose.internal.utils.packagedAppJarFilesDir
import org.jetbrains.compose.internal.utils.packagedAppRootDir
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Runs the packaged app (the app image in [appImageRootDir]) in order to create the class archive of the given
 * [aotConfig].
 *
 * Note that on macOS this must be done before the app is signed, as adding the archive invalidates the signature.
 */
internal fun ExecOperations.executeAotTrainingRun(
    appImageRootDir: Directory,
    packageName: String,
    aotConfig: AotConfiguration
) {
    // Before running the app, replace the 'java-options' corresponding to
    // AotMode.runtimeJvmArgs with AotMode.trainingRunJvmArgs
    // This must be done because, for example, -XX:SharedArchiveFile and
    // -XX:ArchiveClassesAtExit can't be used at the same time
    val packagedRootDir = packagedAppRootDir(appImageRootDir, packageName = packageName)
    val appDir = packagedAppJarFilesDir(packagedRootDir)
    val cfgFile = appDir.asFile.resolve("$packageName.cfg")
    val cfgFileTempCopy = File(cfgFile.parentFile, "${cfgFile.name}.tmp")

    if (currentOS == OS.Windows) {
        unifyJarModificationTimesForMsi(appDir.asFile)
    }

    // Save the cfg file before making changes for the archive-creating run
    Files.copy(cfgFile.toPath(), cfgFileTempCopy.toPath(), StandardCopyOption.REPLACE_EXISTING)
    try {
        // Edit the cfg file
        cfgFile.outputStream().bufferedWriter().use { output ->
            // Copy lines, filtering the mode's runtime options
            val runtimeOptionCfgLines = aotConfig.runtimeJvmArgs
                .mapTo(mutableSetOf()) { "java-options=$it" }
            cfgFileTempCopy.useLines { lines ->
                lines.forEach { line ->
                    if (line !in runtimeOptionCfgLines) {
                        output.appendLine(line)
                    }
                }
            }

            // Append the AOT mode's training-run options
            val trainingRunArgs = aotConfig.mode.trainingRunJvmArgs().toSet()
            for (arg in trainingRunArgs) {
                output.appendLine("java-options=$arg")
            }
        }

        // Run the app to create the archive
        executePackagedApp(
            appImageRootDir = appImageRootDir,
            packageName = packageName
        )
    } finally {
        // Restore the cfg file
        Files.move(cfgFileTempCopy.toPath(), cfgFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }
}

package org.jetbrains.compose.desktop.application.internal

import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.compose.internal.utils.MacUtils
import org.jetbrains.compose.internal.utils.UnixUtils
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption

/**
 * Sets the modification times of the app's files in the given package (DMG, DEB or RPM) to the ones in the app image
 * the package was created from, if they differ.
 *
 * This is a workaround for jpackage not preserving the modification times when copying the app image into the
 * package (and for RPM, the `cp -r` in the `%install` section of the spec jpackage generates doesn't preserve them
 * either). The JVM rejects a class archive (AppCDS or AOT cache) when the modification times of the jars differ from
 * the ones recorded in it when it was created, so an app installed from the package would run without it.
 *
 * Note that the DMG created by jpackage is not signed, and the app's signature doesn't cover modification times, so
 * neither is affected.
 *
 * @param targetFormat The package format; [TargetFormat.Dmg], [TargetFormat.Deb] or [TargetFormat.Rpm].
 * @param packageFile The package file created by jpackage.
 * @param appDir The app directory in the app image the package was created from; `<packageName>.app` on macOS and
 * `<packageName>` on Linux.
 * @param jpackageTempDir The directory jpackage was given with `--temp`; required for DEB and RPM, which are rebuilt
 * from the files jpackage prepared there.
 * @param workDir A directory for temporary files.
 */
internal fun ExternalToolRunner.restorePackageModificationTimes(
    targetFormat: TargetFormat,
    packageFile: File,
    appDir: File,
    jpackageTempDir: File?,
    workDir: File
) {
    val packagedApp = when (targetFormat) {
        TargetFormat.Dmg -> DmgApp(runTool = this, dmg = packageFile, appDir = appDir, workDir = workDir)
        TargetFormat.Deb -> DebApp(
            runTool = this,
            packageFile = packageFile,
            appDir = appDir,
            jpackageTempDir = requireNotNull(jpackageTempDir) { "jpackageTempDir is required for $targetFormat" },
            workDir = workDir
        )
        TargetFormat.Rpm -> RpmApp(
            runTool = this,
            packageFile = packageFile,
            appDir = appDir,
            jpackageTempDir = requireNotNull(jpackageTempDir) { "jpackageTempDir is required for $targetFormat" }
        )
        else -> throw IllegalArgumentException("Unsupported target format: $targetFormat")
    }

    val appModificationTimes = appDir.modificationTimesInSeconds()

    // Returns the paths of the app's files in the package whose modification times differ from the ones in appDir.
    // The times are compared in whole seconds because the packages only store whole seconds (e.g. the DMG's
    // filesystem, HFS+), so the milliseconds can't be restored. This is enough for the JVM, which also compares whole
    // seconds.
    // Note that files jpackage doesn't put into the package (e.g. `.jpackage.xml`) are skipped.
    fun mismatchedFilePaths(): List<String> {
        val packageModificationTimes = packagedApp.modificationTimesInSeconds()
        return appModificationTimes.mapNotNull { (path, modificationTime) ->
            val packageModificationTime = packageModificationTimes[path]
            path.takeIf { (packageModificationTime != null) && (packageModificationTime != modificationTime) }
        }
    }

    workDir.deleteRecursively()
    workDir.mkdirs()
    try {
        if (mismatchedFilePaths().isEmpty())
            return

        packagedApp.restoreModificationTimes()

        // Check the result
        val mismatchedPaths = mismatchedFilePaths()
        check(mismatchedPaths.isEmpty()) {
            "Failed to set the modification times of ${mismatchedPaths.size} files in $packageFile, " +
                "e.g. ${mismatchedPaths.first()}"
        }
    } finally {
        workDir.deleteRecursively()
    }
}

/**
 * The app in a package of a specific format.
 */
private interface PackagedApp {

    /**
     * Returns the modification times, in whole seconds, of the app's regular files in the package, keyed by their
     * paths relative to the app's directory.
     */
    fun modificationTimesInSeconds(): Map<String, Long>

    /**
     * Recreates the package with the modification times of the app's files set to the ones in the app image.
     */
    fun restoreModificationTimes()
}

/**
 * The app in a DMG; the modification times are restored in a writable copy of the DMG, which then replaces it.
 */
private class DmgApp(
    private val runTool: ExternalToolRunner,
    private val dmg: File,
    private val appDir: File,
    private val workDir: File
) : PackagedApp {

    /**
     * Mounts the given disk image, calls the given function with the app in it, and unmounts the image.
     */
    private fun <T> withMountedApp(image: File, readOnly: Boolean, block: (app: File) -> T): T {
        val mountPoint = workDir.resolve("mount").apply { mkdirs() }
        runTool(
            tool = MacUtils.hdiutil,
            args = listOfNotNull(
                "attach",
                if (readOnly) "-readonly" else null,
                "-nobrowse",
                "-noautoopen",
                "-mountpoint", mountPoint.absolutePath,
                image.absolutePath
            )
        )
        try {
            return block(mountPoint.resolve(appDir.name))
        } finally {
            runTool(tool = MacUtils.hdiutil, args = listOf("detach", mountPoint.absolutePath))
        }
    }

    override fun modificationTimesInSeconds() = withMountedApp(dmg, readOnly = true) { app ->
        app.modificationTimesInSeconds()
    }

    override fun restoreModificationTimes() {
        val writableDmg = workDir.resolve("writable.dmg")
        runTool(
            tool = MacUtils.hdiutil,
            args = listOf("convert", dmg.absolutePath, "-format", "UDRW", "-o", writableDmg.absolutePath)
        )
        withMountedApp(writableDmg, readOnly = false) { app ->
            copyModificationTimes(from = appDir, to = app)
        }
        runTool(
            tool = MacUtils.hdiutil,
            args = listOf("convert", writableDmg.absolutePath, "-format", "UDZO", "-ov", "-o", dmg.absolutePath)
        )
    }
}

/**
 * The app in a DEB or RPM package; the modification times are restored in the files jpackage prepared in its
 * temporary directory, and the package is rebuilt from them with the same command jpackage builds it with.
 */
private abstract class LinuxPackagedApp(
    protected val runTool: ExternalToolRunner,
    protected val packageFile: File,
    protected val appDir: File,
    protected val jpackageTempDir: File
) : PackagedApp {

    /**
     * The directory jpackage builds the package from; it copies the app image into `image/<installation dir>`
     * (`images/<installation dir>` in older versions, e.g. 21) in its temporary directory.
     */
    protected val packageRootDir: File by lazy {
        listOf("image", "images")
            .map { jpackageTempDir.resolve(it) }
            .singleOrNull { it.isDirectory }
            ?: error("No single image or images directory found in $jpackageTempDir")
    }

    override fun restoreModificationTimes() {
        copyModificationTimes(from = appDir, to = findAppDir(rootDir = packageRootDir, appDirName = appDir.name))
        rebuildPackage()
    }

    /**
     * Rebuilds the package from [packageRootDir].
     */
    protected abstract fun rebuildPackage()
}

private class DebApp(
    runTool: ExternalToolRunner,
    packageFile: File,
    appDir: File,
    jpackageTempDir: File,
    private val workDir: File
) : LinuxPackagedApp(runTool, packageFile, appDir, jpackageTempDir) {

    override fun modificationTimesInSeconds(): Map<String, Long> {
        val extractedDir = workDir.resolve("extracted")
        extractedDir.deleteRecursively()
        runTool(tool = UnixUtils.dpkgDeb, args = listOf("-x", packageFile.absolutePath, extractedDir.absolutePath))
        try {
            return findAppDir(rootDir = extractedDir, appDirName = appDir.name).modificationTimesInSeconds()
        } finally {
            extractedDir.deleteRecursively()
        }
    }

    override fun rebuildPackage() {
        runTool(
            tool = UnixUtils.fakeroot,
            args = listOf(
                UnixUtils.dpkgDeb.absolutePath,
                "-b",
                packageRootDir.absolutePath,
                packageFile.absolutePath
            )
        )
    }
}

private class RpmApp(
    runTool: ExternalToolRunner,
    packageFile: File,
    appDir: File,
    jpackageTempDir: File
) : LinuxPackagedApp(runTool, packageFile, appDir, jpackageTempDir) {

    override fun modificationTimesInSeconds(): Map<String, Long> {
        // Lines of "<modification time> <absolute path>"
        var output = ""
        runTool(
            tool = UnixUtils.rpm,
            args = listOf("-qp", "--queryformat", "[%{FILEMTIMES} %{FILENAMES}\\n]", packageFile.absolutePath),
            processStdout = { output = it }
        )
        val modificationTimeByPath = output.lineSequence()
            .filter { it.isNotBlank() }
            .associate { line ->
                val (modificationTime, path) = line.split(" ", limit = 2)
                path to modificationTime.toLong()
            }

        // Find the app's directory by its launcher configuration file
        val cfgFilePath = "lib/app/${appDir.name}.cfg"
        val appDirPath = modificationTimeByPath.keys
            .singleOrNull { it.endsWith("/$cfgFilePath") }
            ?.removeSuffix(cfgFilePath)
            ?: error("$cfgFilePath not found in $packageFile")
        return modificationTimeByPath
            .filterKeys { it.startsWith(appDirPath) }
            .mapKeys { (path, _) -> path.removePrefix(appDirPath) }
    }

    override fun rebuildPackage() {
        // Make the spec copy the app's files into the build root with their modification times
        val specFile = jpackageTempDir.resolve("SPECS").listFiles { file -> file.extension == "spec" }
            ?.singleOrNull()
            ?: error("No spec file found in ${jpackageTempDir.resolve("SPECS")}")
        val spec = specFile.readText()
        val copyCommand = "cp -r %{_sourcedir}"
        check(copyCommand in spec) {
            "Unexpected spec file created by jpackage: '$copyCommand' not found in $specFile"
        }
        specFile.writeText(spec.replace(copyCommand, "cp -r --preserve=timestamps %{_sourcedir}"))

        runTool(
            tool = UnixUtils.rpmbuild,
            args = listOf(
                "-bb", specFile.absolutePath,
                "--define", "%_sourcedir ${packageRootDir.absolutePath}",
                "--define", "%_rpmdir ${packageFile.parentFile.absolutePath}",
                "--define", "%_topdir ${jpackageTempDir.absolutePath}",
                "--define", "%_rpmfilename ${packageFile.name}"
            )
        )
    }
}

/**
 * Returns the modification times, in whole seconds, of the regular files in this directory, keyed by their paths
 * relative to it.
 */
private fun File.modificationTimesInSeconds(): Map<String, Long> = walk()
    .filter { Files.isRegularFile(it.toPath(), LinkOption.NOFOLLOW_LINKS) }
    .associate { it.relativeTo(this).path to it.lastModified() / 1000 }

/**
 * Sets the modification times of the regular files in [to], a copy of [from], to the ones in [from]. Files missing
 * from [to] are skipped.
 */
private fun copyModificationTimes(from: File, to: File) {
    from.walk()
        .filter { Files.isRegularFile(it.toPath(), LinkOption.NOFOLLOW_LINKS) }
        .forEach { file ->
            val copy = File(to, file.relativeTo(from).path)
            if (copy.exists()) {
                copy.setLastModified(file.lastModified())
            }
        }
}

/**
 * Returns the app's directory (the one containing `lib/app/<appDirName>.cfg`) under the given directory.
 */
private fun findAppDir(rootDir: File, appDirName: String): File {
    val cfgFileName = "$appDirName.cfg"
    return rootDir.walk()
        .singleOrNull { file ->
            file.isFile && (file.name == cfgFileName) &&
                (file.parentFile.name == "app") && (file.parentFile.parentFile.name == "lib")
        }
        ?.parentFile?.parentFile?.parentFile
        ?: error("No single app directory with lib/app/$cfgFileName found in $rootDir")
}

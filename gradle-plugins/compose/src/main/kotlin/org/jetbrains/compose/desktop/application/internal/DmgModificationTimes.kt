package org.jetbrains.compose.desktop.application.internal

import org.jetbrains.compose.internal.utils.MacUtils
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption

/**
 * Sets the modification times of the app's files in the given DMG to the ones in the app image the DMG was created
 * from, if they differ.
 *
 * This is a workaround for jpackage not preserving the modification times when copying the app image into the DMG.
 * The JVM rejects a class archive (AppCDS or AOT cache) when the modification times of the jars differ from the ones
 * recorded in it when it was created, so an app installed from the DMG would run without it.
 *
 * Note that the DMG created by jpackage is not signed, and the app's signature doesn't cover modification times, so
 * neither is affected.
 *
 * @param dmg The DMG file.
 * @param appDir The app directory (`<packageName>.app`) in the app image the DMG was created from.
 * @param workDir A directory for temporary files.
 */
internal fun ExternalToolRunner.restoreDmgModificationTimes(dmg: File, appDir: File, workDir: File) {
    // The paths of the app's regular files, relative to its directory
    val appFilePaths = appDir.walk()
        .filter { Files.isRegularFile(it.toPath(), LinkOption.NOFOLLOW_LINKS) }
        .map { it.relativeTo(appDir).path }
        .toList()

    // Returns the paths of the files in the given app whose modification times differ from the ones in appDir.
    // The times are compared in whole seconds because the DMG's filesystem (HFS+) only stores whole seconds, so the
    // milliseconds can't be restored. This is enough for the JVM, which also compares whole seconds.
    // Note that jpackage doesn't copy some files (e.g. `.jpackage.xml`) into the DMG, so those are skipped.
    fun mismatchedFilePaths(app: File) = appFilePaths.filter { path ->
        val file = File(app, path)
        file.exists() && (file.lastModified() / 1000 != File(appDir, path).lastModified() / 1000)
    }

    workDir.deleteRecursively()
    val mountPoint = workDir.resolve("mount").apply { mkdirs() }

    // Mounts the given disk image, calls the given function with the app in it, and unmounts the image
    fun <T> withMountedApp(image: File, readOnly: Boolean, block: (app: File) -> T): T {
        this(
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
            this(tool = MacUtils.hdiutil, args = listOf("detach", mountPoint.absolutePath))
        }
    }

    try {
        val hasMismatchedFiles = withMountedApp(dmg, readOnly = true) { app ->
            mismatchedFilePaths(app).isNotEmpty()
        }
        if (!hasMismatchedFiles)
            return

        // Convert the DMG to a writable image, fix the modification times, and convert it back
        val writableDmg = workDir.resolve("writable.dmg")
        this(
            tool = MacUtils.hdiutil,
            args = listOf("convert", dmg.absolutePath, "-format", "UDRW", "-o", writableDmg.absolutePath)
        )
        withMountedApp(writableDmg, readOnly = false) { app ->
            for (path in mismatchedFilePaths(app)) {
                File(app, path).setLastModified(File(appDir, path).lastModified())
            }
        }
        this(
            tool = MacUtils.hdiutil,
            args = listOf("convert", writableDmg.absolutePath, "-format", "UDZO", "-ov", "-o", dmg.absolutePath)
        )

        // Check the result
        val mismatchedPaths = withMountedApp(dmg, readOnly = true) { app ->
            mismatchedFilePaths(app)
        }
        check(mismatchedPaths.isEmpty()) {
            "Failed to set the modification times of ${mismatchedPaths.size} files in $dmg, " +
                "e.g. ${mismatchedPaths.first()}"
        }
    } finally {
        workDir.deleteRecursively()
    }
}

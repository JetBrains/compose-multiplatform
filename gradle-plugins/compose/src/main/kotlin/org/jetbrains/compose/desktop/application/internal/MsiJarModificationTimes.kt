package org.jetbrains.compose.desktop.application.internal

import org.gradle.api.logging.Logger
import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import java.io.File
import java.net.URI
import java.nio.file.FileSystems
import java.nio.file.Files
import java.util.concurrent.TimeUnit

/**
 * The package formats that need the workaround of [writeMsiTemplateSettingJarModificationTimes].
 *
 * Note that jpackage creates an EXE by wrapping an MSI.
 */
internal val formatsInstalledByMsi: Set<TargetFormat> = setOf(TargetFormat.Msi, TargetFormat.Exe)

/**
 * Sets the modification times of all the jars in the given directory to the same time, and one that an MSI preserves
 * (see [writeMsiTemplateSettingJarModificationTimes]) when it's installed with the UTC offset it was created with.
 *
 * This must be done before the AOT training run, as it records the modification times in the class archive.
 */
internal fun unifyJarModificationTimesForMsi(appJarsDir: File) {
    val now = System.currentTimeMillis()
    val time = now - now % MSI_TIME_PRECISION_MILLIS
    for (jar in appJarsDir.jarFiles()) {
        check(jar.setLastModified(time)) { "Failed to set the modification time of $jar" }
    }
}

/**
 * Writes a WiX template (`main.wxs`) into [jpackageResourceDir], which makes jpackage create an MSI that sets the
 * modification times of the installed app's jars to the (single) one they have in [appJarsDir].
 *
 * This is needed because an MSI doesn't preserve the modification times, and the JVM rejects a class archive when they
 * differ from the ones recorded in it. The MSI stores the files in a cabinet, where the times:
 * - Have a 2-second precision.
 * - Are local, without the time zone. They are converted from UTC with the offset of the machine the MSI is created on,
 *   and back to UTC with the offset of the machine it's installed on.
 *
 * The template is the default one of the JDK in [javaHome], with an additional installation step. If the step fails (e.g.
 * PowerShell is blocked), the installation proceeds without it.
 */
internal fun writeMsiTemplateSettingJarModificationTimes(
    appJarsDir: File,
    javaHome: File,
    jpackageResourceDir: File,
    logger: Logger
) {
    fun warnNotSupported(reason: String) = logger.warn(
        "Unable to add setting the modification times of the app's jars to the installer: $reason.\nThe app's class " +
            "archive will not be used when the app is installed in a time zone with a different UTC offset than this " +
            "machine's."
    )

    val jarTimes = appJarsDir.jarFiles().mapTo(mutableSetOf()) { it.lastModified() }
    val jarTime = jarTimes.singleOrNull()
        ?: return warnNotSupported("the jars in $appJarsDir have ${jarTimes.size} different modification times")

    val defaultTemplate = readDefaultMsiTemplate(javaHome)
    val insertionIndex = defaultTemplate?.lastIndexOf("</Product>") ?: -1
    if ((defaultTemplate == null) || (insertionIndex == -1)) {
        return warnNotSupported("the format of the jpackage template in $javaHome is unknown")
    }

    val template = defaultTemplate.replaceRange(
        startIndex = insertionIndex,
        endIndex = insertionIndex,
        replacement = setJarModificationTimesWxs(jarTime)
    )
    jpackageResourceDir.resolve("main.wxs").writeText(template)
}

/**
 * Returns the WiX elements of the installation step that sets the modification times of the app's jars.
 *
 * - In a per-machine installation this runs with system privileges, so the command must not include the installation
 *   path, which the user can choose. Instead, it's run in the installation directory and uses relative paths.
 * - The time is specified in .NET ticks to avoid any dependency on the time zone and locale.
 * - `[\{]` and `[\}]` are escaped braces, which otherwise have a special meaning in an MSI.
 * - `AdminExecuteSequence` is for extracting the MSI with `msiexec /a`.
 */
private fun setJarModificationTimesWxs(timeMillis: Long): String {
    val ticks = DOTNET_TICKS_AT_UNIX_EPOCH + TimeUnit.MILLISECONDS.toNanos(timeMillis) / 100
    val command = "Get-ChildItem app\\*.jar | ForEach-Object [\\{] \$_.LastWriteTimeUtc = $ticks [\\}]"
    return """
        |<CustomAction Id="ComposeSetJarTimes" Directory="INSTALLDIR" Execute="deferred" Impersonate="no" Return="ignore"
        |      ExeCommand="&quot;[System64Folder]WindowsPowerShell\v1.0\powershell.exe&quot; -NoProfile -NonInteractive -WindowStyle Hidden -Command &quot;$command&quot;" />
        |    <InstallExecuteSequence>
        |      <Custom Action="ComposeSetJarTimes" After="InstallFiles">NOT (REMOVE="ALL")</Custom>
        |    </InstallExecuteSequence>
        |    <AdminExecuteSequence>
        |      <Custom Action="ComposeSetJarTimes" After="InstallFiles" />
        |    </AdminExecuteSequence>
        |
        |  """.trimMargin()
}

/**
 * Returns the default `main.wxs` of jpackage in the given JDK, or `null` if there isn't one.
 */
private fun readDefaultMsiTemplate(javaHome: File): String? =
    FileSystems.newFileSystem(URI.create("jrt:/"), mapOf("java.home" to javaHome.absolutePath)).use { jrt ->
        val path = jrt.getPath("/modules/jdk.jpackage/jdk/jpackage/internal/resources/main.wxs")
        if (Files.exists(path)) Files.readAllBytes(path).decodeToString() else null
    }

private fun File.jarFiles(): List<File> =
    listFiles { file -> file.isFile && file.extension.equals("jar", ignoreCase = true) }.orEmpty().toList()

private const val MSI_TIME_PRECISION_MILLIS = 2000L

/** The number of .NET ticks (100ns intervals since 0001-01-01T00:00:00Z) at 1970-01-01T00:00:00Z. */
private const val DOTNET_TICKS_AT_UNIX_EPOCH = 621_355_968_000_000_000L

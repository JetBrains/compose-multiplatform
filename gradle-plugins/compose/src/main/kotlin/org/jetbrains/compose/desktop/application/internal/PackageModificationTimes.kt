package org.jetbrains.compose.desktop.application.internal

import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.compose.internal.utils.MacUtils
import org.jetbrains.compose.internal.utils.UnixUtils
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption

/**
 * The package formats the modification times workaround ([restorePackageModificationTimes]) is applied to.
 */
internal val formatsWithModificationTimesWorkaround: Set<TargetFormat> =
    setOf(TargetFormat.Dmg, TargetFormat.Pkg, TargetFormat.Deb, TargetFormat.Rpm)

/**
 * Sets the modification times of the app's files in the given package (DMG, PKG, DEB or RPM) to the ones in the app
 * image the package was created from, if they differ.
 *
 * This is a workaround for jpackage not preserving the modification times when copying the app image into the
 * package (and for RPM, the `cp -r` in the `%install` section of the spec jpackage generates doesn't preserve them
 * either). The JVM rejects a class archive (AppCDS or AOT cache) when the modification times of the jars differ from
 * the ones recorded in it when it was created, so an app installed from the package would run without it.
 *
 * Only the files in the app's content directory (see [findContentDir]) are handled, as the package can lay out the
 * other files differently from the app image.
 *
 * Note that the DMG created by jpackage is not signed, and the app's signature doesn't cover modification times, so
 * neither is affected.
 *
 * @param targetFormat The package format; one of [formatsWithModificationTimesWorkaround].
 * @param packageFile The package file created by jpackage.
 * @param appDir The app directory in the app image the package was created from; `<packageName>.app` on macOS and
 * `<packageName>` on Linux.
 * @param launcherName The name of the app's launcher; `<packageName>`.
 * @param jpackageTempDir The directory jpackage was given with `--temp`; required for PKG, DEB and RPM, which are
 * rebuilt from the files jpackage prepared there.
 * @param installationPath The installation path given to jpackage with `--install-dir`, if any; used for DEB and RPM.
 * @param pkgSigningKeychain The keychain with the certificate a PKG is signed with, if it's signed and the certificate
 * isn't in the default keychains.
 * @param workDir A directory for temporary files.
 */
internal fun ExternalToolRunner.restorePackageModificationTimes(
    targetFormat: TargetFormat,
    packageFile: File,
    appDir: File,
    launcherName: String,
    jpackageTempDir: File?,
    installationPath: String?,
    pkgSigningKeychain: File?,
    workDir: File
) {
    require(targetFormat in formatsWithModificationTimesWorkaround) {
        "The modification times workaround is not applied to $targetFormat"
    }

    val contentDir = findContentDir(targetFormat = targetFormat, appDir = appDir, launcherName = launcherName)
    val packagedApp = when (targetFormat) {
        TargetFormat.Dmg -> DmgApp(
            runTool = this,
            dmg = packageFile,
            imageContentDir = contentDir,
            appDirName = appDir.name,
            launcherName = launcherName,
            workDir = workDir
        )
        TargetFormat.Pkg -> PkgApp(
            runTool = this,
            packageFile = packageFile,
            imageContentDir = contentDir,
            appDirName = appDir.name,
            launcherName = launcherName,
            jpackageTempDir = requireNotNull(jpackageTempDir) { "jpackageTempDir is required for $targetFormat" },
            signingKeychain = pkgSigningKeychain,
            workDir = workDir
        )
        TargetFormat.Deb -> DebApp(
            runTool = this,
            packageFile = packageFile,
            imageContentDir = contentDir,
            launcherName = launcherName,
            jpackageTempDir = requireNotNull(jpackageTempDir) { "jpackageTempDir is required for $targetFormat" },
            installationPath = installationPath,
            workDir = workDir
        )
        TargetFormat.Rpm -> RpmApp(
            runTool = this,
            packageFile = packageFile,
            imageContentDir = contentDir,
            launcherName = launcherName,
            jpackageTempDir = requireNotNull(jpackageTempDir) { "jpackageTempDir is required for $targetFormat" },
            installationPath = installationPath
        )
        else -> throw IllegalArgumentException("Unsupported target format: $targetFormat")
    }

    val appModificationTimes = contentDir.modificationTimesInSeconds()

    // Returns the paths of the app's files in the package whose modification times differ from the ones in the app
    // image.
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
     * Returns the modification times, in whole seconds, of the regular files in the app's content directory in the
     * package, keyed by their paths relative to it.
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
    private val imageContentDir: File,
    private val appDirName: String,
    private val launcherName: String,
    private val workDir: File
) : PackagedApp {

    /**
     * Mounts the given disk image, calls the given function with the app's content directory in it, and unmounts the
     * image.
     */
    private fun <T> withMountedContentDir(image: File, readOnly: Boolean, block: (contentDir: File) -> T): T {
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
            return block(checkContentDir(mountPoint.resolve(appDirName).resolve("Contents"), launcherName))
        } finally {
            runTool(tool = MacUtils.hdiutil, args = listOf("detach", mountPoint.absolutePath))
        }
    }

    override fun modificationTimesInSeconds() = withMountedContentDir(dmg, readOnly = true) { contentDir ->
        contentDir.modificationTimesInSeconds()
    }

    override fun restoreModificationTimes() {
        val writableDmg = workDir.resolve("writable.dmg")
        runTool(
            tool = MacUtils.hdiutil,
            args = listOf("convert", dmg.absolutePath, "-format", "UDRW", "-o", writableDmg.absolutePath)
        )
        withMountedContentDir(writableDmg, readOnly = false) { contentDir ->
            copyModificationTimes(from = imageContentDir, to = contentDir)
        }
        runTool(
            tool = MacUtils.hdiutil,
            args = listOf("convert", writableDmg.absolutePath, "-format", "UDZO", "-ov", "-o", dmg.absolutePath)
        )
    }
}

/**
 * The app in a PKG, DEB or RPM package; the modification times are restored in the files jpackage prepared in its
 * temporary directory, and the package is rebuilt from them with the same commands jpackage builds it with.
 */
private abstract class RebuiltPackagedApp(
    protected val runTool: ExternalToolRunner,
    protected val packageFile: File,
    protected val imageContentDir: File,
    protected val launcherName: String,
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
        copyModificationTimes(from = imageContentDir, to = packageRootContentDir)
        rebuildPackage()
    }

    /**
     * The app's content directory in [packageRootDir].
     */
    protected abstract val packageRootContentDir: File

    /**
     * Rebuilds the package from [packageRootDir].
     */
    protected abstract fun rebuildPackage()
}

private class PkgApp(
    runTool: ExternalToolRunner,
    packageFile: File,
    imageContentDir: File,
    private val appDirName: String,
    launcherName: String,
    jpackageTempDir: File,
    private val signingKeychain: File?,
    private val workDir: File
) : RebuiltPackagedApp(runTool, packageFile, imageContentDir, launcherName, jpackageTempDir) {

    /**
     * The directory jpackage builds the app's component package into, and the product archive (the PKG) from.
     */
    private val packagesDir: File
        get() = jpackageTempDir.resolve("packages")

    /**
     * The app's component package jpackage built.
     */
    private val componentPackage: File by lazy {
        packagesDir.listFiles { file -> file.extension == "pkg" }?.singleOrNull()
            ?: error("No single component package found in $packagesDir")
    }

    /**
     * The directory jpackage builds the component package from, which contains the app; it's [packageRootDir] in
     * newer versions of jpackage, and a temporary directory in it (`images/image-<random number>`) in older ones, e.g.
     * 21.
     */
    private val appParentDir: File by lazy {
        if (packageRootDir.resolve(appDirName).isDirectory) {
            packageRootDir
        } else {
            packageRootDir
                .listFiles { file -> file.name.startsWith("image-") && file.resolve(appDirName).isDirectory }
                ?.singleOrNull()
                ?: error("No $appDirName or single image-*/$appDirName found in $packageRootDir")
        }
    }

    override val packageRootContentDir: File
        get() = checkContentDir(appParentDir.resolve(appDirName).resolve("Contents"), launcherName)

    override fun modificationTimesInSeconds(): Map<String, Long> {
        val expandedDir = workDir.resolve("expanded")
        expandedDir.deleteRecursively()
        runTool(tool = MacUtils.pkgutil, args = listOf("--expand-full", packageFile.absolutePath, expandedDir.absolutePath))
        try {
            // The product archive contains the component package, whose payload contains the app
            val contentDir = expandedDir.resolve(componentPackage.name).resolve("Payload").resolve(appDirName)
                .resolve("Contents")
            return checkContentDir(contentDir, launcherName).modificationTimesInSeconds()
        } finally {
            expandedDir.deleteRecursively()
        }
    }

    /**
     * Returns the name of the certificate the package is signed with, or `null` if it's not signed.
     */
    private fun signingCertificateName(): String? {
        // The output contains "Status: no signature" if not signed; otherwise, the certificate chain, as lines of
        // "<index>. <certificate name>", starting with the signing certificate
        var output = ""
        runTool(
            tool = MacUtils.pkgutil,
            args = listOf("--check-signature", packageFile.absolutePath),
            checkExitCodeIsNormal = false,
            processStdout = { output = it }
        )
        if (output.lines().any { it.trim() == "Status: no signature" })
            return null
        return output.lineSequence()
            .map { it.trim() }
            .firstOrNull { it.startsWith("1. ") }
            ?.removePrefix("1. ")
            ?: error("Unexpected output of pkgutil --check-signature for $packageFile:\n$output")
    }

    override fun rebuildPackage() {
        // jpackage builds the app's component package with pkgbuild into the packages directory, and the product
        // archive (the PKG) with productbuild from it.
        // The identifier and installation location of the component package are taken from the one jpackage built.
        val expandedComponentDir = workDir.resolve("component")
        runTool(
            tool = MacUtils.pkgutil,
            args = listOf("--expand", componentPackage.absolutePath, expandedComponentDir.absolutePath)
        )
        val packageInfo = expandedComponentDir.resolve("PackageInfo").readText()
        fun packageInfoAttribute(name: String) = Regex("""\s$name="([^"]*)"""").find(packageInfo)?.groupValues?.get(1)
            ?: error("No $name in the PackageInfo of $componentPackage")
        val identifier = packageInfoAttribute("identifier")
        val installLocation = packageInfoAttribute("install-location")

        // Sign the PKG with the same certificate jpackage signed it with
        val signingCertificateName = signingCertificateName()

        val configDir = jpackageTempDir.resolve("config")
        val scriptsDir = configDir.resolve("scripts")
        runTool(
            tool = MacUtils.pkgbuild,
            args = buildList {
                add("--root"); add(appParentDir.absolutePath)
                add("--install-location"); add(installLocation)
                add("--component-plist"); add(configDir.resolve("cpl.plist").absolutePath)
                if (scriptsDir.isDirectory) {
                    add("--scripts"); add(scriptsDir.absolutePath)
                }
                add("--identifier"); add(identifier)
                add(componentPackage.absolutePath)
            }
        )
        runTool(
            tool = MacUtils.productbuild,
            args = buildList {
                add("--resources"); add(configDir.absolutePath)
                add("--distribution"); add(configDir.resolve("distribution.dist").absolutePath)
                add("--package-path"); add(packagesDir.absolutePath)
                if (signingCertificateName != null) {
                    add("--sign"); add(signingCertificateName)
                    if (signingKeychain != null) {
                        add("--keychain"); add(signingKeychain.absolutePath)
                    }
                }
                add(packageFile.absolutePath)
            }
        )
    }
}

/**
 * The app in a DEB or RPM package.
 */
private abstract class LinuxPackagedApp(
    runTool: ExternalToolRunner,
    packageFile: File,
    imageContentDir: File,
    launcherName: String,
    jpackageTempDir: File,
    private val installationPath: String?
) : RebuiltPackagedApp(runTool, packageFile, imageContentDir, launcherName, jpackageTempDir) {

    /**
     * Returns the name of the package, from its metadata.
     */
    protected abstract fun readPackageName(): String

    /**
     * The paths, relative to the root of the package's contents, the app's content directory can be at.
     *
     * jpackage puts it in `<installation path>/<package name>/lib`, except when the installation path is `/usr` or
     * `/usr/local`, where it puts it in `<installation path>/lib/<package name>` (and the launcher in
     * `<installation path>/bin`). The default installation path is `/opt`.
     *
     * The package name can differ from the app's name, so it's read from the package.
     */
    private val contentDirPathCandidates: List<String> by lazy {
        val installationDir = (installationPath ?: "/opt").trim('/')
        val packageName = readPackageName()
        listOf("$installationDir/$packageName/lib", "$installationDir/lib/$packageName")
    }

    /**
     * Returns the one of [contentDirPathCandidates] that contains the launcher configuration file.
     *
     * @param location The location of the package's contents, for the error message.
     * @param isFile Returns whether there's a file at the given path, relative to the root of the package's contents.
     */
    protected fun contentDirPath(location: Any, isFile: (path: String) -> Boolean): String {
        val cfgFilePath = launcherCfgFilePath(launcherName)
        return contentDirPathCandidates.singleOrNull { isFile("$it/$cfgFilePath") }
            ?: error("Expected exactly one of $contentDirPathCandidates to contain $cfgFilePath in $location")
    }

    /**
     * Returns the app's content directory in the given directory, which has the layout of the package's contents.
     */
    protected fun contentDirIn(rootDir: File): File =
        rootDir.resolve(contentDirPath(location = rootDir) { path -> rootDir.resolve(path).isFile })

    override val packageRootContentDir: File
        get() = contentDirIn(packageRootDir)
}

private class DebApp(
    runTool: ExternalToolRunner,
    packageFile: File,
    imageContentDir: File,
    launcherName: String,
    jpackageTempDir: File,
    installationPath: String?,
    private val workDir: File
) : LinuxPackagedApp(runTool, packageFile, imageContentDir, launcherName, jpackageTempDir, installationPath) {

    override fun readPackageName(): String {
        var output = ""
        runTool(
            tool = UnixUtils.dpkgDeb,
            args = listOf("--field", packageFile.absolutePath, "Package"),
            processStdout = { output = it }
        )
        return output.trim()
    }

    override fun modificationTimesInSeconds(): Map<String, Long> {
        val extractedDir = workDir.resolve("extracted")
        extractedDir.deleteRecursively()
        runTool(tool = UnixUtils.dpkgDeb, args = listOf("-x", packageFile.absolutePath, extractedDir.absolutePath))
        try {
            return contentDirIn(extractedDir).modificationTimesInSeconds()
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
    imageContentDir: File,
    launcherName: String,
    jpackageTempDir: File,
    installationPath: String?
) : LinuxPackagedApp(runTool, packageFile, imageContentDir, launcherName, jpackageTempDir, installationPath) {

    override fun readPackageName(): String {
        var output = ""
        runTool(
            tool = UnixUtils.rpm,
            args = listOf("-qp", "--queryformat", "%{NAME}", packageFile.absolutePath),
            processStdout = { output = it }
        )
        return output.trim()
    }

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

        val contentDirPrefix = contentDirPath(location = packageFile) { path -> "/$path" in modificationTimeByPath }
            .let { "/$it/" }
        return modificationTimeByPath
            .filterKeys { it.startsWith(contentDirPrefix) }
            .mapKeys { (path, _) -> path.removePrefix(contentDirPrefix) }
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
 * Returns the path, relative to the app's content directory, of the launcher's configuration file.
 */
private fun launcherCfgFilePath(launcherName: String) = "app/$launcherName.cfg"

/**
 * Returns the given directory, after checking that it's the app's content directory, i.e. that it contains the
 * launcher's configuration file.
 */
private fun checkContentDir(contentDir: File, launcherName: String): File {
    val cfgFilePath = launcherCfgFilePath(launcherName)
    check(contentDir.resolve(cfgFilePath).isFile) { "No $cfgFilePath found in $contentDir" }
    return contentDir
}

/**
 * Returns the app's content directory in the app image: the directory containing `app/<launcherName>.cfg` (with the
 * app's jars) and `runtime` (the Java runtime).
 *
 * The content directory is the part of the app whose layout is the same in the app image and in all packages:
 * `Contents` in the app (`<packageName>.app`) on macOS, and `lib` in the app (`<packageName>`) in the app image on
 * Linux (see [LinuxPackagedApp] for where the Linux packages put it).
 */
private fun findContentDir(targetFormat: TargetFormat, appDir: File, launcherName: String): File {
    val contentDir = when (targetFormat) {
        TargetFormat.Dmg, TargetFormat.Pkg -> appDir.resolve("Contents")
        TargetFormat.Deb, TargetFormat.Rpm -> appDir.resolve("lib")
        else -> throw IllegalArgumentException("Unsupported target format: $targetFormat")
    }
    return checkContentDir(contentDir, launcherName)
}

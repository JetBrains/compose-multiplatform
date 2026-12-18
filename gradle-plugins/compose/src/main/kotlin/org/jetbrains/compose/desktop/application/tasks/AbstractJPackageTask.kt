/*
 * Copyright 2020-2021 JetBrains s.r.o. and respective authors and developers.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the LICENSE.txt file.
 */

package org.jetbrains.compose.desktop.application.tasks

import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.Directory
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFile
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.provider.Provider
import org.gradle.api.provider.SetProperty
import org.gradle.api.tasks.Classpath
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.LocalState
import org.gradle.api.tasks.Nested
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.process.ExecResult
import org.gradle.work.ChangeType
import org.gradle.work.DisableCachingByDefault
import org.gradle.work.InputChanges
import org.jetbrains.compose.desktop.application.dsl.AotConfiguration
import org.jetbrains.compose.desktop.application.dsl.FileAssociation
import org.jetbrains.compose.desktop.application.dsl.MacOSSigningSettings
import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.compose.desktop.application.internal.APP_RESOURCES_DIR
import org.jetbrains.compose.desktop.application.internal.InfoPlistBuilder
import org.jetbrains.compose.desktop.application.internal.InfoPlistBuilder.InfoPlistValue.InfoPlistListValue
import org.jetbrains.compose.desktop.application.internal.InfoPlistBuilder.InfoPlistValue.InfoPlistMapValue
import org.jetbrains.compose.desktop.application.internal.InfoPlistBuilder.InfoPlistValue.InfoPlistStringValue
import org.jetbrains.compose.desktop.application.internal.JvmRuntimeProperties
import org.jetbrains.compose.desktop.application.internal.MacSigner
import org.jetbrains.compose.desktop.application.internal.MacSignerImpl
import org.jetbrains.compose.desktop.application.internal.NoCertificateSigner
import org.jetbrains.compose.desktop.application.internal.PlistKeys
import org.jetbrains.compose.desktop.application.internal.SKIKO_LIBRARY_PATH
import org.jetbrains.compose.desktop.application.internal.cliArg
import org.jetbrains.compose.desktop.application.internal.executeAotTrainingRun
import org.jetbrains.compose.desktop.application.internal.formatsWithModificationTimesWorkaround
import org.jetbrains.compose.desktop.application.internal.restorePackageModificationTimes
import org.jetbrains.compose.desktop.application.internal.files.FileCopyingProcessor
import org.jetbrains.compose.desktop.application.internal.files.MacJarSignFileCopyingProcessor
import org.jetbrains.compose.desktop.application.internal.files.SimpleFileCopyingProcessor
import org.jetbrains.compose.desktop.application.internal.files.copyTo
import org.jetbrains.compose.desktop.application.internal.files.copyZipEntry
import org.jetbrains.compose.desktop.application.internal.files.findOutputFileOrDir
import org.jetbrains.compose.desktop.application.internal.files.isDylibPath
import org.jetbrains.compose.desktop.application.internal.files.isJarFile
import org.jetbrains.compose.desktop.application.internal.files.mangledName
import org.jetbrains.compose.desktop.application.internal.files.normalizedPath
import org.jetbrains.compose.desktop.application.internal.files.transformJar
import org.jetbrains.compose.desktop.application.internal.isSkikoAwtRuntimeJar
import org.jetbrains.compose.desktop.application.internal.isSkikoNativeEntry
import org.jetbrains.compose.desktop.application.internal.javaOption
import org.jetbrains.compose.desktop.application.internal.shouldKeepSkikoEntry
import org.jetbrains.compose.desktop.application.internal.validation.validate
import org.jetbrains.compose.internal.utils.OS
import org.jetbrains.compose.internal.utils.clearDirs
import org.jetbrains.compose.internal.utils.currentOS
import org.jetbrains.compose.internal.utils.currentTarget
import org.jetbrains.compose.internal.utils.delete
import org.jetbrains.compose.internal.utils.ioFile
import org.jetbrains.compose.internal.utils.ioFileOrNull
import org.jetbrains.compose.internal.utils.mkdirs
import org.jetbrains.compose.internal.utils.property
import org.jetbrains.compose.internal.utils.stacktraceToString
import org.jetbrains.kotlin.gradle.internal.ensureParentDirsCreated
import java.io.File
import java.io.ObjectInputStream
import java.io.ObjectOutputStream
import java.io.Serializable
import java.nio.file.LinkOption
import java.util.*
import javax.inject.Inject
import kotlin.io.path.isExecutable
import kotlin.io.path.isRegularFile

@DisableCachingByDefault(because = "Uses platform-specific JDK tools whose output depends on local JDK installation")
abstract class AbstractJPackageTask @Inject constructor(
    @get:Input
    val targetFormat: TargetFormat,
) : AbstractJvmToolOperationTask("jpackage") {
    @get:InputFiles
    @get:Classpath
    val files: ConfigurableFileCollection = objects.fileCollection()

    /**
     * A hack to avoid conflicts between jar files in a flat dir.
     * We receive input jar files as a list (FileCollection) of files.
     * At that point we don't have access to jar files' coordinates.
     *
     * Some files can have the same simple names.
     * For example, a project containing two modules:
     *  1. :data:utils
     *  2. :ui:utils
     * produces:
     *  1. <PROJECT>/data/utils/build/../utils.jar
     *  2. <PROJECT>/ui/utils/build/../utils.jar
     *
     *  jpackage expects all files to be in one input directory (not sure),
     *  so the natural workaround to avoid overwrites/conflicts is to add a content hash
     *  to a file name. A better solution would be to preserve coordinates or relative paths,
     *  but it is not straightforward at this point.
     *
     *  The flag is needed for two things:
     *  1. Give users the ability to turn off the mangling, if they need to preserve names;
     *  2. Proguard transformation already flattens jar files & mangles names, so we don't
     *  need to mangle twice.
     */
    @get:Input
    val mangleJarFilesNames: Property<Boolean> = objects.property<Boolean>().value(true)

    /**
     * Indicates that task will get the uber JAR as input.
     */
    @get:Input
    val packageFromUberJar: Property<Boolean> = objects.property<Boolean>().value(false)

    /** See internal/wixToolset.kt */
    @get:InputDirectory
    @get:Optional
    @get:PathSensitive(PathSensitivity.RELATIVE)
    val wixToolsetDir: DirectoryProperty = objects.directoryProperty()

    @get:Input
    @get:Optional
    val installationPath: Property<String> = objects.property()

    @get:InputFile
    @get:Optional
    @get:PathSensitive(PathSensitivity.ABSOLUTE)
    val licenseFile: RegularFileProperty = objects.fileProperty()

    @get:InputFile
    @get:Optional
    @get:PathSensitive(PathSensitivity.ABSOLUTE)
    val iconFile: RegularFileProperty = objects.fileProperty()

    @get:Input
    val launcherMainClass: Property<String> = objects.property()

    @get:InputFile
    @get:PathSensitive(PathSensitivity.ABSOLUTE)
    val launcherMainJar: RegularFileProperty = objects.fileProperty()

    @get:Input
    @get:Optional
    val launcherArgs: ListProperty<String> = objects.listProperty(String::class.java)

    @get:Input
    @get:Optional
    val launcherJvmArgs: ListProperty<String> = objects.listProperty(String::class.java)

    /**
     * The AOT configuration.
     *
     * Set only if the AOT configuration requires a training run.
     */
    @get:Input
    @get:Optional
    internal val aotConfig: Property<AotConfiguration> = objects.property()

    @get:Input
    val packageName: Property<String> = objects.property()

    @get:Input
    @get:Optional
    val packageDescription: Property<String> = objects.property()

    @get:Input
    @get:Optional
    val packageCopyright: Property<String> = objects.property()

    @get:Input
    @get:Optional
    val packageVendor: Property<String> = objects.property()

    @get:Input
    @get:Optional
    val packageVersion: Property<String> = objects.property()

    @get:Input
    @get:Optional
    val linuxShortcut: Property<Boolean> = objects.property()

    @get:Input
    @get:Optional
    val linuxPackageName: Property<String> = objects.property()

    @get:Input
    @get:Optional
    val linuxAppRelease: Property<String> = objects.property()

    @get:Input
    @get:Optional
    val linuxAppCategory: Property<String> = objects.property()

    @get:Input
    @get:Optional
    val linuxDebMaintainer: Property<String> = objects.property()

    @get:Input
    @get:Optional
    val linuxMenuGroup: Property<String> = objects.property()

    @get:Input
    @get:Optional
    val linuxRpmLicenseType: Property<String> = objects.property()

    @get:Input
    @get:Optional
    val macPackageName: Property<String> = objects.property()

    @get:Input
    @get:Optional
    val macDockName: Property<String> = objects.property()

    @get:Input
    @get:Optional
    val macAppStore: Property<Boolean> = objects.property()

    @get:Input
    @get:Optional
    val macAppCategory: Property<String> = objects.property()

    @get:Input
    @get:Optional
    val macMinimumSystemVersion: Property<String> = objects.property()

    @get:InputFile
    @get:Optional
    @get:PathSensitive(PathSensitivity.ABSOLUTE)
    val macEntitlementsFile: RegularFileProperty = objects.fileProperty()

    @get:InputFile
    @get:Optional
    @get:PathSensitive(PathSensitivity.ABSOLUTE)
    val macRuntimeEntitlementsFile: RegularFileProperty = objects.fileProperty()

    @get:Input
    @get:Optional
    val packageBuildVersion: Property<String> = objects.property()

    @get:InputFile
    @get:Optional
    @get:PathSensitive(PathSensitivity.ABSOLUTE)
    val macProvisioningProfile: RegularFileProperty = objects.fileProperty()

    @get:InputFile
    @get:Optional
    @get:PathSensitive(PathSensitivity.ABSOLUTE)
    val macRuntimeProvisioningProfile: RegularFileProperty = objects.fileProperty()

    @get:Input
    @get:Optional
    val winConsole: Property<Boolean> = objects.property()

    @get:Input
    @get:Optional
    val winDirChooser: Property<Boolean> = objects.property()

    @get:Input
    @get:Optional
    val winPerUserInstall: Property<Boolean> = objects.property()

    @get:Input
    @get:Optional
    val winShortcut: Property<Boolean> = objects.property()

    @get:Input
    @get:Optional
    val winMenu: Property<Boolean> = objects.property()

    @get:Input
    @get:Optional
    val winMenuGroup: Property<String> = objects.property()

    @get:Input
    @get:Optional
    val winUpgradeUuid: Property<String> = objects.property()

    @get:InputDirectory
    @get:Optional
    @get:PathSensitive(PathSensitivity.RELATIVE)
    val runtimeImage: DirectoryProperty = objects.directoryProperty()

    @get:InputDirectory
    @get:Optional
    @get:PathSensitive(PathSensitivity.RELATIVE)
    val appImage: DirectoryProperty = objects.directoryProperty()

    @get:Input
    @get:Optional
    internal val nonValidatedMacBundleID: Property<String> = objects.property()

    @get:Input
    @get:Optional
    internal val macExtraPlistKeysRawXml: Property<String> = objects.property()

    @get:InputFile
    @get:Optional
    @get:PathSensitive(PathSensitivity.NONE)
    val javaRuntimePropertiesFile: RegularFileProperty = objects.fileProperty()

    @get:Input
    internal val fileAssociations: SetProperty<FileAssociation> = objects.setProperty(FileAssociation::class.java)
    
    private val iconMapping by lazy {
        val icons = fileAssociations.get().mapNotNull { it.iconFile }.distinct()
        if (icons.isEmpty()) return@lazy emptyMap()
        val iconTempNames: List<String> = mutableListOf<String>().apply {
            val usedNames = mutableSetOf("${packageName.get()}.icns")
            for (icon in icons) {
                if (!icon.exists()) continue
                if (usedNames.add(icon.name)) {
                    add(icon.name)
                    continue
                }
                val nameWithoutExtension = icon.nameWithoutExtension
                val extension = icon.extension
                for (n in 1UL..ULong.MAX_VALUE) {
                    val newName = "$nameWithoutExtension ($n).$extension"
                    if (usedNames.add(newName)) {
                        add(newName)
                        break
                    }
                }
            }
        }
        val appDir = destinationDir.ioFile.resolve("${packageName.get()}.app")
        val iconsDir = appDir.resolve("Contents").resolve("Resources")
        if (iconsDir.exists()) {
            iconsDir.deleteRecursively()
        }
        icons.zip(iconTempNames) { icon, newName -> icon to iconsDir.resolve(newName) }.toMap()
    }

    private lateinit var jvmRuntimeInfo: JvmRuntimeProperties

    @get:Optional
    @get:Nested
    internal var nonValidatedMacSigningSettings: MacOSSigningSettings? = null

    private val shouldSign: Boolean
        get() = nonValidatedMacSigningSettings?.sign?.get() == true

    private val macSigner: MacSigner? by lazy {
        val nonValidatedSettings = nonValidatedMacSigningSettings
        if (currentOS == OS.MacOS) {
            if (shouldSign) {
                val validatedSettings =
                    nonValidatedSettings!!.validate(nonValidatedMacBundleID, project, macAppStore)
                MacSignerImpl(validatedSettings, runExternalTool)
            } else NoCertificateSigner(runExternalTool)
        } else null
    }

    @get:LocalState
    protected val signDir: Provider<Directory> = project.layout.buildDirectory.dir("compose/tmp/sign")

    @get:LocalState
    protected val jpackageResources: Provider<Directory> = project.layout.buildDirectory.dir("compose/tmp/resources")

    @get:LocalState
    protected val skikoDir: Provider<Directory> = project.layout.buildDirectory.dir("compose/tmp/skiko")

    @get:LocalState
    protected val propertyFilesDir: Provider<Directory> = project.layout.buildDirectory.dir("compose/tmp/propertyFiles")

    @get:Internal
    private val libsDir: Provider<Directory> = workingDir.map {
        it.dir("libs")
    }

    @get:Internal
    private val packagedResourcesDir: Provider<Directory> = libsDir.map {
        it.dir("resources")
    }

    @get:Internal
    val appResourcesDir: DirectoryProperty = objects.directoryProperty()

    @get:InputDirectory
    @get:Optional
    @get:PathSensitive(PathSensitivity.RELATIVE)
    val packagingResourcesRootDir: DirectoryProperty = objects.directoryProperty()

    @get:Internal
    private val libsMappingFile: Provider<RegularFile> = workingDir.map {
        it.file("libs-mapping.txt")
    }

    @get:Internal
    private val libsMapping = FilesMapping()

    override fun makeArgs(tmpDir: File): MutableList<String> = super.makeArgs(tmpDir).apply {
        fun appDir(vararg pathParts: String): String {
            /** For windows we need to pass '\\' to jpackage file, each '\' need to be escaped.
                Otherwise '$APPDIR\resources' is passed to jpackage,
                and '\r' is treated as a special character at run time.
             */
            val separator = if (currentTarget.os == OS.Windows) "\\\\" else "/"
            return listOf("${'$'}APPDIR", *pathParts).joinToString(separator) { it }
        }

        if (targetFormat == TargetFormat.AppImage || appImage.orNull == null) {
            // Args that can only be used when creating an app image or an installer w/o --app-image parameter
            cliArg("--input", libsDir)
            cliArg("--runtime-image", runtimeImage)

            javaOption("-D$APP_RESOURCES_DIR=${appDir(packagedResourcesDir.ioFile.name)}")

            val mappedJar = libsMapping[launcherMainJar.ioFile]?.singleOrNull { it.isJarFile }
                ?: error("Main jar was not processed correctly: ${launcherMainJar.ioFile}")
            val mainJarPath = mappedJar.normalizedPath(base = libsDir.ioFile)
            cliArg("--main-jar", mainJarPath)
            cliArg("--main-class", launcherMainClass)

            if (currentOS == OS.Windows) {
                cliArg("--win-console", winConsole)
            }
            launcherArgs.orNull?.forEach {
                cliArg("--arguments", "'$it'")
            }
            launcherJvmArgs.orNull?.forEach {
                javaOption(it)
            }
            javaOption("-D$SKIKO_LIBRARY_PATH=${appDir()}")
            if (currentOS == OS.MacOS) {
                macDockName.orNull?.let { dockName ->
                    javaOption("-Xdock:name=$dockName")
                }
                macProvisioningProfile.orNull?.let { provisioningProfile ->
                    cliArg("--app-content", provisioningProfile)
                }
            }
        }

        if (targetFormat != TargetFormat.AppImage) {
            // Args that can only be used when creating an installer from an existing app image
            val appImageDir = when {
                currentOS == OS.MacOS -> appImage.dir("${packageName.get()}.app")
                else -> appImage.dir(packageName.get())
            }
            cliArg("--app-image", appImageDir)
            cliArg("--install-dir", installationPath)
            cliArg("--license-file", licenseFile)

            val propertyFilesDirJava = propertyFilesDir.ioFile
            fileOperations.clearDirs(propertyFilesDir)

            val fileAssociationFiles = fileAssociations.get()
                .groupBy { it.extension }
                .mapValues { (extension, associations) ->
                    associations.mapIndexed { index, association ->
                        propertyFilesDirJava.resolve("FA${extension}${if (index > 0) index.toString() else ""}.properties")
                            .apply {
                                val withoutIcon = """
                                    mime-type=${association.mimeType}
                                    extension=${association.extension}
                                    description=${association.description}
                                """.trimIndent()
                                writeText(
                                    if (association.iconFile == null) withoutIcon
                                    else "${withoutIcon}\nicon=${association.iconFile.normalizedPath()}"
                                )
                            }
                    }
                }.values.flatten()

            for (fileAssociationFile in fileAssociationFiles) {
                cliArg("--file-associations", fileAssociationFile)
            }


            when (currentOS) {
                OS.Linux -> {
                    cliArg("--linux-shortcut", linuxShortcut)
                    cliArg("--linux-package-name", linuxPackageName)
                    cliArg("--linux-app-release", linuxAppRelease)
                    cliArg("--linux-app-category", linuxAppCategory)
                    cliArg("--linux-deb-maintainer", linuxDebMaintainer)
                    cliArg("--linux-menu-group", linuxMenuGroup)
                    cliArg("--linux-rpm-license-type", linuxRpmLicenseType)
                }
                OS.Windows -> {
                    cliArg("--win-dir-chooser", winDirChooser)
                    cliArg("--win-per-user-install", winPerUserInstall)
                    cliArg("--win-shortcut", winShortcut)
                    cliArg("--win-menu", winMenu)
                    cliArg("--win-menu-group", winMenuGroup)
                    cliArg("--win-upgrade-uuid", winUpgradeUuid)
                }
                OS.MacOS -> {}
            }
        }

        cliArg("--type", targetFormat.id)

        cliArg("--dest", destinationDir)
        cliArg("--verbose", verbose)
        jpackageTempDir?.let {
            // jpackage requires the directory to be empty or not exist
            it.deleteRecursively()
            cliArg("--temp", it)
        }

        cliArg("--name", packageName)
        cliArg("--icon", iconFile)
        // Needed in both steps: the app image uses e.g. Info.plist, the installer uses e.g. product-def.plist
        cliArg("--resource-dir", jpackageResources)
        cliArg("--description", packageDescription)
        cliArg("--copyright", packageCopyright)
        cliArg("--app-version", packageVersion)
        cliArg("--vendor", packageVendor)

        if (currentOS == OS.MacOS) {
            cliArg("--mac-package-name", macPackageName)
            cliArg("--mac-package-identifier", nonValidatedMacBundleID)
            cliArg("--mac-app-store", macAppStore)
            cliArg("--mac-app-category", macAppCategory)
            cliArg("--mac-entitlements", macEntitlementsFile)

            macSigner?.settings?.let { signingSettings ->
                cliArg("--mac-sign", true)
                cliArg("--mac-signing-key-user-name", signingSettings.identity)
                cliArg("--mac-signing-keychain", signingSettings.keychain)
                cliArg("--mac-package-signing-prefix", signingSettings.prefix)
            }
        }
    }

    private fun invalidateMappedLibs(
        inputChanges: InputChanges
    ): Set<File> {
        val outdatedLibs = HashSet<File>()
        val libsDirFile = libsDir.ioFile

        fun invalidateAllLibs() {
            outdatedLibs.addAll(files.files)

            logger.debug("Clearing all files in working dir: $libsDirFile")
            fileOperations.clearDirs(libsDirFile)
        }

        if (inputChanges.isIncremental) {
            val allChanges = inputChanges.getFileChanges(files).asSequence()

            try {
                for (change in allChanges) {
                    libsMapping.remove(change.file)?.let { files ->
                        files.forEach { fileOperations.delete(it) }
                    }
                    if (change.changeType != ChangeType.REMOVED) {
                        outdatedLibs.add(change.file)
                    }
                }
            } catch (e: Exception) {
                logger.debug("Could remove outdated libs incrementally: ${e.stacktraceToString()}")
                invalidateAllLibs()
            }
        } else {
            invalidateAllLibs()
        }

        return outdatedLibs
    }

    private fun jarCopyingProcessor(): FileCopyingProcessor =
        if (currentOS == OS.MacOS) {
            val tmpDirForSign = signDir.ioFile
            fileOperations.clearDirs(tmpDirForSign)
            MacJarSignFileCopyingProcessor(macSigner!!, tmpDirForSign, jvmRuntimeInfo.majorVersion)
        } else SimpleFileCopyingProcessor

    override fun prepareWorkingDir(inputChanges: InputChanges) {
        val libsDir = libsDir.ioFile
        val fileProcessor = jarCopyingProcessor()

        val mangleJarFilesNames = mangleJarFilesNames.get()
        fun copyFileToLibsDir(sourceFile: File): File {
            val targetName =
                if (mangleJarFilesNames && sourceFile.isJarFile) sourceFile.mangledName()
                else sourceFile.name
            val targetFile = libsDir.resolve(targetName)
            fileProcessor.copy(sourceFile, targetFile)
            return targetFile
        }

        // skiko can be bundled to the main uber jar by proguard
        fun File.isMainUberJar() = packageFromUberJar.get() && name == launcherMainJar.ioFile.name

        val outdatedLibs = invalidateMappedLibs(inputChanges)
        val skikoLibsToTransform = outdatedLibs.filterTo(HashSet()) { it.isSkikoAwtRuntimeJar() || it.isMainUberJar() }
        if (skikoLibsToTransform.isNotEmpty()) {
            fileOperations.clearDirs(skikoDir)
        }

        for (sourceFile in outdatedLibs) {
            assert(sourceFile.exists()) { "Lib file does not exist: $sourceFile" }

            libsMapping[sourceFile] = if (sourceFile in skikoLibsToTransform) {
                val unpackedFiles = stripAndUnpackSkikoNatives(
                    sourceFile,
                    skikoDir.ioFile
                )
                unpackedFiles.map { copyFileToLibsDir(it) }
            } else {
                listOf(copyFileToLibsDir(sourceFile))
            }
        }

        // todo: incremental copy
        fileOperations.clearDirs(packagedResourcesDir)
        val destResourcesDir = packagedResourcesDir.ioFile
        val appResourcesDir = appResourcesDir.ioFileOrNull
        if (appResourcesDir != null) {
            for (file in appResourcesDir.walk()) {
                val relPath = file.relativeTo(appResourcesDir).path
                val destFile = destResourcesDir.resolve(relPath)
                if (file.isDirectory) {
                    fileOperations.mkdirs(destFile)
                } else {
                    file.copyTo(destFile)
                }
            }
        }

        fileOperations.clearDirs(jpackageResources)
        copyUserPackagingResources()
        if (currentOS == OS.MacOS) {
            InfoPlistBuilder(macExtraPlistKeysRawXml.orNull)
                .also { setInfoPlistValues(it) }
                .writeToFile(jpackageResources.ioFile.resolve("Info.plist"))

            if (macAppStore.orNull == true) {
                val systemVersion = macMinimumSystemVersion.orNull ?: "10.13"
                val productDefPlistXml = """
                <key>os</key>
                <array>
                <string>$systemVersion</string>
                </array>
                """.trimIndent()
                InfoPlistBuilder(productDefPlistXml)
                    .writeToFile(jpackageResources.ioFile.resolve("product-def.plist"))
            }
        }
    }

    /**
     * Copies user-supplied packaging override resources into [jpackageResources]
     * (the `--resource-dir` passed to jpackage). Files are taken from the `common`,
     * `<os>` and `<os>-<arch>` subdirectories of [packagingResourcesRootDir], mirroring
     * the layout of `appResourcesRootDir`. Called after [jpackageResources] is cleared
     * but before the generated `Info.plist`/`product-def.plist` are written, so those
     * Compose-managed files always win over anything the user drops in.
     */
    private fun copyUserPackagingResources() {
        val rootDir = packagingResourcesRootDir.ioFileOrNull ?: return
        val destDir = jpackageResources.ioFile
        for (subDirName in listOf("common", currentOS.id, currentTarget.id)) {
            val sourceDir = rootDir.resolve(subDirName)
            if (!sourceDir.isDirectory) continue
            for (file in sourceDir.walk()) {
                val relPath = file.relativeTo(sourceDir).path
                if (relPath.isEmpty()) continue
                val destFile = destDir.resolve(relPath)
                if (file.isDirectory) {
                    fileOperations.mkdirs(destFile)
                } else {
                    file.copyTo(destFile, overwrite = true)
                }
            }
        }
    }

    override fun jvmToolEnvironment(): MutableMap<String, String> =
        super.jvmToolEnvironment().apply {
            if (currentOS == OS.Windows) {
                val wixDir = wixToolsetDir.ioFile
                val wixPath = wixDir.absolutePath
                val path = System.getenv("PATH") ?: ""
                put("PATH", "$wixPath;$path")
            }
        }


    override fun checkResult(result: ExecResult) {
        super.checkResult(result)
        // The archive must be created before the app is (re-)signed in modifyRuntimeOnMacOsIfNeeded, as adding it
        // invalidates the signature.
        createAotArchiveIfNeeded()
        modifyRuntimeOnMacOsIfNeeded()
        if (needsPackageModificationTimesRestored) {
            restorePackageModificationTimes()
        }
        val outputFile = findOutputFileOrDir(destinationDir.ioFile, targetFormat)
        logger.lifecycle("The distribution is written to ${outputFile.canonicalPath}")
    }

    /**
     * Whether the modification times of the app's files in the package need to be restored; see
     * [restorePackageModificationTimes].
     */
    private val needsPackageModificationTimesRestored: Boolean
        get() = (targetFormat in formatsWithModificationTimesWorkaround) &&
            targetFormat.isCompatibleWith(currentOS) &&
            (aotConfig.orNull?.mode?.needsTrainingRun == true)

    /**
     * The directory given to `jpackage` with `--temp` when creating a PKG, DEB or RPM package whose modification times
     * need to be restored, so that the package can be rebuilt from the files `jpackage` prepares there; `null`
     * otherwise.
     */
    private val jpackageTempDir: File?
        get() = if (needsPackageModificationTimesRestored && (targetFormat != TargetFormat.Dmg))
            workingDir.ioFile.resolve("jpackage")
        else
            null

    /**
     * `jpackage` doesn't preserve the modification times of the app's files when creating a DMG, PKG, DEB or RPM
     * package, which causes the JVM to reject the class archive created by the AOT training run, so restore them.
     *
     * See https://youtrack.jetbrains.com/issue/JBR-10872/jpackage-doesnt-preserve-file-modification-times-when-creating-a-DMG
     */
    private fun restorePackageModificationTimes() {
        val appDirName = if (currentOS == OS.MacOS) "${packageName.get()}.app" else packageName.get()
        runExternalTool.restorePackageModificationTimes(
            targetFormat = targetFormat,
            packageFile = findOutputFileOrDir(destinationDir.ioFile, targetFormat),
            appDir = appImage.ioFile.resolve(appDirName),
            launcherName = packageName.get(),
            jpackageTempDir = jpackageTempDir,
            installationPath = installationPath.orNull,
            pkgSigningKeychain = macSigner?.settings?.keychain,
            workDir = workingDir.ioFile.resolve("restorePackageModificationTimes")
        )
    }

    private fun createAotArchiveIfNeeded() {
        if (targetFormat != TargetFormat.AppImage) return
        val aotConfig = aotConfig.orNull ?: return
        if (!aotConfig.mode.needsTrainingRun) return

        execOperations.executeAotTrainingRun(
            appImageRootDir = destinationDir.get(),
            packageName = packageName.get(),
            aotConfig = aotConfig
        )
    }

    private fun modifyRuntimeOnMacOsIfNeeded() {
        if (currentOS != OS.MacOS || targetFormat != TargetFormat.AppImage) return

        val appDir = destinationDir.ioFile.resolve("${packageName.get()}.app")
        val runtimeDir = appDir.resolve("Contents/runtime")

        // Add the provisioning profile
        macRuntimeProvisioningProfile.ioFileOrNull?.copyTo(
            target = runtimeDir.resolve("Contents/embedded.provisionprofile"),
            overwrite = true
        )

        // Add the file associations' icons.
        if (iconMapping.isNotEmpty()) {
            for ((originalIcon, newIcon) in iconMapping) {
                if (originalIcon.exists()) {
                    newIcon.ensureParentDirsCreated()
                    originalIcon.copyTo(newIcon)
                }
            }
        }

        val appEntitlementsFile = macEntitlementsFile.ioFileOrNull
        val runtimeEntitlementsFile = macRuntimeEntitlementsFile.ioFileOrNull

        val macSigner = macSigner!!
        // Resign the runtime completely (and also the app dir only)
        // Sign all libs and executables in runtime
        runtimeDir.walk().forEach { file ->
            val path = file.toPath()
            if (path.isRegularFile(LinkOption.NOFOLLOW_LINKS) && (path.isExecutable() || file.name.isDylibPath)) {
                macSigner.sign(file, runtimeEntitlementsFile)
            }
        }

        macSigner.sign(runtimeDir, runtimeEntitlementsFile, forceEntitlements = true)
        macSigner.sign(appDir, appEntitlementsFile, forceEntitlements = true)
    }

    override fun initState() {
        jvmRuntimeInfo = JvmRuntimeProperties.readFromFile(javaRuntimePropertiesFile.ioFile)

        val mappingFile = libsMappingFile.ioFile
        if (mappingFile.exists()) {
            try {
                libsMapping.loadFrom(mappingFile)
            } catch (e: Exception) {
                fileOperations.delete(mappingFile)
                throw e
            }
            logger.debug("Loaded libs mapping from $mappingFile")
        }
    }

    override fun saveStateAfterFinish() {
        val mappingFile = libsMappingFile.ioFile
        libsMapping.saveTo(mappingFile)
        logger.debug("Saved libs mapping to $mappingFile")
    }

    private fun setInfoPlistValues(plist: InfoPlistBuilder) {
        check(currentOS == OS.MacOS) { "Current OS is not macOS: $currentOS" }

        val systemVersion = macMinimumSystemVersion.orNull ?: "10.13"
        plist[PlistKeys.LSMinimumSystemVersion] = systemVersion
        plist[PlistKeys.CFBundleDevelopmentRegion] = "English"
        plist[PlistKeys.CFBundleAllowMixedLocalizations] = "true"
        val packageName = packageName.get()
        plist[PlistKeys.CFBundleExecutable] = packageName
        plist[PlistKeys.CFBundleIconFile] = "$packageName.icns"
        val bundleId = nonValidatedMacBundleID.orNull
            ?: launcherMainClass.get().substringBeforeLast(".")
        plist[PlistKeys.CFBundleIdentifier] = bundleId
        plist[PlistKeys.CFBundleInfoDictionaryVersion] = "6.0"
        plist[PlistKeys.CFBundleName] = packageName
        plist[PlistKeys.CFBundlePackageType] = "APPL"
        val packageVersion = packageVersion.get()!!
        plist[PlistKeys.CFBundleShortVersionString] = packageVersion
        // If building for the App Store, use "utilities" as default just like jpackage.
        val category = macAppCategory.orNull ?: (if (macAppStore.orNull == true) "public.app-category.utilities" else null)
        plist[PlistKeys.LSApplicationCategoryType] = category ?: "Unknown"
        val packageBuildVersion = packageBuildVersion.orNull ?: packageVersion
        plist[PlistKeys.CFBundleVersion] = packageBuildVersion
        val year = Calendar.getInstance().get(Calendar.YEAR)
        plist[PlistKeys.NSHumanReadableCopyright] = packageCopyright.orNull
            ?: "Copyright (C) $year"
        plist[PlistKeys.NSSupportsAutomaticGraphicsSwitching] = "true"
        plist[PlistKeys.NSHighResolutionCapable] = "true"
        val fileAssociationMutableSet = fileAssociations.get()
        if (fileAssociationMutableSet.isNotEmpty()) {
            plist[PlistKeys.CFBundleDocumentTypes] = fileAssociationMutableSet
                .groupBy { it.mimeType to it.description }
                .map { (key, extensions) ->
                    val (mimeType, description) = key
                    val iconPath = extensions.firstNotNullOfOrNull { it.iconFile }?.let { iconMapping[it]?.name }
                    InfoPlistMapValue(
                        PlistKeys.CFBundleTypeRole to InfoPlistStringValue("Editor"),
                        PlistKeys.CFBundleTypeExtensions to InfoPlistListValue(extensions.map { InfoPlistStringValue(it.extension) }),
                        PlistKeys.CFBundleTypeIconFile to InfoPlistStringValue(iconPath ?: "$packageName.icns"),
                        PlistKeys.CFBundleTypeMIMETypes to InfoPlistStringValue(mimeType),
                        PlistKeys.CFBundleTypeName to InfoPlistStringValue(description),
                        PlistKeys.CFBundleTypeOSTypes to InfoPlistListValue(InfoPlistStringValue("****")),
                    )
                }
        }
    }
}

// Serializable is only needed to avoid breaking configuration cache:
// https://docs.gradle.org/current/userguide/configuration_cache.html#config_cache:requirements
private class FilesMapping : Serializable {
    private var mapping = HashMap<File, List<File>>()

    operator fun get(key: File): List<File>? =
        mapping[key]

    operator fun set(key: File, value: List<File>) {
        mapping[key] = value
    }

    fun remove(key: File): List<File>? =
        mapping.remove(key)

    fun loadFrom(mappingFile: File) {
        mappingFile.readLines().forEach { line ->
            if (line.isNotBlank()) {
                val paths = line.splitToSequence(File.pathSeparatorChar)
                val lib = File(paths.first())
                val mappedFiles = paths.drop(1).mapTo(ArrayList()) { File(it) }
                mapping[lib] = mappedFiles
            }
        }
    }

    fun saveTo(mappingFile: File) {
        mappingFile.parentFile.mkdirs()
        mappingFile.bufferedWriter().use { writer ->
            mapping.entries
                .sortedBy { (k, _) -> k.absolutePath }
                .forEach { (k, values) ->
                    (sequenceOf(k) + values.asSequence())
                        .joinTo(writer, separator = File.pathSeparator, transform = { it.absolutePath })
                }
        }
    }

    private fun writeObject(stream: ObjectOutputStream) {
        stream.writeObject(mapping)
    }

    private fun readObject(stream: ObjectInputStream) {
        mapping = stream.readObject() as HashMap<File, List<File>>
    }
}

private fun stripAndUnpackSkikoNatives(
    sourceJar: File,
    skikoDir: File
): List<File> {
    val outputFiles = ArrayList<File>()
    val targetJar = skikoDir.resolve(sourceJar.name)
    outputFiles.add(targetJar)

    transformJar(sourceJar, targetJar) { entry, zin, zout ->
        val isSkikoNative = isSkikoNativeEntry(entry.name)
        if (isSkikoNative && shouldKeepSkikoEntry(entry.name)) {
            val unpackedFile = skikoDir.resolve(entry.name.substringAfterLast("/"))
            zin.copyTo(unpackedFile)
            outputFiles.add(unpackedFile)
        } else if (!isSkikoNative) {
            copyZipEntry(entry, zin, zout)
        }
    }
    return outputFiles
}

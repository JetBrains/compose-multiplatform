/*
 * Copyright 2020-2023 JetBrains s.r.o. and respective authors and developers.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the LICENSE.txt file.
 */

package org.jetbrains.compose.internal.utils

import org.gradle.api.file.Directory
import org.gradle.api.provider.Provider
import org.gradle.process.ExecOperations
import org.jetbrains.compose.desktop.application.internal.files.checkExistingFile
import org.jetbrains.compose.desktop.application.tasks.MIN_JAVA_RUNTIME_VERSION
import java.io.File

internal enum class OS(val id: String) {
    Linux("linux"),
    Windows("windows"),
    MacOS("macos")
}

internal enum class Arch(val id: String) {
    X64("x64"),
    Arm64("arm64")
}

internal data class Target(val os: OS, val arch: Arch) {
    val id: String
        get() = "${os.id}-${arch.id}"
}

internal val currentTarget by lazy {
    Target(currentOS, currentArch)
}

internal val currentArch by lazy {
    val osArch = System.getProperty("os.arch")
    when (osArch) {
        "x86_64", "amd64" -> Arch.X64
        "aarch64" -> Arch.Arm64
        else -> error("Unsupported OS arch: $osArch")
    }
}

internal val currentOS: OS by lazy {
    val os = System.getProperty("os.name")
    when {
        os.equals("Mac OS X", ignoreCase = true) -> OS.MacOS
        os.startsWith("Win", ignoreCase = true) -> OS.Windows
        os.startsWith("Linux", ignoreCase = true) -> OS.Linux
        else -> error("Unknown OS name: $os")
    }
}

internal fun executableName(nameWithoutExtension: String): String =
    if (currentOS == OS.Windows) "$nameWithoutExtension.exe" else nameWithoutExtension

internal fun packagedAppRootDir(appImageRootDir: Directory, packageName: String): Directory {
    val dirName = when (currentOS) {
        OS.MacOS -> "$packageName.app"
        else -> packageName
    }
    return appImageRootDir.dir(dirName)
}

internal fun packagedAppExecutableName(packageName: String): String {
    val appExecutableName = executableName(packageName)
    return when (currentOS) {
        OS.Linux ->  "bin/$appExecutableName"
        OS.Windows -> appExecutableName
        OS.MacOS -> "Contents/MacOS/$appExecutableName"
    }
}

internal fun packagedAppJarFilesDir(packagedRootDir: Directory): Directory {
    return packagedRootDir.dir(
        when (currentOS) {
            OS.Linux -> "lib/app/"
            OS.Windows -> "app/"
            OS.MacOS -> "Contents/app/"
        }
    )
}

internal fun ExecOperations.executePackagedApp(
    appImageRootDir: Directory,
    packageName: String
) {
    val workingDir = packagedAppRootDir(appImageRootDir = appImageRootDir, packageName = packageName)
    val executableName = packagedAppExecutableName(packageName = packageName)

    exec { spec ->
        spec.workingDir(workingDir)
        spec.executable(workingDir.asFile.resolve(executableName).absolutePath)
    }.assertNormalExitValue()
}

internal fun javaExecutable(javaHome: String): String =
    File(javaHome).resolve("bin/${executableName("java")}").absolutePath

internal object MacUtils {
    val codesign: File by lazy {
        File("/usr/bin/codesign").checkExistingFile()
    }

    val security: File by lazy {
        File("/usr/bin/security").checkExistingFile()
    }

    val hdiutil: File by lazy {
        File("/usr/bin/hdiutil").checkExistingFile()
    }

    val xcrun: File by lazy {
        File("/usr/bin/xcrun").checkExistingFile()
    }

    val xcodeBuild: File by lazy {
        File("/usr/bin/xcodebuild").checkExistingFile()
    }

    val make: File by lazy {
        File("/usr/bin/make").checkExistingFile()
    }

    val open: File by lazy {
        File("/usr/bin/open").checkExistingFile()
    }

    val pkgutil: File by lazy {
        File("/usr/sbin/pkgutil").checkExistingFile()
    }

    val pkgbuild: File by lazy {
        File("/usr/bin/pkgbuild").checkExistingFile()
    }

    val productbuild: File by lazy {
        File("/usr/bin/productbuild").checkExistingFile()
    }

}

internal object UnixUtils {
    val git: File by lazy {
        File("/usr/bin/git").checkExistingFile()
    }
    val dpkgDeb: File by lazy {
        File("/usr/bin/dpkg-deb").checkExistingFile()
    }
    val fakeroot: File by lazy {
        File("/usr/bin/fakeroot").checkExistingFile()
    }
    val rpm: File by lazy {
        File("/usr/bin/rpm").checkExistingFile()
    }
    val rpmbuild: File by lazy {
        File("/usr/bin/rpmbuild").checkExistingFile()
    }
}

internal fun jvmToolFile(toolName: String, javaHome: Provider<String>): File =
    jvmToolFile(toolName, File(javaHome.get()))

internal fun jvmToolFile(toolName: String, javaHome: File): File {
    val jtool = javaHome.resolve("bin/${executableName(toolName)}")
    check(jtool.isFile) {
        "Invalid JDK: $jtool is not a file! \n" +
                "Ensure JAVA_HOME or buildSettings.javaHome is set to JDK $MIN_JAVA_RUNTIME_VERSION or newer"
    }
    return jtool
}

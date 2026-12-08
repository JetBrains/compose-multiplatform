package compose.common

import jetbrains.buildServer.configs.kotlin.Requirements

fun Requirements.linux() {
    // memorySizeMb == 15788 on cloud 16GB agents
    noLessThan("teamcity.agent.hardware.memorySizeMb", "15000")
    equals("teamcity.agent.jvm.os.name", "Linux")
}

fun Requirements.linuxWithMoreMemory() {
    noLessThan("teamcity.agent.hardware.memorySizeMb", "24000")
    equals("teamcity.agent.jvm.os.name", "Linux")
}

fun Requirements.macOS(onlyArm: Boolean = false) {
    noLessThan("teamcity.agent.hardware.memorySizeMb", "10000")
    contains("teamcity.agent.jvm.os.name", "Mac OS X")
    if (onlyArm) {
        contains("teamcity.agent.jvm.os.arch", "aarch64")
    }
}

fun Requirements.xcode() {
    equals("tools.xcode.version.major", "26")
}

fun Requirements.jdk() {
    exists("env.JDK_21_0")
}

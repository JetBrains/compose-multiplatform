@file:Import("../.teamcity/compose/publish/subtasks/scripts/generateVersion.kts")

import java.io.ByteArrayOutputStream
import java.io.PrintStream

fun generateVersion(args: String) = redirectOutput { main(args.split(" ").toTypedArray()) }
fun assertEquals(expected: String, actual: String) = check(expected == actual) { "Expected: $expected, but was: $actual" }

assertEquals(
    "##teamcity[setParameter name='%version.COMPOSE%' value='1.4.0-alpha01']",
    generateVersion("%version.COMPOSE% RELEASE 1.4.0-alpha01 476 <default>")
)

assertEquals(
    "##teamcity[setParameter name='%version.COMPOSE%' value='1.4.0-alpha01']",
    generateVersion("%version.COMPOSE% RELEASE 1.4.0-alpha01 476 release/1.4")
)

assertEquals(
    "##teamcity[setParameter name='%version.COMPOSE%' value='1.4.0-alpha01']",
    generateVersion("%version.COMPOSE% RELEASE 1.4.0-alpha01 476 user.name/my-feature")
)

assertEquals(
    "##teamcity[setParameter name='%version.COMPOSE%' value='1.4.0-alpha01+dev476']",
    generateVersion("%version.COMPOSE% DEV 1.4.0-alpha01 476 <default>")
)

assertEquals(
    "##teamcity[setParameter name='%version.COMPOSE%' value='1.4.0-alpha01+dev476']",
    generateVersion("%version.COMPOSE% DEV 1.4.0-alpha01 476 release/1.4")
)

assertEquals(
    "##teamcity[setParameter name='%version.COMPOSE%' value='1.4.0-alpha01+dev476']",
    generateVersion("%version.COMPOSE% DEV 1.4.0-alpha01 476 release/1.4.0-alpha01")
)

assertEquals(
    "##teamcity[setParameter name='%version.COMPOSE%' value='1.4.0-alpha01+dev476']",
    generateVersion("%version.COMPOSE% DEV 1.4.0-alpha01 476 release/1.99.0-alpha01")
)

assertEquals(
    "##teamcity[setParameter name='%version.COMPOSE%' value='1.4.0-alpha01+dev476']",
    generateVersion("%version.COMPOSE% DEV 1.4.0-alpha01 476 user.name/my-feature")
)

assertEquals(
    "##teamcity[setParameter name='%version.COMPOSE%' value='1.4.0-alpha01+snapshot.user-name-my-feature']",
    generateVersion("%version.COMPOSE% SNAPSHOT 1.4.0-alpha01 476 user.name/my-feature")
)

assertEquals(
    "##teamcity[setParameter name='%version.COMPOSE%' value='1.4.0-alpha01+snapshot.user-name-my-feature']",
    generateVersion("%version.COMPOSE% SNAPSHOT 1.4.0-alpha01 476 refs/heads/user.name/my-feature")
)

assertEquals(
    "##teamcity[setParameter name='%version.COMPOSE%' value='1.4.0-alpha01+snapshot.default']",
    generateVersion("%version.COMPOSE% SNAPSHOT 1.4.0-alpha01 476 <default>")
)

fun redirectOutput(action: () -> Unit): String {
    val oldOut = System.out
    val stream = ByteArrayOutputStream()
    try {
        System.setOut(PrintStream(stream))
        action()
    } finally {
        System.setOut(oldOut)
    }
    return stream.toString().removeSuffix("\n").removeSuffix("\r")
}

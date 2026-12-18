package lib

fun usedByApp() {
    println("Hello from lib")
}

// Not used by the app; kept only by the rule bundled in the library jar
class KeptByLibraryRule {
    fun keptMethod() = 42
}

// Not used by the app, and not kept by any rule
class Unused

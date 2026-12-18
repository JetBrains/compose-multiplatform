fun main() {
    lib.usedByApp()
}

// The application's own bundled rules (src/main/resources/META-INF/proguard) are not applied, like in AGP
class KeptByAppJarRule

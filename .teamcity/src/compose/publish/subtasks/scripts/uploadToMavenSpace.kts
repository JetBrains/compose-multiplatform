package compose.publish.subtasks.scripts

import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.nio.file.*
import java.util.*
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.stream.Collectors

val repoFolder = args.getOrNull(0) ?: error("Argument 0 should be a path to the repo folder")
val packageFolder = args.getOrNull(1) ?: error("Argument 1 should be a path to the package folder")
val repoRoot: Path = Paths.get(repoFolder).normalize()
val packageRoot: Path = repoRoot.resolve(packageFolder).normalize()

fun isChecksum(name: String): Boolean =
    name.endsWith(".md5") || name.endsWith(".sha1") || name.endsWith(".sha256") || name.endsWith(".sha512")

fun collectFiles(root: Path, filterChecksums: Boolean): List<Path> =
    Files.walk(root).use { stream ->
        stream
            .filter { Files.isRegularFile(it) }
            .filter { path ->
                val c = isChecksum(path.fileName.toString())
                if (filterChecksums) c else !c
            }
            .sorted()
            .collect(Collectors.toList())
    }

fun containsGlobPattern(s: String): Boolean = s.any { it == '*' || it == '?' || it == '[' }

fun findPackageRoots(): List<Path> {
    return if (!containsGlobPattern(packageFolder)) {
        if (!Files.isDirectory(packageRoot)) {
            throw NoSuchFileException(packageRoot.toString())
        }
        listOf(packageRoot)
    } else {
        val matcher = FileSystems.getDefault().getPathMatcher("glob:" + repoRoot.resolve(packageFolder).toString())
        val matches = Files.walk(repoRoot).use { stream ->
            stream
                .filter { Files.isDirectory(it) }
                .filter { matcher.matches(it) }
                .sorted()
                .collect(Collectors.toList())
        }
        if (matches.isEmpty()) {
            throw NoSuchFileException(repoRoot.resolve(packageFolder).toString())
        }
        matches
    }
}

val packageRoots = findPackageRoots()
val nonChecksumFiles = packageRoots.flatMap { collectFiles(it, false) }
val checksumFiles = packageRoots.flatMap { collectFiles(it, true) }

val baseUrl = System.getenv("COMPOSE_REPO_URL") ?: ""
val username = System.getenv("COMPOSE_REPO_USERNAME") ?: ""
val password = System.getenv("COMPOSE_REPO_KEY") ?: ""

if (baseUrl.isBlank() || username.isBlank() || password.isBlank()) {
    throw IllegalStateException("COMPOSE_REPO_URL/COMPOSE_REPO_USERNAME/COMPOSE_REPO_KEY must be set")
}

fun <T> retry(
    count: Int = 5,
    initialDelay: Long = 1000L,
    exponentialDelayMultiplier: Int = 3,
    block: () -> T
): T {
    var retries = 0
    var delay = initialDelay
    while (true) {
        try {
            return block()
        } catch (e: IOException) {
            if (retries >= count) {
                throw e
            }
            retries++
            println("Operation failed: ${e.message}. Retrying ($retries/$count) in ${delay}ms...")
            Thread.sleep(delay)
            delay *= exponentialDelayMultiplier
        }
    }
}

fun uploadFile(file: Path) {
    val rel = repoRoot.relativize(file).toString().replace(File.separatorChar, '/')
    val urlStr = (if (baseUrl.endsWith("/")) baseUrl.dropLast(1) else baseUrl) + "/" + rel
    println("Uploading $rel...")
    val url = URI(urlStr).toURL()
    val conn = url.openConnection() as HttpURLConnection
    try {
        conn.requestMethod = "PUT"
        conn.readTimeout = 120000
        conn.connectTimeout = 120000
        val auth = Base64.getEncoder().encodeToString(("$username:$password").toByteArray(Charsets.UTF_8))
        conn.setRequestProperty("Authorization", "Basic $auth")
        conn.doOutput = true
        Files.newInputStream(file).use { input ->
            conn.outputStream.use { out ->
                input.copyTo(out)
            }
        }
        val code = conn.responseCode
        if (code !in 200..<300) {
            val err = conn.errorStream?.readBytes()?.toString(Charsets.UTF_8)
            throw IOException("Upload failed for $rel with HTTP $code" + (if (err != null) (": $err") else ""))
        }
    } finally {
        conn.disconnect()
    }
}

fun uploadFiles(files: List<Path>) {
    val threads = 16
    val executor = Executors.newFixedThreadPool(threads)
    val failures = mutableListOf<Throwable>()
    for (f in files) {
        executor.submit {
            try {
                retry {
                    uploadFile(f)
                }
            } catch (t: Throwable) {
                synchronized(failures) { failures.add(t) }
            }
        }
    }
    executor.shutdown()
    executor.awaitTermination(1, TimeUnit.HOURS)
    if (failures.isNotEmpty()) {
        val first = failures.first()
        throw IOException("One or more uploads failed (" + failures.size + ")", first)
    }
}

// Upload non-checksum files first, then checksum files
uploadFiles(nonChecksumFiles)
uploadFiles(checksumFiles)

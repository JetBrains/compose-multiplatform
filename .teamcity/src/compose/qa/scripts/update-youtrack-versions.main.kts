import java.net.HttpURLConnection
import java.net.URI

data class JsonParseException(override val message: String) : Exception(message)

// Configuration from TeamCity parameters
val youtrackUrl = "%youtrack.url%"
val youtrackToken = "%youtrack.token%"
val youtrackProject = "%youtrack.project%"
val fixVersionsFieldId = "%youtrack.field.id%"
val versionBundleId = "%youtrack.bundle.id%"
val issuePattern = Regex("%issue.pattern%")
val tcUrl = "%teamcity.serverUrl%"
val teamcityToken = "%teamcity.token%"
val currentBuildId = "%teamcity.build.id%"
val testBuildTypeId = "%test.build.type.id%"
val dryRun = "%dry.run%".toBoolean()

println("============================================")
println("YouTrack Fixed Versions Updater")
println("============================================")
if (dryRun) {
    println("[DRY RUN] No changes will be made to YouTrack")
    println("============================================")
}

// Simple JSON helper functions (no external dependencies)
fun extractJsonString(json: String, key: String): String? {
    val pattern = """"$key"\s*:\s*"([^"]*)"""".toRegex()
    return pattern.find(json)?.groupValues?.get(1)
}

fun extractJsonArray(json: String, key: String): List<String> {
    val pattern = """"$key"\s*:\s*\[(.*?)\]""".toRegex(RegexOption.DOT_MATCHES_ALL)
    val match = pattern.find(json) ?: return emptyList()
    val arrayContent = match.groupValues[1]
    
    val objects = mutableListOf<String>()
    var depth = 0
    var currentObj = StringBuilder()
    
    for (char in arrayContent) {
        when (char) {
            '{' -> {
                depth++
                currentObj.append(char)
            }
            '}' -> {
                currentObj.append(char)
                depth--
                if (depth == 0 && currentObj.isNotEmpty()) {
                    objects.add(currentObj.toString().trim())
                    currentObj = StringBuilder()
                }
            }
            else -> {
                if (depth > 0) {
                    currentObj.append(char)
                }
            }
        }
    }
    
    return objects
}

fun parseVersionsFromField(fieldJson: String, fieldId: String): Map<String, String> {
    val versions = mutableMapOf<String, String>()
    
    // Find the customField object with matching id
    val fieldIdPos = fieldJson.indexOf(""""id":"$fieldId"""")
    if (fieldIdPos == -1) {
        return versions
    }
    
    // Verify this is a CustomField object by checking $type after the id
    val typeCheckStart = fieldIdPos + """"id":"$fieldId"""".length
    val multiVersionType = """"${'$'}type":"MultiVersionIssueCustomField""""
    val typePos = fieldJson.indexOf(multiVersionType, typeCheckStart)
    
    if (typePos == -1 || typePos > fieldIdPos + 100) {
        return versions
    }
    
    // Now find the start of this CustomField object
    // Search backwards for '{' accounting for nesting
    var objectStart = -1
    var depthStart = 0
    for (i in fieldIdPos downTo 0) {
        when (fieldJson[i]) {
            '}' -> depthStart++
            '{' -> {
                if (depthStart == 0) {
                    objectStart = i
                    break
                }
                depthStart--
            }
        }
    }
    
    if (objectStart == -1) {
        return versions
    }
    
    // Find the end of this object (search forward for matching '}')
    var depthEnd = 0
    var objectEnd = -1
    for (i in objectStart until fieldJson.length) {
        when (fieldJson[i]) {
            '{' -> depthEnd++
            '}' -> {
                depthEnd--
                if (depthEnd == 0) {
                    objectEnd = i
                    break
                }
            }
        }
    }
    
    if (objectEnd == -1) {
        return versions
    }
    
    val objectContent = fieldJson.substring(objectStart, objectEnd + 1)
    
    // Now find "value": [ within this object
    val valueStart = objectContent.indexOf(""""value":""")
    if (valueStart == -1) {
        return versions
    }
    
    val arrayStart = objectContent.indexOf('[', valueStart)
    if (arrayStart == -1) {
        return versions
    }
    
    // Find matching closing bracket
    var arrayDepth = 0
    var arrayEnd = -1
    for (i in arrayStart until objectContent.length) {
        when (objectContent[i]) {
            '[' -> arrayDepth++
            ']' -> {
                arrayDepth--
                if (arrayDepth == 0) {
                    arrayEnd = i
                    break
                }
            }
        }
    }
    
    if (arrayEnd == -1) {
        return versions
    }
    
    val arrayContent = objectContent.substring(arrayStart + 1, arrayEnd)
    
    // Extract version objects from array
    val versionPattern = """"name"\s*:\s*"([^"]+)".*?"id"\s*:\s*"([^"]+)"""".toRegex()
    
    for (match in versionPattern.findAll(arrayContent)) {
        val name = match.groupValues[1]
        val id = match.groupValues[2]
        versions[id] = name
    }
    
    return versions
}

fun findVersionIdInBundle(bundleJson: String, versionName: String): String? {
    val valuesArray = extractJsonArray(bundleJson, "values")
    
    for (valueObj in valuesArray) {
        val name = extractJsonString(valueObj, "name")
        val id = extractJsonString(valueObj, "id")
        
        if (name == versionName && id != null) {
            return id
        }
    }
    
    return null
}

// Retry logic for HTTP operations
fun <T> retryOnFailure(
    maxAttempts: Int = 3,
    delayMs: Long = 1000,
    operation: String,
    block: () -> T
): T {
    var lastException: Exception? = null
    
    for (attempt in 1..maxAttempts) {
        try {
            return block()
        } catch (e: Exception) {
            lastException = e
            if (attempt < maxAttempts) {
                println("[RETRY] $operation failed (attempt $attempt/$maxAttempts): ${e.message}")
                println("   Retrying in ${delayMs}ms...")
                Thread.sleep(delayMs * attempt)
            }
        }
    }
    
    throw lastException ?: Exception("Operation failed after $maxAttempts attempts")
}

// Helper: HTTP GET (unified for both TeamCity and YouTrack)
fun httpGet(url: String, token: String): String {
    val conn = URI(url).toURL().openConnection() as HttpURLConnection
    conn.requestMethod = "GET"
    conn.setRequestProperty("Authorization", "Bearer $token")
    conn.setRequestProperty("Accept", "application/json")
    
    val statusCode = conn.responseCode
    if (statusCode !in 200..299) {
        val errorText = try {
            conn.errorStream?.bufferedReader()?.readText() ?: "No error details"
        } catch (e: Exception) {
            "Could not read error: ${e.message}"
        }
        throw Exception("HTTP $statusCode: $errorText")
    }
    
    return conn.inputStream.bufferedReader().readText()
}

// Helper: HTTP POST
fun httpPost(url: String, token: String, json: String): Pair<Int, String> {
    val conn = URI(url).toURL().openConnection() as HttpURLConnection
    conn.requestMethod = "POST"
    conn.setRequestProperty("Authorization", "Bearer $token")
    conn.setRequestProperty("Content-Type", "application/json")
    conn.doOutput = true
    conn.outputStream.bufferedWriter().use { it.write(json) }
    
    val statusCode = conn.responseCode
    val response = try {
        if (statusCode in 200..299) {
            conn.inputStream.bufferedReader().readText()
        } else {
            conn.errorStream?.bufferedReader()?.readText() ?: ""
        }
    } catch (e: Exception) {
        "Error reading response: ${e.message}"
    }
    
    return Pair(statusCode, response)
}

// Helper: Get last N successful builds from a build type
fun getLastBuilds(buildTypeId: String, count: Int = 1): List<String> {
    println("Fetching last $count successful builds from $buildTypeId...")
    val buildsJson = httpGet(
        "$tcUrl/app/rest/builds?locator=buildType:$buildTypeId,status:SUCCESS,count:$count&fields=build(id)",
        teamcityToken
    )
    
    val buildIds = mutableListOf<String>()
    val idPattern = """"id"\s*:\s*(\d+)""".toRegex()
    for (match in idPattern.findAll(buildsJson)) {
        buildIds.add(match.groupValues[1])
    }
    
    println("Found ${buildIds.size} builds: ${buildIds.joinToString(", ")}")
    return buildIds
}

// Helper: Get triggered build ID from current build
fun getTriggeredByBuildId(): String? {
    println("Checking if build was triggered by another build...")
    try {
        val buildJson = httpGet(
            "$tcUrl/app/rest/builds/id:$currentBuildId?fields=triggered(type,details)",
            teamcityToken
        )
        
        // Check if triggered by finish build trigger
        val triggerType = extractJsonString(buildJson, "type")
        if (triggerType == "finishBuild") {
            // Extract build ID from details string like "Build Example_Dev #1.0.0 (id 12345) has finished"
            val detailsPattern = """\(id (\d+)\)""".toRegex()
            val details = extractJsonString(buildJson, "details") ?: ""
            val match = detailsPattern.find(details)
            
            if (match != null) {
                val buildId = match.groupValues[1]
                println("[AUTO] Triggered by build ID: $buildId")
                return buildId
            }
        }
        
        println("[TEST] Build was not triggered by finishBuild (trigger type: $triggerType)")
        return null
    } catch (e: Exception) {
        println("[WARN] Could not determine trigger source: ${e.message}")
        return null
    }
}

// Determine build IDs to process
val triggeredBuildId = getTriggeredByBuildId()

val buildIdsToProcess = when {
    triggeredBuildId != null -> {
        // Automatic mode: process only the build that triggered this one
        listOf(triggeredBuildId)
    }
    testBuildTypeId.isNotEmpty() -> {
        // Manual test mode: process last 1 successful build
        println("[TEST] Fetching last 1 successful build from $testBuildTypeId")
        getLastBuilds(testBuildTypeId, 1)
    }
    else -> {
        error("This build must be triggered automatically from Dev or Release build, or provide 'test.build.type.id' parameter for testing.")
    }
}

// Helper: Create version in YouTrack bundle and return its ID
fun createVersionInBundle(version: String): String? {
    println("Creating version '$version' in bundle $versionBundleId...")
    
    return try {
        retryOnFailure(maxAttempts = 3, operation = "Create version in bundle") {
        val versionPayload = """
        {
          "name": "$version",
          "startDate": null,
          "releaseDate": null,
          "released": false,
          "description": "",
          "color": {"${'$'}type": "FieldStyle", "id": "0"},
          "${'$'}type": "VersionBundleElement"
        }
        """.trimIndent()

        val (versionStatus, versionResponse) = httpPost(
            "$youtrackUrl/api/admin/customFieldSettings/bundles/version/$versionBundleId/values",
            youtrackToken, versionPayload
        )
        
        when {
            versionStatus in 200..299 -> {
                val versionId = extractJsonString(versionResponse, "id")
                
                if (versionId.isNullOrBlank()) {
                    println("[ERROR] Version created but could not extract ID from response")
                    println("   Response: ${versionResponse.take(200)}")
                    throw JsonParseException("Could not extract version ID from response")
                }
                
                println("[OK] Version created: $version (id: $versionId)")
                versionId
            }
            versionStatus == 409 -> {
                println("[INFO] Version already exists (HTTP 409): $version, fetching ID...")
                
                val bundleJson = retryOnFailure(maxAttempts = 2, operation = "Fetch bundle") {
                    httpGet(
                        "$youtrackUrl/api/admin/customFieldSettings/bundles/version/$versionBundleId?fields=values(id,name)",
                        youtrackToken
                    )
                }
                
                val versionId = findVersionIdInBundle(bundleJson, version)
                
                if (versionId.isNullOrBlank()) {
                    println("[ERROR] Could not find version ID in bundle for version: $version")
                    throw JsonParseException("Version exists but ID not found in bundle")
                }
                
                println("[OK] Found existing version ID: $versionId")
                versionId
            }
            versionStatus == 400 -> {
                val errorDesc = extractJsonString(versionResponse, "error_description") ?: ""
                val isDuplicate = errorDesc.contains("unique", ignoreCase = true) || 
                                 errorDesc.contains("already exists", ignoreCase = true)
                
                if (isDuplicate) {
                    println("[INFO] Version already exists (HTTP 400: $errorDesc), fetching ID...")
                    
                    val bundleJson = retryOnFailure(maxAttempts = 2, operation = "Fetch bundle") {
                        httpGet(
                            "$youtrackUrl/api/admin/customFieldSettings/bundles/version/$versionBundleId?fields=values(id,name)",
                            youtrackToken
                        )
                    }
                    
                    val versionId = findVersionIdInBundle(bundleJson, version)
                    
                    if (versionId.isNullOrBlank()) {
                        println("[ERROR] Could not find version ID in bundle for version: $version")
                        throw JsonParseException("Version exists but ID not found in bundle")
                    }
                    
                    println("[OK] Found existing version ID: $versionId")
                    versionId
                } else {
                    println("[ERROR] Failed to create version (HTTP $versionStatus)")
                    println("   Error: $errorDesc")
                    if (versionResponse.isNotEmpty()) {
                        println("   Response: ${versionResponse.take(300)}")
                    }
                    throw Exception("HTTP $versionStatus: $errorDesc")
                }
            }
            else -> {
                println("[ERROR] Failed to create version (HTTP $versionStatus)")
                if (versionResponse.isNotEmpty()) {
                    println("   Response: ${versionResponse.take(300)}")
                }
                throw Exception("HTTP $versionStatus: Failed to create version")
            }
        }
        }
    } catch (e: Exception) {
        println("[ERROR] Error creating/finding version after retries: ${e.message}")
        null
    }
}

// Helper: Update issue in YouTrack
// Returns: "updated", "skipped", or "failed"
fun updateIssue(issueId: String, versionName: String, versionId: String): String {
    return try {
        retryOnFailure(maxAttempts = 3, operation = "Update issue $issueId") {
            // Step 1: Read current fix versions with IDs
            val issueJson = httpGet(
                "$youtrackUrl/api/issues/$issueId?fields=customFields(id,value(id,name))",
                youtrackToken
            )
            
            // Step 2: Extract existing version IDs using JSON parser
            val existingVersions = parseVersionsFromField(issueJson, fixVersionsFieldId)
            
            // Step 3: Add new version if not already present
            val updatedVersions = existingVersions.toMutableMap()
            if (versionId !in updatedVersions) {
                updatedVersions[versionId] = versionName
            } else {
                println("[INFO] Version $versionName already exists in $issueId, skipping update")
                return@retryOnFailure "skipped"
            }
            
            val existingNames = existingVersions.values.sorted()
            println("   Existing versions: ${existingNames.joinToString(", ").ifEmpty { "none" }}")
            println("   Adding version: $versionName")
            println("   Result will be: ${updatedVersions.values.sorted().joinToString(", ")}")
            
            if (dryRun) {
                println("[DRY RUN] Would update $issueId")
                println("   Would set Fix versions to: ${updatedVersions.values.sorted().joinToString(", ")}")
                return@retryOnFailure "updated"
            }
            
            // Step 4: Build payload with all version IDs
            val versionsJson = updatedVersions.keys.sorted().joinToString(",\n") { id ->
                """            { "id": "$id" }"""
            }
            
            val payload = """
            {
              "customFields": [
                {
                  "${'$'}type": "MultiVersionIssueCustomField",
                  "id": "$fixVersionsFieldId",
                  "value": [
$versionsJson
                  ]
                }
              ]
            }
            """.trimIndent()
            
            // Step 5: Update issue
            val (statusCode, response) = httpPost(
                "$youtrackUrl/api/issues/$issueId", youtrackToken, payload
            )
            
            if (statusCode in 200..299) {
                println("[OK] Successfully updated $issueId")
                println("   Fix versions: ${updatedVersions.values.sorted().joinToString(", ")}")
                "updated"
            } else {
                println("[ERROR] Failed to update $issueId (HTTP $statusCode)")
                if (response.isNotEmpty()) {
                    println("   Response: ${response.take(300)}")
                }
                throw Exception("HTTP $statusCode: Failed to update issue")
            }
        }
    } catch (e: Exception) {
        println("[ERROR] Failed to update $issueId after retries: ${e.message}")
        "failed"
    }
}

// Process all builds
var totalSuccessCount = 0
var totalSkippedCount = 0
var totalFailCount = 0
val allSuccessfulIssues = mutableMapOf<String, String>()
val allSkippedIssues = mutableMapOf<String, String>()
val allFailedIssues = mutableMapOf<String, String>()

for (buildId in buildIdsToProcess) {
    println("############################################")
    println("Processing build: $buildId")
    println("############################################")
    
    // Get build info
    val buildJson = httpGet("$tcUrl/app/rest/builds/id:$buildId", teamcityToken)
    val version = Regex(""""number"\s*:\s*"([^"]+)"""").find(buildJson)?.groupValues?.get(1)
        ?: error("Could not determine version from build $buildId")

    println("Build Version: $version")
    println("YouTrack URL: $youtrackUrl")
    println("Project: $youtrackProject")
    
    // Get changes from build
    println("Fetching changes from build...")
    val changesText = try {
        val changesJson = httpGet(
            "$tcUrl/app/rest/changes?locator=build:(id:$buildId)&fields=change(id,comment)",
            teamcityToken
        )
        
        // Extract all comments from changes
        val comments = mutableListOf<String>()
        val commentPattern = """"comment"\s*:\s*"([^"]*)"""".toRegex()
        for (match in commentPattern.findAll(changesJson)) {
            val comment = match.groupValues[1]
                .replace("\\n", "\n")
                .replace("\\r", "\r")
                .replace("\\t", "\t")
                .replace("\\\"", "\"")
            if (comment.isNotBlank()) {
                comments.add(comment)
            }
        }
        
        println("Found ${comments.size} commit(s)")
        comments.joinToString("\n")
    } catch (e: Exception) {
        println("[WARN] Could not fetch changes: ${e.message}")
        continue
    }

    // Extract issue IDs and normalize them
    // Strategy: Find lines starting with "Fix", extract all CMP-X from SAME line
    val issuesSet = mutableSetOf<String>()
    val issueIdPattern = Regex("""(?i)CMP-[0-9]+""")
    
    changesText.lines().forEach { line ->
        if (issuePattern.containsMatchIn(line)) {
            // Extract all CMP-X from this line (separated by any delimiters)
            val issueIds = issueIdPattern.findAll(line).map { it.value.uppercase() }
            issuesSet.addAll(issueIds)
        }
    }
    
    val issues = issuesSet.toSet()

    if (issues.isEmpty()) {
        println("[INFO] No issues found in build changes")
        continue
    }

    println("Found ${issues.size} issue(s):")
    issues.forEach { println("  - $it") }
    
    // Create version in bundle and get its ID
    val versionId = createVersionInBundle(version)
    if (versionId == null) {
        println("[WARN] Failed to create/find version, skipping this build")
        continue
    }
    
    // Update YouTrack
    println("\nUpdating YouTrack tickets...")
    var buildSuccessCount = 0
    var buildSkippedCount = 0
    var buildFailCount = 0

    for (issueId in issues.sorted()) {
        println("----------------------------------------")
        println("Processing: $issueId")
        
        when (updateIssue(issueId, version, versionId)) {
            "updated" -> {
                buildSuccessCount++
                allSuccessfulIssues[issueId] = version
            }
            "skipped" -> {
                buildSkippedCount++
                allSkippedIssues[issueId] = version
            }
            else -> {
                buildFailCount++
                allFailedIssues[issueId] = version
            }
        }
        
        Thread.sleep(500)
    }

    totalSuccessCount += buildSuccessCount
    totalSkippedCount += buildSkippedCount
    totalFailCount += buildFailCount
}

println("============================================")
println("SUMMARY:")
println("============================================")
if (dryRun) {
    println("[DRY RUN] No changes were made")
}
println("  Total unique issues: ${allSuccessfulIssues.size + allSkippedIssues.size + allFailedIssues.size}")
if (dryRun) {
    println("  [OK] Would update: ${allSuccessfulIssues.size}")
} else {
    println("  [OK] Updated: ${allSuccessfulIssues.size}")
}
println("  [SKIP] Has this version: ${allSkippedIssues.size}")
println("  [ERROR] Failed: ${allFailedIssues.size}")

if (allSuccessfulIssues.isNotEmpty() || allSkippedIssues.isNotEmpty()) {
    println()
    if (dryRun) {
        println("Would update tickets:")
    } else {
        println("Updated tickets:")
    }
    allSuccessfulIssues.forEach { (issueId, version) ->
        println("  [OK] $issueId (v$version) -> $youtrackUrl/issue/$issueId")
    }
    allSkippedIssues.forEach { (issueId, version) ->
        println("  [SKIP] $issueId (v$version) -- $youtrackUrl/issue/$issueId")
    }
}

if (allFailedIssues.isNotEmpty()) {
    println()
    println("Failed tickets:")
    allFailedIssues.forEach { (issueId, version) ->
        println("  [ERROR] $issueId (v$version) -> $youtrackUrl/issue/$issueId")
    }
}
println("============================================")

if (allFailedIssues.isNotEmpty()) {
    println("[WARN] Some issues failed to update")
    kotlin.system.exitProcess(1)
}

if (dryRun) {
    println("Dry run completed successfully!")
} else {
    println("All issues processed successfully!")
}

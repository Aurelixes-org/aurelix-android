import groovy.json.JsonSlurper

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
}

// Version SSOT loaded dynamically from root version.json
@Suppress("UNCHECKED_CAST")
val versionMetadata = JsonSlurper().parse(rootProject.file("version.json")) as Map<String, Any>
val aurelixVersionName = (versionMetadata["version"] as? String)?.takeIf { it.isNotBlank() }
    ?: error("Missing or blank 'version' in version.json")
val aurelixVersionCode = (versionMetadata["build"] as? Number)?.toInt()
    ?: error("Missing or invalid 'build' in version.json")

extra["aurelixVersionName"] = aurelixVersionName
extra["aurelixVersionCode"] = aurelixVersionCode

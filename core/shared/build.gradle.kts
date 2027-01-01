import groovy.json.JsonSlurper
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

val endpointsFilePath = providers.gradleProperty("aurelixEndpointsFile").orElse("endpoints.json")
val endpointsFile = rootProject.layout.projectDirectory.file(endpointsFilePath)
val generatedEndpointsDir = layout.buildDirectory.dir("generated/source/endpoints/kotlin")

val generateAurelixEndpoints = tasks.register("generateAurelixEndpoints") {
    inputs.file(endpointsFile)
    outputs.dir(generatedEndpointsDir)

    doLast {
        val file = endpointsFile.get().asFile
        require(file.exists()) { "Endpoints config file not found: ${file.absolutePath}" }

        @Suppress("UNCHECKED_CAST")
        val raw = JsonSlurper().parse(file) as Map<String, Any?>

        fun requireNonBlankString(key: String): String =
            (raw[key] as? String)?.trim()?.takeIf { it.isNotEmpty() }
                ?: error("Missing or blank '$key' in ${file.name}")

        fun quote(value: String): String =
            "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"").replace("$", "\\$") + "\""

        val apiBaseUrl = requireNonBlankString("apiBaseUrl")
        val portalBaseUrl = requireNonBlankString("portalBaseUrl")
        val registerUrl = requireNonBlankString("registerUrl")
        val pricingUrl = requireNonBlankString("pricingUrl")
        val updateManifestUrl = requireNonBlankString("updateManifestUrl")

        @Suppress("UNCHECKED_CAST")
        val directDomainSuffixes = (raw["directDomainSuffixes"] as? List<*>)
            ?.mapNotNull { (it as? String)?.trim()?.takeIf { s -> s.isNotEmpty() } }
            ?: error("Missing or invalid 'directDomainSuffixes' list in ${file.name}")

        val suffixesLiteral = directDomainSuffixes.joinToString(separator = ",\n        ") { quote(it) }

        val outputFile = generatedEndpointsDir.get()
            .file("link/aurelixes/android/core/shared/AurelixEndpoints.kt")
            .asFile
        outputFile.parentFile.mkdirs()
        outputFile.writeText(
            """
            |package link.aurelixes.android.core.shared
            |
            |/**
            | * Generated from ${file.name} at build time. Do not edit manually.
            | */
            |object AurelixEndpoints {
            |    const val API_BASE_URL: String = ${quote(apiBaseUrl)}
            |    const val PORTAL_BASE_URL: String = ${quote(portalBaseUrl)}
            |    const val REGISTER_URL: String = ${quote(registerUrl)}
            |    const val PRICING_URL: String = ${quote(pricingUrl)}
            |    const val UPDATE_MANIFEST_URL: String = ${quote(updateManifestUrl)}
            |    val DIRECT_DOMAIN_SUFFIXES: List<String> = listOf(
            |        $suffixesLiteral,
            |    )
            |}
            |""".trimMargin(),
        )
    }
}

sourceSets {
    main {
        kotlin.srcDir(generatedEndpointsDir)
    }
}

tasks.named("compileKotlin") {
    dependsOn(generateAurelixEndpoints)
}

dependencies {
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}

// Allow root `./gradlew testDebugUnitTest` to execute pure-JVM unit tests as well.
tasks.register("testDebugUnitTest") {
    dependsOn("test")
}

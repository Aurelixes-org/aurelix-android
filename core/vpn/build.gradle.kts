import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.serialization)
}

val libboxAar = file("libs/libbox.aar")

val isCi = System.getenv("CI").equals("true", ignoreCase = true)
val configuredCompileSdk = providers.gradleProperty("aurelixCompileSdk").orNull?.toInt()
    ?: if (isCi) 35 else 37

android {
    namespace = "link.aurelixes.android.core.vpn"
    compileSdk = configuredCompileSdk
    if (!isCi) {
        buildToolsVersion = "36.0.0"
    }

    defaultConfig {
        minSdk = 26
        buildConfigField("boolean", "HAS_LIBBOX_AAR", libboxAar.exists().toString())
    }

    buildFeatures {
        buildConfig = true
    }

    sourceSets {
        getByName("main") {
            if (libboxAar.exists()) {
                kotlin.srcDir("src/libbox/kotlin")
            } else {
                kotlin.srcDir("src/nolibbox/kotlin")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    api(project(":core:shared"))

    if (libboxAar.exists()) {
        implementation(files(libboxAar))
    }

    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}

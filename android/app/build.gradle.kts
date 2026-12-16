plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// Version name comes from gradle.properties; CI passes the build number and commit.
val appVersionName: String = providers.gradleProperty("VERSION_NAME").get()
val buildNumber: String = providers.environmentVariable("BUILD_NUMBER").getOrElse("0")
    .filter { it.isLetterOrDigit() || it == '.' || it == '-' }
    .ifEmpty { "0" }
val gitSha: String = providers.environmentVariable("GIT_SHA").getOrElse("dev")
    .filter { it.isLetterOrDigit() }
    .take(12)
    .ifEmpty { "dev" }

/** Semantic version to versionCode: major * 10000 + minor * 100 + patch (1.2.3 -> 10203). */
fun versionCodeOf(version: String): Int {
    val numbers = version.substringBefore('-').substringBefore('+').split('.')
        .map { it.trim().toIntOrNull() ?: error("VERSION_NAME must be MAJOR.MINOR.PATCH, was '$version'") }
    require(numbers.size == 3) { "VERSION_NAME must be MAJOR.MINOR.PATCH, was '$version'" }
    val (major, minor, patch) = numbers
    require(major >= 0 && minor in 0..99 && patch in 0..99) { "VERSION_NAME parts out of range: '$version'" }
    return major * 10_000 + minor * 100 + patch
}

// Release signing from the environment; without it release builds use the debug key so CI
// artifacts are still installable.
val keystoreFile: String? = providers.environmentVariable("PLOWMAP_KEYSTORE_FILE").orNull
val keystorePassword: String? = providers.environmentVariable("PLOWMAP_KEYSTORE_PASSWORD").orNull
val releaseKeyAlias: String? = providers.environmentVariable("PLOWMAP_KEY_ALIAS").orNull
val releaseKeyPassword: String? = providers.environmentVariable("PLOWMAP_KEY_PASSWORD").orNull
val hasReleaseKeystore: Boolean =
    listOf(keystoreFile, keystorePassword, releaseKeyAlias, releaseKeyPassword).all { !it.isNullOrBlank() }

android {
    namespace = "app.plowmap.driver"
    // AGP 9 compiles Kotlin itself (no kotlin-android plugin); its JVM target follows
    // compileOptions below. Compose 1.13 needs API 37.1 (a minor SDK release); OkHttp 5
    // needs 37.
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "app.plowmap.driver"
        minSdk = 26
        targetSdk = 35
        versionCode = versionCodeOf(appVersionName)
        versionName = appVersionName

        buildConfigField("String", "BUILD_NUMBER", "\"$buildNumber\"")
        buildConfigField("String", "GIT_SHA", "\"$gitSha\"")
    }

    signingConfigs {
        if (hasReleaseKeystore) {
            create("release") {
                storeFile = file(keystoreFile!!)
                storePassword = keystorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfig = signingConfigs.getByName(if (hasReleaseKeystore) "release" else "debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        buildConfig = true
        compose = true
    }

    lint {
        abortOnError = true
        warningsAsErrors = false
        checkReleaseBuilds = true
        lintConfig = file("lint.xml")
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}


dependencies {
    implementation(project(":core"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)
    implementation(libs.maplibre.android)

    testImplementation(libs.junit)
    testImplementation(libs.okhttp.mockwebserver)
}

import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.cbreader.app"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.cbreader.app"
        minSdk = 30
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
    }
    // Every build is signed with the key committed in signing/, so anyone can build an installable
    // APK and updates install over each other. A git-ignored keystore.properties can override it.
    val keys = Properties().apply {
        rootProject.file("keystore.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
    }
    signingConfigs {
        create("release") {
            storeFile = rootProject.file(keys.getProperty("storeFile", "signing/cbreader-release.jks"))
            storePassword = keys.getProperty("storePassword", "cbreader")
            keyAlias = keys.getProperty("keyAlias", "cbreader")
            keyPassword = keys.getProperty("keyPassword", "cbreader")
        }
    }
    buildTypes {
        release { signingConfig = signingConfigs.getByName("release") }
        debug { signingConfig = signingConfigs.getByName("release") } // Run ▶ installs over a downloaded APK
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all { test -> System.getenv("SHOTS")?.let { test.systemProperty("shots", it) } }
    }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    // RAR (4 and 5), ZIP, 7z and TAR in one native library
    implementation("com.github.omicronapps:7-Zip-JBinding-4Android:Release-16.02-2.02")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.18.1")
}

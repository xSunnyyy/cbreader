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

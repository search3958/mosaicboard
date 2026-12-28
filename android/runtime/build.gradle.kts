import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "dev.mosaicboard.runtime"
    compileSdk = 36

    defaultConfig {
        minSdk = 26
        consumerProguardFiles("consumer-rules.pro")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                it.maxHeapSize = "1200m"
                // Robolectric keeps its android-all runtime jar under ~/.m2 and its
                // scratch files under java.io.tmpdir. Both are pointed into the build
                // directory so the tests do not depend on where $HOME points (on a
                // small tmpfs the jar does not fit) and a clean checkout leaves nothing
                // behind. The jar is downloaded on the first run.
                val home = rootProject.layout.buildDirectory.dir("robolectric-home").get().asFile
                val temp = rootProject.layout.buildDirectory.dir("test-tmp").get().asFile
                home.mkdirs()
                temp.mkdirs()
                it.systemProperty("user.home", home.absolutePath)
                it.systemProperty("java.io.tmpdir", temp.absolutePath)
            }
        }
    }
    buildFeatures {
        compose = true
    }
    kotlin {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }
    val wrenResources = rootProject.layout.buildDirectory.dir("generated/wren").get().asFile
    sourceSets["main"].resources.srcDir(wrenResources)
    sourceSets["test"].resources.srcDir(wrenResources)
}

// The Wren module is a build artifact, not a checked-in copy. The root build script
// stages it into `build/generated/wren` while the build is configured, before any
// resource task runs, so the resources below can package it directly.

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.chicory.runtime)
    implementation(libs.chicory.wasm)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.activity.compose)
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}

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

// The Wren module is a build artifact, not a checked-in copy: stage it before
// the java resources that package it are merged.
tasks.matching {
    it.name.startsWith("process") && it.name.endsWith("JavaRes") ||
        it.name == "mergeDebugUnitTestResources" ||
        it.name == "mergeDebugAndroidTestResources"
}.configureEach { dependsOn(rootProject.tasks.named("stageWrenWasm")) }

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
}

import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.compose) apply false
}

// The Wren VM is compiled once in wren/ and shipped inside the runtime module
// as a Java resource, so both the app and the JVM unit tests load the same
// bytes. `wren/build.sh` (MB_ANDROID=1) produces the Android module; the file
// is copied next to the runtime resources here so a clean checkout builds
// without any extra step.
val wrenWasm = rootProject.file("../wren/dist/mosaicboard-wren-android.wasm")
val wrenStage = rootProject.layout.buildDirectory.dir("generated/wren").get().asFile

if (wrenWasm.isFile) {
    wrenStage.mkdirs()
    val target = File(wrenStage, wrenWasm.name)
    if (!target.isFile || target.length() != wrenWasm.length() || target.lastModified() < wrenWasm.lastModified()) {
        wrenWasm.copyTo(target, overwrite = true)
    }
} else {
    logger.warn("mosaicboard: ${wrenWasm.path} is missing — run `MB_ANDROID=1 sh wren/build.sh`")
}

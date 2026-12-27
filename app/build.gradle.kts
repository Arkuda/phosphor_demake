import java.io.File
import java.net.URL
import java.security.MessageDigest

plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }

// VoiceNote speech engine: pinned sherpa-onnx release AAR, fetched on first build, SHA-256 verified.
val sherpaVersion = "2.0.4"
val sherpaAar = file("build/sherpa/sherpa-onnx-$sherpaVersion.aar")
val sherpaSha256 = "1a0408dd0b315e20c2f7a340476c56e5581e923f44e0dc38e9f7750640905efc"

fun sha256OfFile(path: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    path.inputStream().use { input ->
        val buffer = ByteArray(1 shl 16)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

tasks.register("downloadSherpaOnnxAar") {
    description = "Downloads the pinned sherpa-onnx Android AAR when missing"
    outputs.file(sherpaAar)
    doLast {
        if (sherpaAar.exists() && sha256OfFile(sherpaAar) == sherpaSha256) return@doLast
        sherpaAar.parentFile.mkdirs()
        val target = file("build/sherpa/sherpa-onnx-$sherpaVersion.aar.tmp")
        val url = "https://github.com/k2-fsa/sherpa-onnx/releases/download/v$sherpaVersion/sherpa-onnx-$sherpaVersion.aar"
        logger.lifecycle("Downloading sherpa-onnx $sherpaVersion AAR…")
        URL(url).openStream().use { input -> target.outputStream().use(input::copyTo) }
        val digest = sha256OfFile(target)
        if (digest != sherpaSha256) {
            target.delete()
            throw IllegalStateException("sherpa-onnx AAR checksum mismatch: $digest")
        }
        if (!target.renameTo(sherpaAar)) {
            target.copyTo(sherpaAar, overwrite = true)
            target.delete()
        }
    }
}

android {
    namespace = "dev.phosphor.launcher"
    compileSdk = 35
    defaultConfig {
        applicationId = "dev.phosphor.launcher"
        minSdk = 26
        targetSdk = 35
        versionCode = 26
        versionName = "1.8.10"
        // The sherpa-onnx AAR ships four ABIs; keep the two that matter (phone + emulator).
        ndk { abiFilters.addAll(listOf("arm64-v8a", "x86_64")) }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    buildTypes { release { isMinifyEnabled = false } }
}

tasks.named("preBuild") { dependsOn("downloadSherpaOnnxAar") }

dependencies {
    implementation(files(sherpaAar))
    // Unit tests for the backup codec: real JVM org.json, not the android.jar stub.
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
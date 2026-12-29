import java.io.File
import java.net.URL
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }

val tinyAsrRevision = "c2e03f26442ab2e4b9e14c3919a85eede2f86d84"
val tinyAsrSource = layout.buildDirectory.dir("tinyasr/$tinyAsrRevision").get().asFile
val tinyAsrAssets = layout.buildDirectory.dir("generated/tinyasr/packaged").get().asFile
val modelBase = "https://huggingface.co/TelegramMessenger/TinyASR/resolve/0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239/models"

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

fun downloadVerified(url: String, target: File, sha256: String) {
    if (target.isFile && sha256OfFile(target) == sha256) return
    target.parentFile.mkdirs()
    val part = File(target.parentFile, "${target.name}.part")
    try {
        val connection = URL(url).openConnection().apply {
            connectTimeout = 15_000
            readTimeout = 30_000
        }
        connection.getInputStream().use { input -> part.outputStream().use(input::copyTo) }
        check(sha256OfFile(part) == sha256) { "Checksum mismatch for ${target.name}" }
        Files.move(part.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
    } finally {
        part.delete()
    }
}

val fetchTinyAsrSource by tasks.registering {
    inputs.property("revision", tinyAsrRevision)
    outputs.files(listOf("Cargo.toml", "LICENSE").map { File(tinyAsrSource, it) })
    outputs.dirs(listOf("include", "src").map { File(tinyAsrSource, it) })
    doLast {
        delete(tinyAsrSource)
        tinyAsrSource.mkdirs()
        fun git(vararg args: String) {
            exec { commandLine("git", "-C", tinyAsrSource.absolutePath, *args) }
        }
        git("init", "--quiet")
        git("remote", "add", "origin", "https://github.com/dkaraush/tinyasr.git")
        git("-c", "protocol.version=2", "fetch", "--quiet", "--depth=1", "--filter=blob:limit=1m", "origin", tinyAsrRevision)
        git("sparse-checkout", "set", "--no-cone", "/Cargo.toml", "/LICENSE", "/src/", "/include/")
        git("checkout", "--quiet", "--detach", tinyAsrRevision)
    }
}

val prepareTinyAsrAssets by tasks.registering {
    val assets = File(tinyAsrAssets, "tinyasr")
    val modelFiles = mapOf(
        "en-ru-uk.tzf" to "5215d4e6c90b9c119f1267862d83833ba5b6ea9c28c5df4ebefe4265e26f2f53",
        "silero_vad.onnx" to "4f4fd094f7d05a852d037c5c190c91fd2c0b87047f4f788da63ad7322e7fbc13",
    )
    val vadLicense = "https://raw.githubusercontent.com/snakers4/silero-vad/446da2ad95fc90d67a3b12e12ea3f5410b9b3ec4/LICENSE"
    dependsOn(fetchTinyAsrSource)
    inputs.property("modelBase", modelBase)
    inputs.property("modelHashes", modelFiles)
    inputs.property("vadLicense", vadLicense)
    inputs.file(File(tinyAsrSource, "LICENSE"))
    outputs.dir(tinyAsrAssets)
    doLast {
        // AAPT expands assets ending in ".gz"; retain the original gzip streams inside the APK.
        modelFiles.forEach { (name, sha256) -> downloadVerified("$modelBase/$name.gz", File(assets, "$name.gzip"), sha256) }
        downloadVerified(vadLicense, File(assets, "Silero-VAD.txt"), "2e63e9a38b6e8fc0c7bc37ce174caca1862870856c6daf5697cfb785e925520b")
        File(tinyAsrSource, "LICENSE").copyTo(File(assets, "TinyASR.txt"), overwrite = true)
    }
}

android {
    namespace = "dev.phosphor.launcher"
    compileSdk = 35
    ndkVersion = "29.0.13113456"
    defaultConfig {
        applicationId = "dev.phosphor.launcher"
        minSdk = 26
        targetSdk = 35
        versionCode = 28
        versionName = "1.8.12"
        ndk { abiFilters.addAll(listOf("arm64-v8a", "x86_64")) }
        externalNativeBuild.cmake {
            arguments.add("-DTINYASR_SOURCE_DIR=${tinyAsrSource.invariantSeparatorsPath}")
        }
    }
    externalNativeBuild.cmake {
        path = file("src/main/cpp/CMakeLists.txt")
        version = "3.22.1"
    }
    sourceSets["main"].assets.srcDir(tinyAsrAssets)
    androidResources.noCompress.add("gzip")
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    buildTypes { release { isMinifyEnabled = false } }
}

tasks.named("preBuild") { dependsOn(prepareTinyAsrAssets) }
tasks.matching { it.name.startsWith("configureCMake") }.configureEach { dependsOn(fetchTinyAsrSource) }

dependencies {
    // Unit tests for the backup codec: real JVM org.json, not the android.jar stub.
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
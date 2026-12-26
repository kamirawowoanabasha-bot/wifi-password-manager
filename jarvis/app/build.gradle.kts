import java.net.URI
import java.security.MessageDigest

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.jarvis.perso"
    compileSdk { version = release(37) }

    defaultConfig {
        applicationId = "com.jarvis.perso"
        minSdk { version = release(33) }
        targetSdk { version = release(36) }
        versionCode = 15
        versionName = "2.5.1"
        ndk { abiFilters += providers.gradleProperty("abi").getOrElse("arm64-v8a") } // -Pabi=x86_64 pour un téléphone virtuel.
    }
    buildTypes { release { isMinifyEnabled = false; signingConfig = signingConfigs.getByName("debug") } }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    buildFeatures { compose = true }
    // MediaPipe lit son modèle directement dans l'APK : il doit rester non compressé.
    androidResources { noCompress += "task" }
    packaging {
        resources { excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "META-INF/DEPENDENCIES", "META-INF/**/LICENSE*", "META-INF/LICENSE*", "META-INF/NOTICE*", "META-INF/INDEX.LIST", "META-INF/*.kotlin_module") }
        // Interfaces C et C++ de sherpa-onnx, inutiles ici.
        // APK compressé : il est installé à la main, sa taille compte plus que le temps d'installation.
        dex { useLegacyPackaging = true }
        jniLibs { useLegacyPackaging = true; excludes += setOf("**/libsherpa-onnx-c-api.so", "**/libsherpa-onnx-cxx-api.so") }
    }
    testOptions { unitTests { isIncludeAndroidResources = true; all { it.maxParallelForks = 4 } } }
}

kotlin { jvmToolchain(21); compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    implementation(project(":core"))
    implementation(files("libs/sherpa-onnx-2.0.4.aar"))
    implementation("com.google.mediapipe:tasks-vision:1.5.0") {
        // Sert à recevoir des modèles par le Play Store : inutile ici, et cela se lançait à chaque ouverture de l'application.
        exclude("com.google.android.play", "ai-delivery")
    }
    // Lit ce qui est écrit sur une image de l'écran, dans le téléphone et sans internet.
    implementation("com.google.mlkit:text-recognition:16.0.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("com.squareup.okhttp3:okhttp:5.5.1")
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-service:2.11.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.0")
    implementation("androidx.camera:camera-camera2:1.7.0")
    implementation("androidx.camera:camera-lifecycle:1.7.0")
    implementation(platform("androidx.compose:compose-bom:2026.09.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.18")
    testImplementation("androidx.test:core:1.7.0")
    testImplementation("com.squareup.okhttp3:mockwebserver3:5.5.1")
    testImplementation(platform("androidx.compose:compose-bom:2026.09.00"))
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation(platform("androidx.compose:compose-bom:2026.09.00"))
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}

/** Récupère les modèles de voix et de gestes, avec contrôle de leur empreinte. */
val downloadModels = tasks.register("downloadModels") {
    val sherpa = "https://github.com/k2-fsa/sherpa-onnx/releases/download"
    val speech = "sherpa-onnx-streaming-zipformer-fr-kroko-2025-08-06"
    val libs = layout.projectDirectory.dir("libs").asFile
    val models = layout.projectDirectory.dir("src/main/assets/models").asFile
    val archive = layout.buildDirectory.file("$speech.tar.bz2").get().asFile
    val checksums = mapOf(
        "sherpa-onnx-2.0.4.aar" to "1a0408dd0b315e20c2f7a340476c56e5581e923f44e0dc38e9f7750640905efc",
        "decoder.onnx" to "6aed547570e3ab5afc05429a017cedd3a056c16df3baa5703f02461cefa25bac",
        "encoder.onnx" to "e02facae1daf6f1f13da67ea3ace7c722516d0868d1768d78c0580bc22cc0c5b",
        "gesture_recognizer.task" to "97952348cf6a6a4915c2ea1496b4b37ebabc50cbbf80571435643c455f2b0482",
        "joiner.onnx" to "a51eec759bcdcaae2614686fa2a8b57417b2d420dd55a5a5558b388d35a9b2b6",
        "silero_vad.onnx" to "9e2449e1087496d8d4caba907f23e0bd3f78d91fa552479bb9c23ac09cbb1fd6",
        "tokens.txt" to "fedfb9c844bfb2bf14171f8184863e3d617b815a8667bdd9fc9a3149fde73298",
        "sherpa-onnx-streaming-zipformer-fr-kroko-2025-08-06.tar.bz2" to "e6ffd3dc43725cd6c8137b05c739f15607d0df946b9b90eb141e10059efca024",
    )
    outputs.dir(libs)
    outputs.dir(models)
    doLast {
        fun ok(f: File) = f.exists() && MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { "%02x".format(it) } == checksums.getValue(f.name)
        fun fetch(url: String, to: File) {
            if (ok(to)) return
            to.parentFile.mkdirs()
            URI(url).toURL().openStream().use { input -> to.outputStream().use(input::copyTo) }
            check(ok(to)) { "Empreinte inattendue pour ${to.name}" }
        }
        fetch("$sherpa/v2.0.4/sherpa-onnx-2.0.4.aar", libs.resolve("sherpa-onnx-2.0.4.aar"))
        fetch("$sherpa/asr-models/silero_vad.onnx", models.resolve("silero_vad.onnx"))
        fetch("https://storage.googleapis.com/mediapipe-models/gesture_recognizer/gesture_recognizer/float16/1/gesture_recognizer.task", models.resolve("gesture_recognizer.task"))
        val speechFiles = listOf("encoder.onnx", "decoder.onnx", "joiner.onnx", "tokens.txt")
        if (speechFiles.any { !ok(models.resolve(it)) }) {
            fetch("$sherpa/asr-models/$speech.tar.bz2", archive)
            val process = ProcessBuilder(listOf("tar", "xjf", archive.path, "-C", models.path, "--strip-components=1") + speechFiles.map { "$speech/$it" }).inheritIO().start()
            check(process.waitFor() == 0) { "Extraction du modèle de voix impossible" }
            speechFiles.forEach { check(ok(models.resolve(it))) { "Empreinte inattendue pour $it" } }
        }
    }
}
tasks.named("preBuild") { dependsOn(downloadModels) }

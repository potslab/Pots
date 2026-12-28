import java.security.MessageDigest

plugins {
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
}

android {
    namespace = "com.pusios.pots"
    compileSdk =
        libs.versions.android.compileSdk
            .get()
            .toInt()
    ndkVersion = "29.0.14206865"

    defaultConfig {
        applicationId = "com.pusios.pots"
        minSdk =
            libs.versions.android.minSdk
                .get()
                .toInt()
        targetSdk =
            libs.versions.android.targetSdk
                .get()
                .toInt()
        versionCode =
            libs.versions.android.versionCode
                .get()
                .toInt()
        versionName = libs.versions.appVersion.get()
    }

    flavorDimensions += "distribution"
    productFlavors {
        create("playStore") {
            dimension = "distribution"
        }
        create("foss") {
            dimension = "distribution"
            isDefault = true
        }
    }

    packaging {
        resources {
            // BouncyCastle ships the same META-INF/LICENSE.md in bcprov, bcpkix and bcutil
            // (device control certificates need bcpkix next to the existing bcprov).
            excludes += "/META-INF/{AL2.0,LGPL2.1,LICENSE.md}"
        }
        jniLibs {
            useLegacyPackaging = true
        }
    }

    signingConfigs {
        create("release") {
            val ksFile = System.getenv("KEYSTORE_FILE")
            if (ksFile != null) {
                storeFile = file(ksFile)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEYSTORE_PASSWORD")
            }
        }
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "../composeApp/proguard-rules.pro")
            signingConfig =
                if (System.getenv("KEYSTORE_FILE") != null) {
                    signingConfigs.getByName("release")
                } else {
                    signingConfigs.getByName("debug")
                }
        }
    }

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
}

// The APK bundles the Linux and Windows device-agent packages so an Android controller can share
// them over the LAN (the Android package itself is served from the installed APK's sourceDir).
// The binaries live in src/main/assets/device-control/artifacts (same pattern as the Piper model);
// this check fails the build with a clear message when the catalog and the files drift, instead
// of shipping a Share button that cannot serve that OS.
val verifyDeviceControlAssets =
    tasks.register("verifyDeviceControlAssets") {
        group = "verification"
        description = "Verifies bundled device-control packages against assets/device-control/artifacts/manifest.json."
        val assetsDir = layout.projectDirectory.dir("src/main/assets/device-control/artifacts")
        val marker = layout.buildDirectory.file("device-control-assets/verified.txt")
        inputs.dir(assetsDir)
        outputs.file(marker)
        doLast {
            val dir = assetsDir.asFile
            val manifest = dir.resolve("manifest.json")
            if (!manifest.isFile) {
                throw GradleException(
                    "Device-control assets are missing: ${manifest.absolutePath}. " +
                        "Stage the Linux tar.gz, the Windows zip and manifest.json from dist/device-agent " +
                        "(docs/features/device-control.md, Android installer sharing).",
                )
            }
            @Suppress("UNCHECKED_CAST")
            val root = groovy.json.JsonSlurper().parse(manifest) as Map<String, Any?>

            @Suppress("UNCHECKED_CAST")
            val artifacts = root["artifacts"] as? List<Map<String, Any?>> ?: emptyList()
            val problems = mutableListOf<String>()
            val summary = StringBuilder()
            for (artifact in artifacts) {
                val name = artifact["filename"] as? String ?: continue
                val stored = (artifact["asset"] as? String)?.takeIf { it.isNotBlank() } ?: name
                if (stored.contains('/') || stored.contains('\\')) {
                    problems += "$name: asset name '$stored' must be a plain file name"
                    continue
                }
                val file = dir.resolve(stored)
                if (!file.isFile) {
                    problems += "missing $stored"
                    continue
                }
                val size = (artifact["size"] as? Number)?.toLong()
                if (size != null && file.length() != size) {
                    problems += "$stored: size ${file.length()} != catalog $size"
                }
                val expected = artifact["sha256"] as? String
                val md = MessageDigest.getInstance("SHA-256")
                file.inputStream().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        md.update(buffer, 0, read)
                    }
                }
                val actual = md.digest().joinToString("") { "%02x".format(it) }
                if (expected != null && actual != expected) {
                    problems += "$stored: sha256 $actual != catalog $expected"
                }
                summary.appendLine("$stored ${file.length()} $actual")
            }
            for (os in listOf("linux", "windows")) {
                if (artifacts.none { it["os"] == os && it["primary"] == true }) {
                    problems += "no primary $os package in manifest.json"
                }
            }
            if (problems.isNotEmpty()) {
                throw GradleException("Device-control assets are out of sync: ${problems.joinToString("; ")}")
            }
            val out = marker.get().asFile
            out.parentFile.mkdirs()
            out.writeText(summary.toString())
        }
    }

tasks.named("preBuild") {
    dependsOn(verifyDeviceControlAssets)
}

dependencies {
    implementation(project(":composeApp"))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.foundation.android)
    implementation(libs.compose.material3)
    implementation(libs.koin.android)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.filekit.core)
    implementation(libs.filekit.compose)
    implementation(libs.tts)
    implementation(libs.tts.compose)
    implementation(libs.compose.components.uiToolingPreview)
    debugImplementation(libs.compose.ui.tooling)
    "playStoreImplementation"(libs.play.review)
    // Device control agent/controller unit tests: plain JVM tests against the Android classes
    // (no device, no emulator, loopback/mock network only).
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlin:kotlin-test-junit:${libs.versions.kotlin.get()}")
    testImplementation(libs.kotlinx.serialization.json)
}

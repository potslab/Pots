import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

// Headless Pots Device Agent: the JVM agent sources are the SAME files the desktop app uses
// (composeApp/desktopMain + jvmShared + the protocol models in commonMain), compiled into a tiny
// standalone distribution with a bundled jlink runtime. Nothing here depends on Compose, Ktor,
// SQLDelight or the rest of the app, so the shipped agent only needs a JRE image we ship with it.

plugins {
    alias(libs.plugins.kotlinJvm)
    alias(libs.plugins.kotlinSerialization)
}

// Single version source for the distribution name and `--version`: read from the Kotlin source.
val agentVersion: String =
    file("../composeApp/src/desktopMain/kotlin/com/pusios/pots/devicecontrol/DeviceAgentRuntime.kt")
        .takeIf { it.isFile }
        ?.readLines()
        ?.firstOrNull { it.contains("const val PACKAGE_VERSION =") }
        ?.substringAfter("PACKAGE_VERSION =")
        ?.trim()
        ?.trim('"')
        ?.takeIf { it.isNotEmpty() }
        ?: error("PACKAGE_VERSION not found in DeviceAgentRuntime.kt")

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_21)
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
}

sourceSets {
    main {
        kotlin {
            // The agent sources live in the app tree: share them by path instead of copying, so
            // the app's desktop agent and the standalone dist cannot drift apart.
            srcDir("../composeApp/src/commonMain/kotlin/com/pusios/pots/devicecontrol")
            srcDir("../composeApp/src/desktopMain/kotlin/com/pusios/pots/devicecontrol")
            srcDir("../composeApp/src/jvmShared/kotlin/com/pusios/pots/devicecontrol")
            include("**/*.kt", "*.kt")
            exclude(
                // Controller-side and app-only files compiled by :composeApp instead.
                "DeviceControlBridge.kt",
                "DeviceControlTools.kt",
                "DeviceControlManager.kt",
                "DeviceControlSettingsState.kt",
                "DeviceToolPolicy.kt",
                "DesktopDeviceControlManager.kt",
                "DeviceDiscovery.kt",
                "DeviceControlBridge.jvm.kt",
                "DevicePackageServer.kt",
                "DeviceArtifactStore.kt",
                "DeviceProvisionedPackage.kt",
                "PinnedMtlsTransport.kt",
            )
        }
    }
    test {
        kotlin.srcDir("src/test/kotlin")
    }
}

dependencies {
    implementation(libs.kotlinx.serialization.json)
    // X.509 certificate issuance (the agent's self-signed server certificate).
    implementation(libs.bouncycastle.provider)
    implementation(libs.bouncycastle.pkix)
    testImplementation(kotlin("test-junit"))
    testImplementation("junit:junit:4.13.2")
}

tasks.jar {
    archiveBaseName.set("pots-device-agent")
    archiveVersion.set(agentVersion)
    manifest {
        attributes(
            "Main-Class" to "com.pusios.pots.devicecontrol.DeviceAgentMain",
            "Implementation-Title" to "Pots Device Agent",
            "Implementation-Version" to agentVersion,
        )
    }
}

/** Runtime classpath copied next to the agent jar (stdlib + serialization + BouncyCastle). */
val agentLibDir = layout.buildDirectory.dir("agent-lib")

val copyAgentLibs by tasks.registering(Sync::class) {
    group = "device agent"
    description = "Collects the agent jar and its runtime dependencies for the distribution."
    from(tasks.jar)
    from(configurations.runtimeClasspath)
    into(agentLibDir)
}

/** jlink image with exactly the modules the agent uses (no full JDK, no Java on the target). */
val jlinkRuntimeDir = layout.buildDirectory.dir("agent-runtime")

val jlinkRuntime by tasks.registering {
    group = "device agent"
    description = "Builds a minimal JRE image for the agent (java.base, logging, httpserver, EC crypto)."
    outputs.dir(jlinkRuntimeDir)
    doLast {
        val output = jlinkRuntimeDir.get().asFile
        if (output.exists()) output.deleteRecursively()
        val launcher = javaToolchains.launcherFor { languageVersion.set(JavaLanguageVersion.of(21)) }.get()
        val jlink =
            launcher.metadata.installationPath
                .file("bin/jlink")
                .asFile
        val exec =
            providers.exec {
                executable = jlink.absolutePath
                args(
                    "--add-modules",
                    "java.base,java.logging,jdk.httpserver,jdk.crypto.ec",
                    "--strip-debug",
                    "--no-header-files",
                    "--no-man-pages",
                    "--compress",
                    "zip-6",
                    "--output",
                    output.absolutePath,
                )
            }
        if (exec.result.get().exitValue != 0) error("jlink failed: ${exec.standardOutput.asText.get()}")
    }
}

/** The unpacked distribution layout: bin/ lib/ runtime/ packaging files. */
val agentLayoutDir = layout.buildDirectory.dir("agent-layout/pots-device-agent")

val stageAgentLayout by tasks.registering(Sync::class) {
    group = "device agent"
    description = "Assembles the unpacked Linux agent layout with a bundled runtime."
    dependsOn(copyAgentLibs, jlinkRuntime)
    // jlink writes read-only files (runtime/legal/*): start from a clean directory so a re-stage
    // never tries to overwrite a 0444 file in place.
    doFirst { agentLayoutDir.get().asFile.deleteRecursively() }
    from("packaging/linux/launcher.sh") {
        into("bin")
        rename { "pots-device-agent" }
        filePermissions { unix("rwxr-xr-x") }
    }
    from("packaging/linux/install.sh") {
        into(".")
        filePermissions { unix("rwxr-xr-x") }
    }
    from("packaging/linux/uninstall.sh") {
        into(".")
        filePermissions { unix("rwxr-xr-x") }
    }
    from("packaging/linux/pots-device-agent.service") { into("systemd") }
    from("packaging/linux/pots-device-agent.user.service") { into("systemd") }
    from("packaging/README.txt") { into(".") }
    from(licenseFile()) { into(".") }
    from(agentLibDir) { into("lib") }
    from(jlinkRuntimeDir) { into("runtime") }
    into(agentLayoutDir)
}

fun licenseFile(): File = rootProject.file("LICENSE.txt")

/** Distribution directory: tar.gz, .deb and the catalog manifest for the artifact store. */
val agentDistDir = layout.buildDirectory.dir("agent-dist")

/** Layout-relative paths that must keep their exec bit after the tar.gz is extracted. */
fun isExecutableAgentEntry(relativePath: String): Boolean =
    relativePath == "bin/pots-device-agent" ||
        relativePath == "install.sh" ||
        relativePath == "uninstall.sh" ||
        relativePath.startsWith("runtime/bin/") ||
        relativePath == "runtime/lib/jspawnhelper" ||
        relativePath == "runtime/lib/jexec"

val agentTarGz by tasks.registering(Tar::class) {
    group = "device agent"
    description = "Self-contained Linux tar.gz with the bundled runtime."
    dependsOn(stageAgentLayout)
    compression = Compression.GZIP
    archiveFileName.set("pots-device-agent-$agentVersion-linux-amd64.tar.gz")
    destinationDirectory.set(agentDistDir)
    from(agentLayoutDir) {
        into("pots-device-agent")
        // Without an explicit mode Gradle writes every tar entry as 0644, so the documented
        // `./install.sh` and `./bin/pots-device-agent` failed with Permission denied after a
        // plain extraction. Directories keep the default 0755.
        eachFile {
            if (isExecutableAgentEntry(path.removePrefix("pots-device-agent/"))) {
                permissions { unix("rwxr-xr-x") }
            }
        }
    }
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
}

val agentDeb by tasks.registering(Exec::class) {
    group = "device agent"
    description = "Debian package with /opt/pots-device-agent and a systemd unit."
    dependsOn(stageAgentLayout)
    val layoutPath = agentLayoutDir.get().asFile.absolutePath
    val outputPath =
        agentDistDir
            .get()
            .asFile
            .resolve("pots-device-agent-$agentVersion-linux-amd64.deb")
            .absolutePath
    val script = file("packaging/linux/make-deb.sh").absolutePath
    workingDir = agentLayoutDir.get().asFile
    commandLine(
        "bash",
        script,
        "--layout",
        layoutPath,
        "--output",
        outputPath,
        "--version",
        agentVersion,
        "--arch",
        "amd64",
    )
    onlyIf { File("/usr/bin/ar").exists() || File("/bin/ar").exists() }
}

val assembleAgentDistribution by tasks.registering {
    group = "device agent"
    description = "Builds every locally buildable agent artifact (tar.gz + deb)."
    dependsOn(agentTarGz, agentDeb)
}

val winJdkProp = providers.gradleProperty("winJdk").orElse(providers.environmentVariable("POTS_AGENT_WIN_JDK"))
val isWindowsHost =
    System
        .getProperty("os.name")
        .orEmpty()
        .lowercase()
        .contains("win")

/**
 * Self-contained Windows zip: the agent jars + a Windows jlink runtime (`java.exe`/`javaw.exe`)
 * + the PowerShell installer. On Linux it cross-links from a Windows JDK's `jmods` passed as
 * `-PwinJdk=/path/to/extracted-windows-jdk`; on a Windows host the local JDK is enough.
 */
val agentWindowsZip by tasks.registering {
    group = "device agent"
    description = "Assembles the Windows package (bundled Windows runtime + install.ps1)."
    dependsOn(copyAgentLibs)
    outputs.file(agentDistDir.map { it.file("pots-device-agent-$agentVersion-windows-amd64.zip") })
    onlyIf { winJdkProp.isPresent || isWindowsHost }
    doLast {
        val staging =
            layout.buildDirectory
                .dir("agent-layout-windows/pots-device-agent")
                .get()
                .asFile
        staging.deleteRecursively()
        staging.mkdirs()
        val jmodsDir =
            if (winJdkProp.isPresent) {
                File(winJdkProp.get(), "jmods")
            } else {
                javaToolchains
                    .launcherFor { languageVersion.set(JavaLanguageVersion.of(21)) }
                    .get()
                    .metadata.installationPath
                    .file("jmods")
                    .asFile
            }
        require(File(jmodsDir, "java.base.jmod").isFile) { "Windows jmods not found at $jmodsDir" }
        val jlink =
            javaToolchains
                .launcherFor { languageVersion.set(JavaLanguageVersion.of(21)) }
                .get()
                .metadata.installationPath
                .file("bin/jlink")
                .asFile
        val runtimeOut = File(staging, "runtime")
        val exec =
            providers.exec {
                executable = jlink.absolutePath
                args(
                    "--module-path",
                    jmodsDir.absolutePath,
                    "--add-modules",
                    "java.base,java.logging,jdk.httpserver,jdk.crypto.ec",
                    "--strip-debug",
                    "--no-header-files",
                    "--no-man-pages",
                    "--compress",
                    "zip-6",
                    "--output",
                    runtimeOut.absolutePath,
                )
            }
        if (exec.result.get().exitValue != 0) error("jlink (windows) failed: ${exec.standardOutput.asText.get()}")
        require(File(runtimeOut, "bin/java.exe").isFile) { "Windows runtime has no java.exe" }
        val libDir: File = agentLibDir.get().asFile
        libDir.copyRecursively(File(staging, "lib"), overwrite = true)
        val binDir = File(staging, "bin").apply { mkdirs() }
        file("packaging/windows/pots-device-agent.cmd").copyTo(File(binDir, "pots-device-agent.cmd"), overwrite = true)
        file("packaging/windows/install.ps1").copyTo(File(staging, "install.ps1"), overwrite = true)
        file("packaging/windows/uninstall.ps1").copyTo(File(staging, "uninstall.ps1"), overwrite = true)
        file("packaging/README.txt").copyTo(File(staging, "README.txt"), overwrite = true)
        if (licenseFile().isFile) licenseFile().copyTo(File(staging, "LICENSE.txt"), overwrite = true)
        val target = agentDistDir.get().asFile.resolve("pots-device-agent-$agentVersion-windows-amd64.zip")
        target.parentFile.mkdirs()
        ZipOutputStream(target.outputStream().buffered()).use { zip ->
            val base = staging.toPath()
            staging.walkTopDown().filter { it.isFile }.forEach { entry ->
                val name = "pots-device-agent/" + base.relativize(entry.toPath()).toString().replace(File.separatorChar, '/')
                val zipEntry = ZipEntry(name)
                zip.putNextEntry(zipEntry)
                entry.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
        println("built $target (${target.length()} bytes)")
    }
}

tasks.named("assembleAgentDistribution") {
    dependsOn(agentWindowsZip)
}

// Writes a signed provisioning block for manual smoke tests of the distribution (test classpath).
tasks.register<JavaExec>("writeTestProvisioning") {
    group = "device agent"
    description = "Writes a fresh provisioning.json for a local smoke test (not shipped)."
    dependsOn(tasks.named("testClasses"))
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("com.pusios.pots.devicecontrol.DeviceAgentProvisioningTool")
    val out =
        providers.gradleProperty("out").getOrElse(
            layout.buildDirectory
                .file("smoke-provisioning.json")
                .get()
                .asFile.absolutePath,
        )
    args(out)
}

tasks.test {
    // The launcher smoke test runs the staged distribution (bundled runtime) when it exists;
    // the archive test inspects the real tar.gz that packaging ships.
    dependsOn(stageAgentLayout, agentTarGz)
    systemProperty(
        "pots.agent.launcher",
        agentLayoutDir
            .get()
            .asFile
            .resolve("bin/pots-device-agent")
            .absolutePath,
    )
    systemProperty("pots.agent.version", agentVersion)
    systemProperty(
        "pots.agent.targz",
        agentDistDir
            .get()
            .asFile
            .resolve("pots-device-agent-$agentVersion-linux-amd64.tar.gz")
            .absolutePath,
    )
}

package com.pusios.pots.devicecontrol

import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The standalone agent module: CLI provisioning, the staged distribution launcher and a real
 * loopback run of the packaged agent with its bundled runtime (no system Java involved).
 */
class DeviceAgentCliTest {
    private val now = 1_800_000_000L
    private val controller = ControllerIdentity.create()

    private fun writeProvisioning(
        controller: ControllerIdentity,
        file: File,
        issuedAt: Long = now,
    ): DeviceProvisioning {
        val provisioning = controller.issueProvisioning(nowSeconds = issuedAt, ttlSeconds = 300)
        file.writeText(DeviceControlJson.json.encodeToString(DeviceProvisioning.serializer(), provisioning))
        return provisioning
    }

    @Test
    fun `cli arguments accept a provisioning file and report the packaged version`() {
        val parsed =
            DeviceAgentMain.parseArgs(
                arrayOf("--data-dir", "/tmp/x", "--provisioning", "/tmp/p.json", "--no-mdns", "--version"),
            )
        assertEquals("/tmp/p.json", parsed["provisioning"])
        assertEquals("true", parsed["no-mdns"])
        assertEquals("true", parsed["version"])
    }

    @Test
    fun `importProvisioning installs the block once and keeps an enrolled identity`() {
        val dataDir = Files.createTempDirectory("pot-agent-import").toFile()
        try {
            val source = File(dataDir, "incoming.json")
            writeProvisioning(controller, source)
            assertTrue(DeviceAgentRuntime.importProvisioning(dataDir, source))
            val installed = File(dataDir, DeviceAgentRuntime.PROVISIONING_FILE)
            assertTrue(installed.isFile)

            val runtime =
                DeviceAgentRuntime(
                    dataDir = dataDir,
                    host = "127.0.0.1",
                    port = 0,
                    clock = { now },
                    name = "devbox",
                    privilege = PrivilegeLevel.User,
                    enableMdns = false,
                )
            runtime.start()
            runtime.stop()
            assertTrue(File(dataDir, DeviceAgentRuntime.AGENT_IDENTITY_FILE).isFile)

            val other = File(dataDir, "other.json")
            writeProvisioning(ControllerIdentity.create(), other)
            assertFalse(DeviceAgentRuntime.importProvisioning(dataDir, other), "an enrolled agent must ignore a new block")
            val after = installed.readText()
            assertTrue(after.contains(controller.controllerId), "the stored provisioning stays the enrolled one")
        } finally {
            dataDir.deleteRecursively()
        }
    }

    @Test
    fun `importProvisioning rejects a missing or malformed block`() {
        val dataDir = Files.createTempDirectory("pot-agent-import-bad").toFile()
        try {
            assertFailsWith<ProvisioningRejected> {
                DeviceAgentRuntime.importProvisioning(dataDir, File(dataDir, "missing.json"))
            }
            val broken = File(dataDir, "broken.json").apply { writeText("{not json") }
            assertFailsWith<ProvisioningRejected> { DeviceAgentRuntime.importProvisioning(dataDir, broken) }
        } finally {
            dataDir.deleteRecursively()
        }
    }

    @Test
    fun `the staged distribution launcher runs with the bundled runtime`() {
        val launcher = File(System.getProperty("pots.agent.launcher").orEmpty())
        assertTrue(launcher.isFile, "staged launcher must exist: $launcher")
        assertTrue(File(launcher.parentFile.parentFile, "runtime/bin/java").canExecute(), "bundled jlink runtime missing")
        val process =
            ProcessBuilder(launcher.absolutePath, "--version")
                .redirectErrorStream(true)
                .start()
        val output = process.inputStream.bufferedReader().readText()
        assertTrue(process.waitFor(30, TimeUnit.SECONDS))
        assertEquals(0, process.exitValue(), output)
        val expected = System.getProperty("pots.agent.version")
        assertTrue(output.contains("pots-device-agent $expected"), output)
        assertTrue(output.contains("protocol ${DeviceControlProtocol.VERSION}"), output)
    }

    @Test
    fun `the shipped linux tar gz carries exec bits and its install script runs after plain extraction`() {
        val archive = File(System.getProperty("pots.agent.targz").orEmpty())
        assertTrue(archive.isFile, "tar.gz must be built for this test: $archive")
        val modes = tarEntryModes(archive)
        val executables =
            listOf(
                "install.sh",
                "uninstall.sh",
                "bin/pots-device-agent",
                "runtime/bin/java",
                "runtime/lib/jspawnhelper",
            )
        for (name in executables) {
            val mode = modes["pots-device-agent/$name"]
            assertNotNull(mode, "missing archive entry: $name")
            assertTrue(mode and 0b001_001_001 != 0, "entry $name has no exec bit (mode ${mode.toString(8)})")
        }
        assertEquals(0b110_100_100, modes["pots-device-agent/README.txt"], "README.txt should stay 0644")
        assertTrue(
            modes.values.count { it and 0b001_001_001 != 0 } >= executables.size,
            "archive has no executable entries at all",
        )
        if (System.getProperty("os.name").orEmpty().lowercase().contains("win")) return
        // Reproduces the round-1 defect: a plain extraction must yield a runnable ./install.sh
        // (ProcessBuilder fails with Permission denied when the entry lost its exec bit).
        val dir = Files.createTempDirectory("pot-agent-tar").toFile()
        try {
            val extract = ProcessBuilder("tar", "xzf", archive.absolutePath, "-C", dir.absolutePath).redirectErrorStream(true).start()
            val extractOut = extract.inputStream.bufferedReader().readText()
            assertTrue(extract.waitFor(60, TimeUnit.SECONDS) && extract.exitValue() == 0, "tar xzf failed: $extractOut")
            val installer = File(dir, "pots-device-agent/install.sh")
            assertTrue(installer.canExecute(), "extracted install.sh is not executable")
            val help = ProcessBuilder(installer.absolutePath, "--help").redirectErrorStream(true).start()
            val helpOut = help.inputStream.bufferedReader().readText()
            assertTrue(help.waitFor(30, TimeUnit.SECONDS), "install.sh --help did not finish")
            assertEquals(0, help.exitValue(), helpOut)
            assertTrue(helpOut.contains("Usage:"), helpOut)
        } finally {
            dir.deleteRecursively()
        }
    }

    /** Reads every tar entry's mode straight from the ustar header (no external tar needed). */
    private fun tarEntryModes(archive: File): Map<String, Int> {
        val modes = mutableMapOf<String, Int>()
        GZIPInputStream(archive.inputStream().buffered()).use { input ->
            val header = ByteArray(512)
            while (readFully(input, header)) {
                if (header.all { it == 0.toByte() }) break
                val name = String(header, 0, 100, Charsets.UTF_8).substringBefore('\u0000')
                // Gradle sets the file-type bits too (0100644); keep the permission bits only.
                val mode = String(header, 100, 8, Charsets.UTF_8).trim('\u0000', ' ').toInt(8) and 0x1ff
                val size = String(header, 124, 12, Charsets.UTF_8).trim('\u0000', ' ').toInt(8)
                if (name.isNotEmpty()) modes[name] = mode
                var padding = ((size + 511) / 512).toLong() * 512
                while (padding > 0) {
                    val skipped = input.skip(padding)
                    if (skipped > 0) {
                        padding -= skipped
                    } else if (input.read() < 0) {
                        break
                    } else {
                        padding -= 1
                    }
                }
            }
        }
        return modes
    }

    private fun readFully(input: InputStream, buffer: ByteArray): Boolean {
        var offset = 0
        while (offset < buffer.size) {
            val read = input.read(buffer, offset, buffer.size - offset)
            if (read < 0) return false
            offset += read
        }
        return true
    }

    @Test
    fun `the packaged agent enrols from the provisioning file and serves mTLS over loopback`() {
        val launcher = File(System.getProperty("pots.agent.launcher").orEmpty())
        assertTrue(launcher.isFile, "staged launcher must exist: $launcher")
        val workDir = Files.createTempDirectory("pot-agent-dist").toFile()
        var started: Process? = null
        try {
            val provisioningFile = File(workDir, "provisioning.json")
            writeProvisioning(controller, provisioningFile, issuedAt = System.currentTimeMillis() / 1000)
            val dataDir = File(workDir, "data")
            val builder =
                ProcessBuilder(
                    launcher.absolutePath,
                    "--data-dir",
                    dataDir.absolutePath,
                    "--provisioning",
                    provisioningFile.absolutePath,
                    "--host",
                    "127.0.0.1",
                    "--port",
                    "0",
                    "--name",
                    "distbox",
                    "--no-mdns",
                )
            builder.redirectErrorStream(true)
            val process = builder.start()
            started = process
            val reader = process.inputStream.bufferedReader()
            val listening = reader.readLine()
            assertNotNull(listening, "agent printed nothing")
            val match = Regex("""listening on https://127\.0\.0\.1:(\d+)/mcp""").find(listening)
            assertTrue(match != null, "unexpected agent banner: $listening")
            val port = match.groupValues[1].toInt()

            // Enrolled identity exists and its certificate fingerprint is what the controller pins.
            val enrolled = AgentIdentityStore(File(dataDir, DeviceAgentRuntime.AGENT_IDENTITY_FILE)).load()
            assertNotNull(enrolled, "agent must store its identity on first start")
            val expectedFingerprint = enrolled.identity.fingerprint

            val response = discover(port, expectedFingerprint)
            assertEquals(200, response.first)
            val body = response.second
            assertTrue(body.contains(DeviceControlProtocol.META_DEVICE), body)
            assertTrue(body.contains(controller.controllerId), body)
            assertTrue(body.contains(enrolled.identity.deviceId), body)

            val tool = mcp(port, expectedFingerprint, "tools/call", "device_info", """"name":"device_info","arguments":{}""")
            assertEquals(200, tool.first, tool.second)
            assertTrue(tool.second.contains("\"resultType\":\"complete\""), tool.second)
            assertTrue(tool.second.contains(enrolled.identity.deviceId), tool.second)
            val audit = File(dataDir, DeviceAgentRuntime.AUDIT_FILE)
            assertTrue(audit.isFile, "audit log must be written by tool calls")
            assertTrue(audit.readText().contains("device_info"), audit.readText())
            process.destroy()
            assertTrue(process.waitFor(30, TimeUnit.SECONDS), "agent process did not stop")
        } finally {
            // A failed assertion must not leave an agent process running in the background.
            started?.destroy()
            started?.waitFor(5, TimeUnit.SECONDS)
            workDir.deleteRecursively()
        }
    }

    private fun discover(
        port: Int,
        expectedFingerprint: String,
    ): Pair<Int, String> = mcp(port, expectedFingerprint, "server/discover", null, "")

    private fun mcp(
        port: Int,
        expectedFingerprint: String,
        method: String,
        toolName: String?,
        paramsExtra: String,
    ): Pair<Int, String> {
        val pinning =
            object : X509TrustManager {
                override fun checkClientTrusted(
                    chain: Array<X509Certificate>,
                    authType: String,
                ) = Unit

                override fun checkServerTrusted(
                    chain: Array<X509Certificate>,
                    authType: String,
                ) {
                    val actual = DeviceCrypto.sha256Hex(chain[0].encoded)
                    if (actual != expectedFingerprint) throw CertificateException("pin mismatch: $actual")
                }

                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            }
        val sslContext =
            DeviceCrypto.sslContext(controller.clientKeyStore(), ControllerIdentity.KEY_PASSWORD) { pinning }
        val connection =
            URL("https://127.0.0.1:$port/mcp").openConnection() as HttpsURLConnection
        connection.sslSocketFactory = sslContext.socketFactory
        connection.hostnameVerifier = javax.net.ssl.HostnameVerifier { _, _ -> true }
        connection.requestMethod = "POST"
        connection.connectTimeout = 5_000
        connection.readTimeout = 10_000
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "application/json")
        connection.setRequestProperty("Accept", "application/json, text/event-stream")
        connection.setRequestProperty("MCP-Protocol-Version", DeviceControlProtocol.VERSION)
        connection.setRequestProperty("Mcp-Method", method)
        if (toolName != null) connection.setRequestProperty("Mcp-Name", toolName)
        val extra = if (paramsExtra.isNotEmpty()) "$paramsExtra," else ""
        val body =
            """{"jsonrpc":"2.0","id":1,"method":"$method","params":{$extra"_meta":{""" +
                """"io.modelcontextprotocol/protocolVersion":"${DeviceControlProtocol.VERSION}",""" +
                """"io.modelcontextprotocol/clientCapabilities":{},""" +
                """"io.modelcontextprotocol/clientInfo":{"name":"pots-test","version":"1.0"}}}}"""
        connection.outputStream.use { it.write(body.encodeToByteArray()) }
        val status = connection.responseCode
        val text =
            (if (status in 200..299) connection.inputStream else connection.errorStream)
                ?.use { it.readBytes() }
                ?.decodeToString()
                .orEmpty()
        connection.disconnect()
        return status to text
    }
}

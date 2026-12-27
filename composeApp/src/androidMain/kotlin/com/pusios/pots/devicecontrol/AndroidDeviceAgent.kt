package com.pusios.pots.devicecontrol

import android.content.Context
import android.content.Intent
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.security.KeyStore
import java.util.concurrent.atomic.AtomicReference
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Snapshot of the Android agent's state for settings UI and diagnostics. */
data class DeviceAgentStatus(
    val enrolled: Boolean,
    val enabled: Boolean,
    val running: Boolean,
    val deviceName: String?,
    val controllerId: String?,
    val fingerprint: String?,
    val port: Int?,
    val privilege: String?,
    val lastError: String?,
)

/**
 * Wraps the agent's private key with an Android Keystore AES-GCM key before it is written to
 * `agent-identity.json`. The wrapping key never leaves the Keystore, so copying the app's files
 * off a rooted/backed-up device does not hand over the device identity.
 */
class AndroidKeystoreSecretBox(
    private val alias: String = DEFAULT_ALIAS,
) : DeviceSecretBox {
    override fun seal(plaintext: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, wrappingKey())
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plaintext.encodeToByteArray())
        return DeviceSecretEncoding.b64(iv + ciphertext)
    }

    override fun open(sealed: String): String {
        val blob = DeviceSecretEncoding.unb64(sealed)
        require(blob.size > IV_BYTES) { "sealed agent key is truncated" }
        val iv = blob.copyOfRange(0, IV_BYTES)
        val ciphertext = blob.copyOfRange(IV_BYTES, blob.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, wrappingKey(), GCMParameterSpec(TAG_BITS, iv))
        return cipher.doFinal(ciphertext).decodeToString()
    }

    private fun wrappingKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (keyStore.getKey(alias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    companion object {
        const val DEFAULT_ALIAS = "pots_device_agent_wrap"
        private const val KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val IV_BYTES = 12
        private const val TAG_BITS = 128
    }
}

/** Root detection and bounded shell execution for `exec` on a rooted Android device. */
object AndroidRoot {
    private val suPaths = listOf(
        "/system/bin/su",
        "/system/xbin/su",
        "/sbin/su",
        "/su/bin/su",
        "/product/bin/su",
    )

    /** Existence check only: running `su` at startup would pop a superuser prompt for the user. */
    fun isAvailable(): Boolean = suPaths.any { path -> runCatching { File(path).canExecute() }.getOrDefault(false) }

    fun runner(): ((String, File?, Long) -> AndroidExecResult)? = if (isAvailable()) ::run else null

    internal fun run(
        command: String,
        cwd: File?,
        timeoutSeconds: Long,
    ): AndroidExecResult {
        val processBuilder = ProcessBuilder("su", "-c", command).redirectErrorStream(true)
        if (cwd != null) processBuilder.directory(cwd)
        val process = processBuilder.start()
        val captured = ByteArray(AndroidDeviceTools.MAX_OUTPUT_BYTES)
        val outcome = AtomicReference<Pair<Int, Boolean>?>(null)
        val reader =
            Thread({
                var total = 0
                try {
                    process.inputStream.use { stream ->
                        total = drain(stream, captured, AndroidDeviceTools.MAX_OUTPUT_BYTES)
                    }
                } catch (_: Exception) {
                    // Process died mid-read: whatever was captured still reports honestly.
                }
                outcome.set(total to (total > AndroidDeviceTools.MAX_OUTPUT_BYTES))
            }, "pots-agent-android-exec").apply {
                isDaemon = true
                start()
            }
        val finished = process.waitFor(timeoutSeconds, java.util.concurrent.TimeUnit.SECONDS)
        if (!finished) process.destroyForcibly()
        reader.join(2_000)
        val exitCode = if (finished) process.exitValue() else -1
        val result = outcome.get()
        val total = result?.first ?: 0
        return AndroidExecResult(
            exitCode = exitCode,
            timedOut = !finished,
            truncated = result?.second ?: true,
            output = captured.copyOf(minOf(total, AndroidDeviceTools.MAX_OUTPUT_BYTES)).decodeToString(),
            captureIncomplete = result == null,
        )
    }

    private fun drain(
        stream: java.io.InputStream,
        target: ByteArray,
        maxBytes: Int,
    ): Int {
        var total = 0
        val buffer = ByteArray(8192)
        while (true) {
            val read = stream.read(buffer)
            if (read < 0) break
            if (total < maxBytes) {
                val copy = minOf(read, maxBytes - total)
                System.arraycopy(buffer, 0, target, total, copy)
            }
            total += read
        }
        return total
    }
}

/**
 * Android side of "Pots Device Agent": per-install enrolment from a provisioning link or JSON
 * file, durable storage of the identity, the enabled flag that survives reboots, and the start /
 * stop of [DeviceAgentService].
 */
object AndroidDeviceAgent {
    const val DATA_DIRECTORY = "device-agent"
    const val SHARED_DIRECTORY = "shared"
    const val AGENT_IDENTITY_FILE = "agent-identity.json"
    const val AUDIT_FILE = "audit.jsonl"

    private const val PREFS = "pots_device_agent"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_LAST_ERROR = "last_error"

    /** Set while [DeviceAgentService] is serving; cleared on stop. */
    private val runtimePort = AtomicReference<Int?>(null)

    fun dataDir(context: Context): File = File(context.filesDir, DATA_DIRECTORY)

    /**
     * The only directory the agent's file tools may touch. Everything else under `filesDir` —
     * the agent identity, the controller identity of this Pots installation
     * (`files/device-control/controller-identity.json`), the ADB host key, the vault — stays out
     * of reach: a controller that manages this device as an agent must never be able to read the
     * keys of the Pots installation it is talking to.
     */
    fun sharedDir(context: Context): File = File(dataDir(context), SHARED_DIRECTORY)

    fun identityStore(
        context: Context,
        secretBox: DeviceSecretBox = AndroidKeystoreSecretBox(),
    ): AgentIdentityStore = AgentIdentityStore(File(dataDir(context), AGENT_IDENTITY_FILE), secretBox)

    fun isEnrolled(context: Context): Boolean = File(dataDir(context), AGENT_IDENTITY_FILE).isFile

    fun enrollment(context: Context): EnrolledAgent? = runCatching { identityStore(context).load() }.getOrNull()

    /**
     * Accepts a provisioning link or raw JSON block (from a QR scan, a `potsdevice://` intent or a
     * file), verifies it, enrols once and enables the agent. Re-enrolling an already enrolled
     * device keeps the stored identity (same `did` and pin) — the provenance anchor is re-checked.
     */
    fun enroll(
        context: Context,
        input: String,
        name: String = defaultDeviceName(),
        nowSeconds: Long = System.currentTimeMillis() / 1000,
        rootAvailable: Boolean = AndroidRoot.isAvailable(),
    ): EnrolledAgent {
        val provisioning = DeviceProvisioningLink.parse(input)
        val enrolled =
            DeviceAgentProvisioning.enroll(
                store = identityStore(context),
                provisioning = provisioning,
                os = DeviceOs.Android,
                name = name,
                privilege = if (rootAvailable) PrivilegeLevel.Root else PrivilegeLevel.User,
                nowSeconds = nowSeconds,
            )
        setEnabled(context, true)
        recordError(context, null)
        return EnrolledAgent(enrolled.identity, enrolled.announcement, enrolled.provisioning)
    }

    /** Forgets the device identity and trust anchor: the device must be re-provisioned. */
    fun forget(context: Context) {
        stop(context)
        File(dataDir(context), AGENT_IDENTITY_FILE).delete()
        setEnabled(context, false)
    }

    fun isEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_ENABLED, false)

    fun setEnabled(
        context: Context,
        enabled: Boolean,
    ) {
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).commit()
    }

    fun lastError(context: Context): String? = prefs(context).getString(KEY_LAST_ERROR, null)

    fun recordError(
        context: Context,
        message: String?,
    ) {
        val edit = prefs(context).edit()
        if (message == null) edit.remove(KEY_LAST_ERROR) else edit.putString(KEY_LAST_ERROR, message)
        edit.commit()
    }

    fun defaultDeviceName(): String {
        val manufacturer = Build.MANUFACTURER.orEmpty().trim()
        val model = Build.MODEL.orEmpty().trim()
        return when {
            model.isEmpty() -> "Android"
            manufacturer.isEmpty() || model.startsWith(manufacturer, ignoreCase = true) -> model
            else -> "$manufacturer $model"
        }
    }

    fun start(context: Context) {
        if (!isEnrolled(context)) {
            recordError(context, "This device is not provisioned yet: scan or open the provisioning link from Pots first.")
            return
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            // TLS 1.3 server sockets land in Android 10; an agent that cannot speak the pinned
            // TLS 1.3 contract must not pretend to serve.
            recordError(context, "Pots Device Agent needs Android 10 or newer for TLS 1.3.")
            return
        }
        context.startForegroundService(Intent(context, DeviceAgentService::class.java))
    }

    fun stop(context: Context) {
        context.stopService(Intent(context, DeviceAgentService::class.java))
    }

    fun status(context: Context): DeviceAgentStatus {
        val enrolled = enrollment(context)
        return DeviceAgentStatus(
            enrolled = enrolled != null,
            enabled = isEnabled(context),
            running = runtimePort.get() != null,
            deviceName = enrolled?.name,
            controllerId = enrolled?.provisioning?.controllerId,
            fingerprint = enrolled?.identity?.fingerprint,
            port = runtimePort.get(),
            privilege = enrolled?.privilege,
            lastError = lastError(context),
        )
    }

    internal fun markRunning(port: Int?) {
        runtimePort.set(port)
    }

    /** Facts about this device for `device_info`; isolated for host tests. */
    fun facts(): AndroidDeviceFacts {
        val rootAvailable = AndroidRoot.isAvailable()
        return AndroidDeviceFacts(
            osRelease = Build.VERSION.RELEASE.orEmpty(),
            sdkInt = Build.VERSION.SDK_INT,
            manufacturer = Build.MANUFACTURER.orEmpty(),
            model = Build.MODEL.orEmpty(),
            arch = System.getProperty("os.arch").orEmpty().ifEmpty { Build.SUPPORTED_ABIS.firstOrNull().orEmpty() },
            hostname = AndroidDeviceTools.hostnameOf(defaultDeviceName()),
            rootAvailable = rootAvailable,
        )
    }

    /** The storage and OS hooks the Android tool set runs against. */
    fun access(context: Context): AndroidAgentAccess {
        val shared = sharedDir(context).apply { mkdirs() }
        val application = context.applicationContext ?: context
        AndroidAppFocus.ensureRegistered(application)
        return AndroidAgentAccess(
            fileRoots = listOf(shared),
            execute = AndroidRoot.runner(),
            processes = { androidProcesses(context) },
            screenCapture = AndroidDeviceScreenCapture,
            input = AndroidAccessibilityInput,
            apps = AndroidPackageApps(application),
            clipboard = AndroidSystemClipboard(application),
        )
    }

    fun tools(
        context: Context,
        enrolled: EnrolledAgent,
        facts: AndroidDeviceFacts = facts(),
    ): DeviceToolRegistry = AndroidDeviceTools.default(
        deviceId = enrolled.identity.deviceId,
        controllerId = enrolled.provisioning.controllerId,
        facts = facts,
        access = access(context),
    )

    private fun androidProcesses(context: Context): List<AndroidProcessEntry> {
        val ownPid = android.os.Process.myPid().toLong()
        val entries = ArrayList<AndroidProcessEntry>()
        entries += AndroidProcessEntry(ownPid, context.packageName)
        val proc = File("/proc")
        proc.listFiles()?.forEach { dir ->
            val pid = dir.name.toLongOrNull() ?: return@forEach
            if (pid == ownPid) return@forEach
            val cmdline = File(dir, "cmdline")
            val command =
                runCatching { cmdline.readText().trim().trim('\u0000') }.getOrNull().orEmpty()
            if (command.isNotEmpty()) entries += AndroidProcessEntry(pid, command)
        }
        return entries
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

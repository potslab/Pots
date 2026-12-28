package com.pusios.pots.devicecontrol

import fi.iki.elonen.NanoHTTPD
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Payload of one LAN share: the exact size and SHA-256 the signed manifest commits to, plus a
 * fresh stream per download. The file-backed factory hashes the file in chunks and every download
 * opens a new `FileInputStream`, so a 260 MB APK is never held in a `ByteArray` on the phone (the
 * installer packages travel the same way).
 */
class DevicePackagePayload(
    val size: Long,
    val sha256: String,
    private val opener: () -> InputStream,
) {
    fun openStream(): InputStream = opener()

    companion object {
        fun ofBytes(bytes: ByteArray): DevicePackagePayload = DevicePackagePayload(
            size = bytes.size.toLong(),
            sha256 = DeviceCrypto.sha256Hex(bytes),
            opener = { ByteArrayInputStream(bytes) },
        )

        /** Streams the file once for its size/SHA-256; the bytes stay on disk. */
        fun ofFile(file: File): DevicePackagePayload {
            if (!file.isFile) throw DeviceArtifactException("payload ${file.name} is missing")
            val digest = DeviceCrypto.digestFile(file)
            return DevicePackagePayload(digest.size, digest.sha256) { file.inputStream() }
        }

        /** Like [ofFile], but fails when the file drifted from the catalogued size or SHA-256. */
        fun ofFile(
            file: File,
            expectedSize: Long,
            expectedSha256: String,
        ): DevicePackagePayload {
            if (!file.isFile) throw DeviceArtifactException("payload ${file.name} is missing")
            val digest = DeviceCrypto.digestFile(file)
            if (digest.size != expectedSize) {
                throw DeviceArtifactException("payload ${file.name} size mismatch: ${digest.size} != $expectedSize")
            }
            if (digest.sha256 != expectedSha256) {
                throw DeviceArtifactException("payload ${file.name} sha256 mismatch: ${digest.sha256} != $expectedSha256")
            }
            return DevicePackagePayload(digest.size, digest.sha256) { file.inputStream() }
        }
    }
}

/**
 * Hands a provisioned installer to the owner's other device over the LAN.
 *
 * A share is a one-time URL: a random token, a short TTL, the signed manifest and the artifact.
 * The manifest is signed by the controller key, so the artifact hash cannot be swapped even
 * though the LAN transport is plain HTTP — integrity comes from the signature, not the channel.
 * The share is revoked after the artifact has been downloaded once, and the URL expires on its
 * own when the owner leaves the "Device control" section.
 *
 * The HTTP carrier is NanoHTTPD rather than `com.sun.net.httpserver` so the same server compiles
 * into the Android build (which has no JDK HTTP server). Artifacts are streamed from their
 * payload: a file-backed payload is read in chunks, never materialised as one `ByteArray`.
 */
class DevicePackageServer(
    private val controller: ControllerIdentity,
    private val clock: () -> Long = { System.currentTimeMillis() / 1000 },
    private val newExecutor: () -> ExecutorService = { Executors.newFixedThreadPool(2) },
) {
    class Share(
        val token: String,
        val manifestUrl: String,
        val artifactUrl: String,
        val filename: String,
        val expiresAt: Long,
    )

    private class ShareState(
        val manifest: DeviceArtifactManifest,
        val payload: DevicePackagePayload,
        val expiresAt: Long,
        val downloaded: AtomicBoolean = AtomicBoolean(false),
    )

    /** Written by [share]/[shareProvisioned] and read by the HTTP pool: must be concurrent. */
    private val shares = ConcurrentHashMap<String, ShareState>()

    /** Streams handed to HTTP responses; closed on [stop] so a dead share cannot leak a file. */
    private val openStreams: MutableSet<InputStream> = ConcurrentHashMap.newKeySet()

    @Volatile
    private var server: NanoHTTPD? = null

    /** Held so [stop] can shut the pool down: NanoHTTPD leaves the runner's threads to us. */
    private var executor: ExecutorService? = null

    @Volatile
    private var activePort: Int = 0

    val boundPort: Int get() = activePort

    fun start(
        host: String = "127.0.0.1",
        port: Int = 0,
    ) {
        check(server == null) { "package server already started" }
        val pool = newExecutor()
        val http =
            object : NanoHTTPD(host, port) {
                override fun serve(session: IHTTPSession): Response = handle(session)
            }
        http.setAsyncRunner(ExecutorAsyncRunner(pool))
        try {
            http.start(NanoHTTPD.SOCKET_READ_TIMEOUT, true)
        } catch (e: IOException) {
            pool.shutdownNow()
            throw e
        }
        server = http
        executor = pool
        activePort = http.listeningPort
    }

    fun stop() {
        val http = server
        server = null
        shares.clear()
        openStreams.toList().forEach { stream -> runCatching { stream.close() } }
        openStreams.clear()
        runCatching { http?.stop() }
        executor?.shutdownNow()
        executor = null
        activePort = 0
    }

    /** Publishes one artifact; the returned URLs are what the QR code encodes. */
    fun share(
        os: DeviceOs,
        arch: String,
        filename: String,
        artifact: ByteArray,
        advertiseHost: String = "127.0.0.1",
        provisioningTtlSeconds: Long = DeviceControlProtocol.PROVISIONING_TTL_SECONDS,
        shareTtlSeconds: Long = 600L,
        nonce: String = DeviceCrypto.randomHex(16),
    ): Share = sharePayload(
        os = os,
        arch = arch,
        filename = filename,
        payload = DevicePackagePayload.ofBytes(artifact),
        advertiseHost = advertiseHost,
        provisioningTtlSeconds = provisioningTtlSeconds,
        shareTtlSeconds = shareTtlSeconds,
        nonce = nonce,
    )

    /** Publishes a payload that is already built (bytes or a file on disk). */
    fun sharePayload(
        os: DeviceOs,
        arch: String,
        filename: String,
        payload: DevicePackagePayload,
        advertiseHost: String = "127.0.0.1",
        provisioningTtlSeconds: Long = DeviceControlProtocol.PROVISIONING_TTL_SECONDS,
        shareTtlSeconds: Long = 600L,
        nonce: String = DeviceCrypto.randomHex(16),
    ): Share {
        checkNotNull(server) { "package server not started" }
        val now = clock()
        val provisioning = controller.issueProvisioning(nowSeconds = now, ttlSeconds = provisioningTtlSeconds, nonce = nonce)
        return publish(os, arch, filename, provisioning, payload, advertiseHost, now, shareTtlSeconds)
    }

    /**
     * Publishes a package whose bytes embed the provisioning block: [buildPayload] receives the
     * signed provisioning and returns the served payload (a ZIP with `provisioning.json` next to
     * the installer payload, or a file-backed wrapper around it), so the downloaded file carries
     * the same block the signed manifest commits to.
     */
    fun shareProvisioned(
        os: DeviceOs,
        arch: String,
        filename: String,
        advertiseHost: String = "127.0.0.1",
        provisioningTtlSeconds: Long = DeviceControlProtocol.PROVISIONING_TTL_SECONDS,
        shareTtlSeconds: Long = 600L,
        nonce: String = DeviceCrypto.randomHex(16),
        buildPayload: (DeviceProvisioning) -> DevicePackagePayload,
    ): Share {
        checkNotNull(server) { "package server not started" }
        val now = clock()
        val provisioning = controller.issueProvisioning(nowSeconds = now, ttlSeconds = provisioningTtlSeconds, nonce = nonce)
        val payload = buildPayload(provisioning)
        return publish(os, arch, filename, provisioning, payload, advertiseHost, now, shareTtlSeconds)
    }

    /** Publishes an existing file (read in chunks, never loaded whole). */
    fun shareFile(
        os: DeviceOs,
        arch: String,
        filename: String,
        file: File,
        advertiseHost: String = "127.0.0.1",
        provisioningTtlSeconds: Long = DeviceControlProtocol.PROVISIONING_TTL_SECONDS,
        shareTtlSeconds: Long = 600L,
        nonce: String = DeviceCrypto.randomHex(16),
    ): Share = shareProvisioned(
        os = os,
        arch = arch,
        filename = filename,
        advertiseHost = advertiseHost,
        provisioningTtlSeconds = provisioningTtlSeconds,
        shareTtlSeconds = shareTtlSeconds,
        nonce = nonce,
    ) { DevicePackagePayload.ofFile(file) }

    private fun publish(
        os: DeviceOs,
        arch: String,
        filename: String,
        provisioning: DeviceProvisioning,
        payload: DevicePackagePayload,
        advertiseHost: String,
        now: Long,
        shareTtlSeconds: Long,
    ): Share {
        val manifest =
            controller.signManifest(
                DeviceArtifactManifest(
                    os = os.wire,
                    arch = arch,
                    filename = filename,
                    size = payload.size,
                    sha256 = payload.sha256,
                    provisioning = provisioning,
                ),
            )
        val token = DeviceCrypto.randomHex(24)
        shares[token] = ShareState(manifest, payload, expiresAt = now + shareTtlSeconds)
        shares.entries.removeIf { (_, state) -> now > state.expiresAt }
        val base = "http://$advertiseHost:$activePort/p/$token"
        return Share(
            token = token,
            manifestUrl = "$base/manifest.json",
            artifactUrl = "$base/$filename",
            filename = filename,
            expiresAt = now + shareTtlSeconds,
        )
    }

    private fun handle(session: NanoHTTPD.IHTTPSession): NanoHTTPD.Response {
        if (session.method != NanoHTTPD.Method.GET) {
            return text(NanoHTTPD.Response.Status.METHOD_NOT_ALLOWED, "method not allowed")
        }
        return try {
            val parts = session.uri.removePrefix("/p/").split("/", limit = 2)
            val token = parts.firstOrNull().orEmpty()
            val resource = parts.getOrNull(1).orEmpty()
            val state = shares[token]
            if (state == null) {
                text(NanoHTTPD.Response.Status.NOT_FOUND, "not found")
            } else {
                val now = clock()
                if (state.downloaded.get() || now > state.expiresAt) {
                    text(NanoHTTPD.Response.Status.GONE, "share expired")
                } else {
                    when (resource) {
                        "manifest.json" ->
                            NanoHTTPD.newFixedLengthResponse(
                                NanoHTTPD.Response.Status.OK,
                                "application/json",
                                DeviceControlJson.json
                                    .encodeToString(DeviceArtifactManifest.serializer(), state.manifest),
                            ).closing()

                        state.manifest.filename -> artifactResponse(state)

                        else -> text(NanoHTTPD.Response.Status.NOT_FOUND, "not found")
                    }
                }
            }
        } catch (_: Exception) {
            text(NanoHTTPD.Response.Status.INTERNAL_ERROR, "internal error")
        }
    }

    private fun artifactResponse(state: ShareState): NanoHTTPD.Response {
        // One-time means one-time even under two concurrent GETs: only the winner flips the flag
        // and serves the bytes, the loser sees the share as gone.
        if (!state.downloaded.compareAndSet(false, true)) {
            return text(NanoHTTPD.Response.Status.GONE, "share expired")
        }
        val stream = TrackedInputStream(state.payload.openStream(), openStreams)
        openStreams += stream
        return try {
            val response =
                NanoHTTPD.newFixedLengthResponse(
                    NanoHTTPD.Response.Status.OK,
                    "application/octet-stream",
                    stream,
                    state.payload.size,
                )
            response.addHeader("Content-Disposition", "attachment; filename=\"${state.manifest.filename}\"")
            response.closing()
        } catch (e: Exception) {
            openStreams -= stream
            runCatching { stream.close() }
            throw e
        }
    }

    private fun NanoHTTPD.Response.closing(): NanoHTTPD.Response = apply {
        // Every request gets its own connection: with a small fixed pool a keep-alive socket
        // would hold a worker thread for the whole read timeout between requests.
        setKeepAlive(false)
    }

    private fun text(
        status: NanoHTTPD.Response.IStatus,
        body: String,
    ): NanoHTTPD.Response = NanoHTTPD.newFixedLengthResponse(status, "text/plain", body).closing()

    /** Unregisters itself when NanoHTTPD closes the response body after sending. */
    private class TrackedInputStream(
        input: InputStream,
        private val tracked: MutableSet<InputStream>,
    ) : FilterInputStream(input) {
        @Volatile
        private var registered: Boolean = true

        override fun close() {
            if (registered) {
                registered = false
                tracked -= this
            }
            super.close()
        }
    }

    /** Runs each client connection on the shared pool; [closeAll] closes live sockets. */
    private class ExecutorAsyncRunner(
        private val pool: ExecutorService,
    ) : NanoHTTPD.AsyncRunner {
        private val running: MutableList<NanoHTTPD.ClientHandler> = Collections.synchronizedList(mutableListOf())

        override fun closeAll() {
            val live = synchronized(running) { running.toList() }
            live.forEach { handler -> runCatching { handler.close() } }
            running.clear()
        }

        override fun closed(handler: NanoHTTPD.ClientHandler) {
            running.remove(handler)
        }

        override fun exec(handler: NanoHTTPD.ClientHandler) {
            running += handler
            try {
                pool.execute(handler)
            } catch (_: Exception) {
                running.remove(handler)
                runCatching { handler.close() }
            }
        }
    }
}

package com.pusios.pots.devicecontrol

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Hands a provisioned installer to the owner's other device over the LAN.
 *
 * A share is a one-time URL: a random token, a short TTL, the signed manifest and the artifact.
 * The manifest is signed by the controller key, so the artifact hash cannot be swapped even
 * though the LAN transport is plain HTTP — integrity comes from the signature, not the channel.
 * The share is revoked after the artifact has been downloaded once, and the URL expires on its
 * own when the owner leaves the "Device control" section.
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
        val artifact: ByteArray,
        val expiresAt: Long,
        val downloaded: AtomicBoolean = AtomicBoolean(false),
    )

    /** Written by [share] and read by the HTTP pool: must be concurrent, not a plain map. */
    private val shares = ConcurrentHashMap<String, ShareState>()
    private var server: HttpServer? = null
    private var boundAddress: InetSocketAddress? = null

    /** Held so [stop] can shut the pool down: `HttpServer.stop` leaves its executor threads alive. */
    private var executor: ExecutorService? = null

    val boundPort: Int get() = boundAddress?.port ?: 0

    fun start(
        host: String = "127.0.0.1",
        port: Int = 0,
    ) {
        check(server == null) { "package server already started" }
        val http = HttpServer.create(InetSocketAddress(host, port), 0)
        http.createContext("/p/") { exchange -> handle(exchange) }
        val pool = newExecutor()
        http.executor = pool
        http.start()
        server = http
        executor = pool
        boundAddress = http.address
    }

    fun stop() {
        server?.stop(0)
        server = null
        executor?.shutdownNow()
        executor = null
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
    ): Share {
        val activeServer = checkNotNull(server) { "package server not started" }
        val now = clock()
        val provisioning = controller.issueProvisioning(nowSeconds = now, ttlSeconds = provisioningTtlSeconds, nonce = nonce)
        return publish(activeServer, os, arch, filename, provisioning, artifact, advertiseHost, now, shareTtlSeconds)
    }

    /**
     * Publishes a package whose bytes embed the provisioning block: [buildArtifact] receives the
     * signed provisioning and returns the artifact (a ZIP with `provisioning.json` next to the
     * installer payload), so the downloaded file carries the same block the signed manifest
     * commits to.
     */
    fun sharePayload(
        os: DeviceOs,
        arch: String,
        filename: String,
        advertiseHost: String = "127.0.0.1",
        provisioningTtlSeconds: Long = DeviceControlProtocol.PROVISIONING_TTL_SECONDS,
        shareTtlSeconds: Long = 600L,
        nonce: String = DeviceCrypto.randomHex(16),
        buildArtifact: (DeviceProvisioning) -> ByteArray,
    ): Share {
        val activeServer = checkNotNull(server) { "package server not started" }
        val now = clock()
        val provisioning = controller.issueProvisioning(nowSeconds = now, ttlSeconds = provisioningTtlSeconds, nonce = nonce)
        val artifact = buildArtifact(provisioning)
        return publish(activeServer, os, arch, filename, provisioning, artifact, advertiseHost, now, shareTtlSeconds)
    }

    private fun publish(
        activeServer: HttpServer,
        os: DeviceOs,
        arch: String,
        filename: String,
        provisioning: DeviceProvisioning,
        artifact: ByteArray,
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
                    size = artifact.size.toLong(),
                    sha256 = DeviceCrypto.sha256Hex(artifact),
                    provisioning = provisioning,
                ),
            )
        val token = DeviceCrypto.randomHex(24)
        shares[token] = ShareState(manifest, artifact, expiresAt = now + shareTtlSeconds)
        shares.entries.removeIf { (_, state) -> now > state.expiresAt }
        val base = "http://$advertiseHost:${activeServer.address.port}/p/$token"
        return Share(
            token = token,
            manifestUrl = "$base/manifest.json",
            artifactUrl = "$base/$filename",
            filename = filename,
            expiresAt = now + shareTtlSeconds,
        )
    }

    private fun handle(exchange: HttpExchange) {
        try {
            if (exchange.requestMethod != "GET") {
                respond(exchange, 405, "text/plain", "method not allowed".encodeToByteArray())
                return
            }
            val path = exchange.requestURI.path
            val parts = path.removePrefix("/p/").split("/", limit = 2)
            val token = parts.firstOrNull().orEmpty()
            val resource = parts.getOrNull(1).orEmpty()
            val state = shares[token]
            if (state == null) {
                respond(exchange, 404, "text/plain", "not found".encodeToByteArray())
                return
            }
            val now = clock()
            if (state.downloaded.get() || now > state.expiresAt) {
                respond(exchange, 410, "text/plain", "share expired".encodeToByteArray())
                return
            }
            when (resource) {
                "manifest.json" ->
                    respond(
                        exchange,
                        200,
                        "application/json",
                        DeviceControlJson.json.encodeToString(DeviceArtifactManifest.serializer(), state.manifest).encodeToByteArray(),
                    )

                state.manifest.filename -> {
                    // One-time means one-time even under two concurrent GETs: only the winner
                    // flips the flag and serves the bytes, the loser sees the share as gone.
                    if (!state.downloaded.compareAndSet(false, true)) {
                        respond(exchange, 410, "text/plain", "share expired".encodeToByteArray())
                        return
                    }
                    exchange.responseHeaders.add("Content-Disposition", "attachment; filename=\"${state.manifest.filename}\"")
                    respond(exchange, 200, "application/octet-stream", state.artifact)
                }

                else -> respond(exchange, 404, "text/plain", "not found".encodeToByteArray())
            }
        } catch (_: Exception) {
            try {
                respond(exchange, 500, "text/plain", "internal error".encodeToByteArray())
            } catch (_: Exception) {
                // Headers already sent.
            }
        } finally {
            exchange.close()
        }
    }

    private fun respond(
        exchange: HttpExchange,
        status: Int,
        contentType: String,
        bytes: ByteArray,
    ) {
        exchange.responseHeaders.add("Content-Type", contentType)
        exchange.sendResponseHeaders(status, if (bytes.isEmpty()) -1 else bytes.size.toLong())
        if (bytes.isNotEmpty()) exchange.responseBody.use { it.write(bytes) }
    }
}

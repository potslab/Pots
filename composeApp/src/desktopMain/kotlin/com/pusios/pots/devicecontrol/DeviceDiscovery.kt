package com.pusios.pots.devicecontrol

import com.pusios.pots.mcp.McpClient
import com.pusios.pots.mcp.McpToolDefinition
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonObject

/**
 * Finds agents that belong to this Pots installation.
 *
 * Discovery is not "trust the network": every candidate is approached with the controller's mTLS
 * client certificate and its server certificate pinned. An agent provisioned by another Pots
 * installation rejects our client certificate during the TLS handshake, so it never shows up —
 * and an announcement that lies about `cid` or `fp` fails the pin check before a request is sent.
 */
class DeviceDiscovery(
    private val controller: ControllerIdentity,
    private val clock: () -> Long = { System.currentTimeMillis() / 1000 },
) {
    /**
     * Probes one endpoint. Returns the device record only when the TLS handshake succeeded, the
     * agent named this controller id, and the pinned certificate is the announced one.
     */
    suspend fun probe(
        host: String,
        port: Int = DeviceControlProtocol.DEFAULT_PORT,
        expectedFingerprint: String? = null,
        timeoutMillis: Int = 2000,
    ): DeviceRecord? {
        val transport = PinnedMtlsTransport(controller, expectedFingerprint, timeoutMillis)
        val client =
            McpClient(
                url = "https://$host:$port${DeviceControlProtocol.MCP_PATH}",
                headers = emptyMap(),
                transport = transport,
            )
        return try {
            val discover = client.discover()
            val announcementElement = discover.meta?.get(DeviceControlProtocol.META_DEVICE) ?: return null
            val announcement =
                DeviceControlJson.json.decodeFromJsonElement(DeviceAnnouncement.serializer(), announcementElement)
            if (announcement.cid != controller.controllerId) return null
            val seen = transport.seenFingerprint ?: return null
            if (seen != announcement.fp) return null
            if (expectedFingerprint != null && seen != expectedFingerprint) return null
            DeviceRecord(
                host = host,
                port = port,
                deviceId = announcement.did,
                controllerId = announcement.cid,
                fingerprint = seen,
                name = announcement.name,
                os = announcement.os,
                privilege = announcement.privilege,
                agentVersion = announcement.agent,
                lastSeenAt = clock(),
            )
        } catch (_: Exception) {
            null
        } finally {
            client.close()
        }
    }

    /** Probes a list of addresses concurrently (the fallback for networks without multicast). */
    suspend fun scan(
        hosts: List<String>,
        port: Int = DeviceControlProtocol.DEFAULT_PORT,
    ): List<DeviceRecord> = coroutineScope {
        hosts
            .map { host -> async(Dispatchers.IO) { probe(host, port) } }
            .awaitAll()
            .filterNotNull()
    }
}

/** Controller-side connection to one verified device: pinned mTLS + the shared MCP client. */
class DeviceMcpConnector(
    controller: ControllerIdentity,
    device: DeviceRecord,
    timeoutMillis: Int = 10_000,
) {
    private val client =
        McpClient(
            url = "https://${device.host}:${device.port}${DeviceControlProtocol.MCP_PATH}",
            headers = emptyMap(),
            transport = PinnedMtlsTransport(controller, device.fingerprint, timeoutMillis),
        )

    suspend fun connect(): List<McpToolDefinition> {
        client.initialize()
        return client.listTools()
    }

    suspend fun callTool(
        name: String,
        arguments: JsonObject = JsonObject(emptyMap()),
    ): String = client.callTool(name, arguments)

    fun close() {
        client.close()
    }
}

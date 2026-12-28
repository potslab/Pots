package com.pusios.pots.adb

import kotlinx.serialization.Serializable

/**
 * One ADB endpoint the user has added, as persisted in `filesDir/adb/devices.json`.
 *
 * [trusted] records whether this device accepted our key, and it is a security boundary, not a
 * hint: a device that was paired with its six-digit code, or that accepted our key on a successful
 * connect (the owner tapped «Allow» on a TV over legacy `host:port` or the device already knew the
 * key), is trusted and may be driven with changing commands after the per-action confirmation. A
 * device that has never accepted our key — or whose «Trust» switch the owner turned off — is
 * untrusted and the agent may only run read-only commands on it.
 */
@Serializable
data class AdbDevice(
    /** Stable identity of the endpoint, see [adbDeviceId]. */
    val id: String,
    /** What the user calls it; the model name once we have talked to the device. */
    val label: String,
    val host: String,
    val port: Int,
    /** True when the endpoint speaks the wireless-debugging TLS protocol rather than legacy TCP. */
    val tls: Boolean,
    /** True when the device accepted our key — through pairing or a successful connect (see the class doc). */
    val trusted: Boolean,
    /** `ro.product.model` of the device, filled in after the first successful connection. */
    val lastModel: String? = null,
    /** Wall-clock time of the last successful connection, in epoch milliseconds. */
    val lastSeenEpochMs: Long = 0L,
) {
    /** `host:port`, the form the agent tools accept. */
    val endpoint: String get() = "$host:$port"
}

/** The registry id for an endpoint. One device can be reachable on several ports, so both matter. */
fun adbDeviceId(host: String, port: Int): String = "$host:$port"

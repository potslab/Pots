package com.pusios.pots.devicecontrol

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Turns a catalogued package into the personalized file the controller serves over the LAN.
 *
 * Linux and Windows packages are wrapped into a ZIP that carries the freshly signed
 * `provisioning.json` next to the unchanged installer payload and a one-step wrapper script, so
 * the receiver never edits files by hand: running the wrapper installs the agent, drops the
 * provisioning block into its private data directory and starts the autostart service. The ZIP
 * is what the signed [DeviceArtifactManifest] hashes, so swapping the payload or the block breaks
 * the signature.
 *
 * The Android package is the APK itself (a sideloaded APK cannot be re-signed here); the
 * provisioning block travels in the signed manifest and reaches the app through its
 * `potsdevice://provision` deep link, as documented in docs/features/device-control.md.
 */
object DeviceProvisionedPackage {
    const val PROVISIONING_ENTRY = "provisioning.json"
    const val README_ENTRY = "README.txt"
    const val LINUX_WRAPPER = "install-from-package.sh"
    const val WINDOWS_WRAPPER = "install-from-package.ps1"

    /** Name of the file the share serves (and the signed manifest commits to). */
    fun servedFilename(
        record: DeviceArtifactFile,
        version: String,
    ): String {
        val suffix = if (version.isNotBlank()) "-$version" else ""
        return when (record.os) {
            DeviceOs.Android.wire -> record.filename
            else -> "pots-device-agent-${record.os}-${record.arch}$suffix-provisioned.zip"
        }
    }

    /** Builds the served artifact bytes for [record] with [provisioning] embedded (or referenced). */
    fun build(
        record: DeviceArtifactFile,
        payload: ByteArray,
        provisioning: DeviceProvisioning,
        version: String = "",
    ): ByteArray {
        val os = DeviceOs.fromWire(record.os) ?: throw DeviceArtifactException("unsupported artifact OS '${record.os}'")
        // An installable package must not claim another entry's bytes.
        val actual = DeviceCrypto.sha256Hex(payload)
        if (payload.size.toLong() != record.size || actual != record.sha256) {
            throw DeviceArtifactException("payload ${record.filename} does not match its catalog entry")
        }
        return when (os) {
            DeviceOs.Android -> payload

            DeviceOs.Linux -> {
                requireKind(record, setOf("tar.gz"), "Linux")
                bundleZip(record, payload, provisioning, wrapper = linuxWrapper(record.filename))
            }

            DeviceOs.Windows -> {
                requireKind(record, setOf("zip"), "Windows")
                bundleZip(record, payload, provisioning, wrapper = windowsWrapper(record.filename))
            }

            DeviceOs.MacOS -> throw DeviceArtifactException("macOS packages are not supported in 3.26")
        }
    }

    private fun requireKind(
        record: DeviceArtifactFile,
        allowed: Set<String>,
        label: String,
    ) {
        if (record.kind !in allowed) {
            throw DeviceArtifactException("$label package ${record.filename} has unsupported kind '${record.kind}'")
        }
    }

    private fun bundleZip(
        record: DeviceArtifactFile,
        payload: ByteArray,
        provisioning: DeviceProvisioning,
        wrapper: Pair<String, String>,
    ): ByteArray {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            fun put(
                name: String,
                content: ByteArray,
            ) {
                val entry = ZipEntry(name)
                entry.time = 0L
                zip.putNextEntry(entry)
                zip.write(content)
                zip.closeEntry()
            }
            put(
                PROVISIONING_ENTRY,
                DeviceControlJson.json.encodeToString(DeviceProvisioning.serializer(), provisioning).encodeToByteArray(),
            )
            put(record.filename, payload)
            put(wrapper.first, wrapper.second.encodeToByteArray())
            put(README_ENTRY, readme(record).encodeToByteArray())
        }
        return bytes.toByteArray()
    }

    private fun linuxWrapper(payloadFilename: String): Pair<String, String> = LINUX_WRAPPER to
        """
            |#!/usr/bin/env bash
            |# Installs the Pots Device Agent payload next to this file with the provisioning block.
            |set -euo pipefail
            |HERE=${'$'}(CDPATH= cd -- "${'$'}(dirname -- "${'$'}0")" && pwd)
            |WORK=${'$'}(mktemp -d)
            |trap 'rm -rf "${'$'}WORK"' EXIT
            |tar xzf "${'$'}HERE/$payloadFilename" -C "${'$'}WORK"
            |bash "${'$'}WORK/pots-device-agent/install.sh" --provisioning "${'$'}HERE/${PROVISIONING_ENTRY}" "${'$'}@"
            |
        """.trimMargin()

    private fun windowsWrapper(payloadFilename: String): Pair<String, String> = WINDOWS_WRAPPER to
        """
            |#Requires -Version 5.1
            |# Installs the Pots Device Agent payload next to this file with the provisioning block.
            |param([Parameter(ValueFromRemainingArguments = ${'$'}true)][string[]]${'$'}Rest = @())
            |${'$'}ErrorActionPreference = "Stop"
            |${'$'}here = Split-Path -Parent ${'$'}MyInvocation.MyCommand.Path
            |${'$'}work = Join-Path ${'$'}env:TEMP ("pots-agent-" + [Guid]::NewGuid().ToString("N"))
            |New-Item -ItemType Directory -Force -Path ${'$'}work | Out-Null
            |try {
            |    Expand-Archive -Path (Join-Path ${'$'}here "$payloadFilename") -DestinationPath ${'$'}work -Force
            |    & (Join-Path ${'$'}work "pots-device-agent\install.ps1") -ProvisioningFile (Join-Path ${'$'}here "${PROVISIONING_ENTRY}") @Rest
            |} finally {
            |    Remove-Item -Path ${'$'}work -Recurse -Force -ErrorAction SilentlyContinue
            |}
            |
        """.trimMargin()

    private fun readme(record: DeviceArtifactFile): String {
        val lines = mutableListOf("Pots Device Agent — provisioned package", "")
        when (record.os) {
            DeviceOs.Linux.wire -> {
                lines += "OS: Linux (${record.arch})"
                lines += ""
                lines += "1. Extract this archive."
                lines += "2. Run: bash $LINUX_WRAPPER"
                lines += "   Installs to ~/.local/share/pots-device-agent, copies provisioning.json into"
                lines += "   the agent data directory and enables the systemd --user service."
                lines += "   As root the same script performs a system install (/opt + system unit, root)."
                lines += "   Options are forwarded: --user, --system, --prefix, --data-dir, --no-start."
            }

            DeviceOs.Windows.wire -> {
                lines += "OS: Windows (${record.arch})"
                lines += ""
                lines += "1. Extract this archive."
                lines += "2. In PowerShell run: powershell -ExecutionPolicy Bypass -File .\\$WINDOWS_WRAPPER"
                lines += "   Installs the agent with its bundled runtime and registers the Scheduled Task"
                lines += "   PotsDeviceAgent. Elevated PowerShell = machine-wide SYSTEM autostart + firewall rule;"
                lines += "   normal user = per-user install with autostart at logon."
            }

            else -> {
                lines += "OS: ${record.os} (${record.arch})"
                lines += ""
                lines += "Install the package and enrol this device with the provisioning link from Pots"
                lines += "(potsdevice://provision?data=...) or copy provisioning.json into the agent data directory."
            }
        }
        lines += ""
        lines += "The signed manifest served next to this file carries the same provisioning block;"
        lines += "Pots verifies its signature and the SHA-256 of this file before it is trusted."
        return lines.joinToString("\n") + "\n"
    }
}

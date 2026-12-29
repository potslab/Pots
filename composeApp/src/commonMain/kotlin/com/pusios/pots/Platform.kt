package com.pusios.pots

import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import com.pusios.pots.data.AgentProfile
import com.pusios.pots.network.tools.Tool
import com.pusios.pots.network.tools.ToolInfo
import com.russhwolf.settings.Settings
import io.github.vinceglb.filekit.PlatformFile
import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import kotlin.coroutines.CoroutineContext

expect fun httpClient(config: HttpClientConfig<*>.() -> Unit = {}): HttpClient

expect fun createSecureSettings(): Settings

expect fun createLegacySettings(): Settings?

expect fun getBackgroundDispatcher(): CoroutineContext

expect fun onDragAndDropEventDropped(event: DragAndDropEvent): PlatformFile?

expect val BackIcon: ImageVector

sealed class Platform(val displayName: String) {
    sealed class Mobile(displayName: String) : Platform(displayName) {
        data object Android : Mobile("Android")
        data object Ios : Mobile("iOS")
    }

    sealed class Desktop(displayName: String) : Platform(displayName) {
        data object Mac : Desktop("macOS")
        data object Windows : Desktop("Windows")
        data object Linux : Desktop("Linux")
    }

    data object Web : Platform("Web")
}

expect val currentPlatform: Platform

expect val defaultUiScale: Float

expect fun getAppFilesDirectory(): String

/**
 * Writes a text file under the app files directory. Used by the mini-app studio
 * to leave a readable folder per saved app next to the database. Returns false
 * on platforms without a filesystem (web) but never throws.
 */
expect fun writeAppStorageFile(relativePath: String, content: String): Boolean

/** Removes a folder under the app files directory, recursively. */
expect fun deleteAppStorageFolder(relativePath: String): Boolean

/** Binary sibling of [writeAppStorageFile], for images and other assets. */
expect fun writeAppStorageBytes(relativePath: String, bytes: ByteArray): Boolean

/** Reads a file under the app files directory, or null when it is missing. */
expect fun readAppStorageBytes(relativePath: String): ByteArray?

/** Every file under [relativePath], as paths relative to the app files directory. */
expect fun listAppStorageFiles(relativePath: String): List<String>

/** Moves a folder, copying and deleting when the filesystem cannot rename it. */
expect fun moveAppStorageFolder(fromRelativePath: String, toRelativePath: String): Boolean

/**
 * The tool set of the platform. [profile] selects whose tool switches and MCP selection gate
 * it (null = the active profile); a crowd sub-agent passes its frozen profile snapshot and
 * [forSubagent] = true so the «Толпа» mode keeps it on the ordinary tools while the main chat
 * agent carries only the crowd orchestration tools.
 */
expect fun getAvailableTools(profile: AgentProfile? = null, forSubagent: Boolean = false): List<Tool>

/**
 * Returns all raw tool definitions available on this platform.
 * The returned tools have no isEnabled state set - that's handled by RemoteDataRepository.
 * Unlike getAvailableTools(), this returns all tools regardless of enabled state.
 */
expect fun getPlatformToolDefinitions(): List<ToolInfo>

expect val isEmailSupported: Boolean

/**
 * True only on the FOSS Android build. Gated on `READ_SMS` being declared in the
 * merged manifest — the Play Store flavor doesn't declare it, so this returns
 * false there, and the SMS feature is invisible in that build.
 */
expect val isSmsSupported: Boolean

/**
 * True only on the FOSS Android build. Gated on `PotsNotificationListenerService`
 * being declared in the merged manifest — the Play Store flavor doesn't declare
 * it, so this returns false there, and the notification-reading feature is
 * invisible in that build.
 */
expect val isNotificationsSupported: Boolean

expect val isSplinterlandsSupported: Boolean

expect suspend fun compressImageBytes(bytes: ByteArray, mimeType: String): ByteArray

/**
 * Re-encodes [bytes] as JPEG with the longest side capped at [maxDim] and the given [quality].
 * Returns null when the platform has no decoder or the input is not a readable image.
 */
expect suspend fun compressImageToJpeg(bytes: ByteArray, maxDim: Int, quality: Int): ByteArray?

/** False where [compressImageToJpeg] cannot decode images, so the UI hides the compress action. */
expect val isImageCompressionSupported: Boolean

expect fun openUrl(url: String): Boolean

@androidx.compose.runtime.Composable
expect fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit)

expect fun decodeToImageBitmap(bytes: ByteArray): ImageBitmap?

expect suspend fun saveFileToDevice(bytes: ByteArray, baseName: String, extension: String)

/**
 * Fires a background push notification for a heartbeat that produced a non-trivial
 * response. Android additionally wires a tap-to-open-heartbeat deep link via its
 * PendingIntent; iOS/desktop just surface the message in the OS notification center
 * without deep-linking back to the conversation. No-op on web.
 */
expect fun sendHeartbeatNotification(title: String, body: String)

/**
 * Tells the paired cube which tool the agent is running, so the character mimes
 * that task instead of a generic "thinking" shuffle (the firmware maps the tool
 * name to one of its work pools: web, calendar, contacts, documents, media,
 * code, memory). Called once per tool call, before it executes. A no-op wherever
 * there is no companion bridge or no cube is connected.
 */
expect fun sendCompanionTool(name: String)

/**
 * Sends a message that arrived on its own — a heartbeat run or a scheduled
 * task's result — to the paired cube, so the device wakes, shows it and can be
 * answered into the chat it came from. [cue] names the sound the cube plays first, a
 * [com.pusios.pots.companion.CopotsCues] name. A no-op wherever there is no companion
 * bridge (iOS, desktop, web) or no cube is connected.
 */
expect fun sendCompanionMessage(title: String, text: String, cue: String)

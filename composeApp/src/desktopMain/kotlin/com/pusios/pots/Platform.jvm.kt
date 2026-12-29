@file:OptIn(ExperimentalComposeUiApi::class)

package com.pusios.pots

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragData
import androidx.compose.ui.draganddrop.dragData
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import com.pusios.pots.data.AgentProfile
import com.pusios.pots.data.AppSettings
import com.pusios.pots.data.EmailStore
import com.pusios.pots.data.EncryptedFileSettings
import com.pusios.pots.data.MemoryStore
import com.pusios.pots.data.TaskStore
import com.pusios.pots.data.miniapp.MiniAppRepository
import com.pusios.pots.data.vault.VaultFormBridge
import com.pusios.pots.data.vault.VaultGate
import com.pusios.pots.data.vault.VaultRevealBridge
import com.pusios.pots.data.vault.VaultSession
import com.pusios.pots.data.vault.VaultStore
import com.pusios.pots.data.vault.VaultToolDependencies
import com.pusios.pots.data.vault.VaultTools
import com.pusios.pots.devicecontrol.DeviceControlTools
import com.pusios.pots.mcp.McpServerManager
import com.pusios.pots.network.tools.Tool
import com.pusios.pots.network.tools.ToolInfo
import com.pusios.pots.tools.CommonTools
import com.pusios.pots.tools.DownloadFileToDownloadsTool
import com.pusios.pots.tools.DownloadsDirSink
import com.pusios.pots.tools.ObsidianListNotesTool
import com.pusios.pots.tools.ObsidianReadNoteTool
import com.pusios.pots.tools.ObsidianSearchNotesTool
import com.pusios.pots.tools.ObsidianWriteNoteTool
import com.pusios.pots.tools.ProcessManagerTool
import com.pusios.pots.tools.SaveToDownloadsTool
import com.pusios.pots.tools.SaveToNotesTool
import com.pusios.pots.tools.ShellCommandTool
import com.pusios.pots.tools.buildAgentToolSet
import com.pusios.pots.tools.defaultDownloadsDirectory
import com.pusios.pots.ui.potsik.PotsikStage
import com.russhwolf.settings.Settings
import io.github.vinceglb.filekit.FileKit
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.dialogs.openFileSaver
import io.github.vinceglb.filekit.write
import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.cio.CIO
import kotlinx.coroutines.Dispatchers
import org.koin.java.KoinJavaComponent.inject
import java.io.File
import java.net.URI
import kotlin.coroutines.CoroutineContext

actual fun httpClient(config: HttpClientConfig<*>.() -> Unit): HttpClient = HttpClient(CIO) {
    config(this)
}

actual fun getBackgroundDispatcher(): CoroutineContext = Dispatchers.IO

actual fun onDragAndDropEventDropped(event: DragAndDropEvent): PlatformFile? {
    if (event.dragData() is DragData.FilesList) {
        val dragData = event.dragData() as DragData.FilesList
        val filePath = dragData.readFiles().firstOrNull()
        if (filePath != null) {
            try {
                val fileUri = URI(filePath)
                val file = File(fileUri)

                if (file.exists()) {
                    return PlatformFile(file)
                }
            } catch (_: Exception) {
            }
        }
        return null
    } else {
        return null
    }
}

actual val BackIcon: ImageVector = Icons.AutoMirrored.Filled.ArrowBack

actual val currentPlatform: Platform = run {
    val osName = System.getProperty("os.name", "").lowercase()
    when {
        "mac" in osName || "darwin" in osName -> Platform.Desktop.Mac
        "win" in osName -> Platform.Desktop.Windows
        else -> Platform.Desktop.Linux
    }
}

actual val defaultUiScale: Float = run {
    val base = if (currentPlatform is Platform.Desktop.Linux) 1.1f else 1.0f
    if (currentPlatform !is Platform.Desktop.Linux) return@run base
    // On Wayland/X11 Java's HiDPI auto-detection often fails; fall back to GDK env vars
    // so HiDPI users get a reasonable default before they touch the slider.
    val gdkScale = System.getenv("GDK_SCALE")?.toFloatOrNull()
    val gdkDpiScale = System.getenv("GDK_DPI_SCALE")?.toFloatOrNull()
    val envFactor = (gdkScale ?: 1f) * (gdkDpiScale ?: 1f)
    base * envFactor.coerceIn(0.5f, 4f)
}

actual val isEmailSupported: Boolean = true

actual val isSmsSupported: Boolean = false

actual val isNotificationsSupported: Boolean = false

actual val isSplinterlandsSupported: Boolean = true

actual suspend fun compressImageBytes(bytes: ByteArray, mimeType: String): ByteArray {
    if (!mimeType.startsWith("image/")) return bytes
    return try {
        val inputStream = java.io.ByteArrayInputStream(bytes)
        val image = javax.imageio.ImageIO.read(inputStream) ?: return bytes
        val maxDim = 1024
        val scaled = if (image.width > maxDim || image.height > maxDim) {
            val scale = maxDim.toDouble() / maxOf(image.width, image.height)
            val newWidth = (image.width * scale).toInt()
            val newHeight = (image.height * scale).toInt()
            val resized = java.awt.image.BufferedImage(newWidth, newHeight, java.awt.image.BufferedImage.TYPE_INT_RGB)
            val g2d = resized.createGraphics()
            g2d.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            g2d.drawImage(image, 0, 0, newWidth, newHeight, null)
            g2d.dispose()
            resized
        } else {
            // Still need to convert to RGB for JPEG encoding (original might have alpha)
            val rgb = java.awt.image.BufferedImage(image.width, image.height, java.awt.image.BufferedImage.TYPE_INT_RGB)
            val g2d = rgb.createGraphics()
            g2d.drawImage(image, 0, 0, null)
            g2d.dispose()
            rgb
        }
        val outputStream = java.io.ByteArrayOutputStream()
        javax.imageio.ImageIO.write(scaled, "jpg", outputStream)
        outputStream.toByteArray()
    } catch (_: Exception) {
        bytes
    }
}

actual fun getAppFilesDirectory(): String {
    val userHome = System.getProperty("user.home")
    val potsDir = File("$userHome/.pots")
    if (!potsDir.exists()) potsDir.mkdirs()
    return potsDir.absolutePath
}

actual fun createSecureSettings(): Settings = EncryptedFileSettings()

actual fun createLegacySettings(): Settings? = null // Same storage location, no migration needed

actual fun getPlatformToolDefinitions(): List<ToolInfo> = listOf(ShellCommandTool.toolInfo, ProcessManagerTool.toolInfo, ObsidianListNotesTool.toolInfo, ObsidianReadNoteTool.toolInfo, ObsidianWriteNoteTool.toolInfo, ObsidianSearchNotesTool.toolInfo, SaveToDownloadsTool.toolInfo, SaveToNotesTool.toolInfo, DownloadFileToDownloadsTool.toolInfo) + CommonTools.commonToolDefinitions + VaultTools.toolDefinitions + DeviceControlTools.toolDefinitions

actual fun getAvailableTools(profile: AgentProfile?, forSubagent: Boolean): List<Tool> {
    val appSettings: AppSettings by inject(AppSettings::class.java)
    val memoryStore: MemoryStore by inject(MemoryStore::class.java)
    val taskStore: TaskStore by inject(TaskStore::class.java)
    val emailStore: EmailStore by inject(EmailStore::class.java)
    val mcpServerManager: McpServerManager by inject(McpServerManager::class.java)
    val potsikStage: PotsikStage by inject(PotsikStage::class.java)
    val miniAppRepository: MiniAppRepository by inject(MiniAppRepository::class.java)
    val dataRepository: com.pusios.pots.data.DataRepository by inject(com.pusios.pots.data.DataRepository::class.java)
    // The same delegate style as the lines above: the property type carries T.
    val vaultSession: VaultSession by inject(VaultSession::class.java)
    val vaultStore: VaultStore by inject(VaultStore::class.java)
    val vaultFormBridge: VaultFormBridge by inject(VaultFormBridge::class.java)
    val vaultRevealBridge: VaultRevealBridge by inject(VaultRevealBridge::class.java)
    val vaultGate: VaultGate by inject(VaultGate::class.java)
    val vault = VaultToolDependencies(vaultSession, vaultStore, vaultFormBridge, vaultRevealBridge, vaultGate)
    val deviceControl: com.pusios.pots.devicecontrol.DeviceControlBridge by inject(
        com.pusios.pots.devicecontrol.DeviceControlBridge::class.java,
    )

    return buildAgentToolSet(
        appSettings = appSettings,
        memoryStore = memoryStore,
        taskStore = taskStore,
        mcpServerManager = mcpServerManager,
        profile = profile,
        potsikStage = potsikStage,
        emailStore = emailStore,
        miniAppRepository = miniAppRepository,
        vault = vault,
        deviceControl = deviceControl,
        crowd = dataRepository,
        forSubagent = forSubagent,
        attachmentProvider = {
            // The last user message's attachments in the active chat.
            dataRepository.chatHistory.value
                .lastOrNull { it.role == com.pusios.pots.ui.chat.History.Role.USER && it.attachments.isNotEmpty() }
                ?.attachments.orEmpty()
        },
    ) {
        // manage_process rides the shell switch — it only inspects processes that tool started.
        if (appSettings.isToolEnabledFor(profile, ShellCommandTool.schema.name, defaultEnabled = false)) {
            add(ShellCommandTool)
            add(ProcessManagerTool)
        }

        if (appSettings.isToolEnabledFor(profile, ObsidianListNotesTool.ID)) {
            add(ObsidianListNotesTool.create(appSettings))
        }
        if (appSettings.isToolEnabledFor(profile, ObsidianReadNoteTool.ID)) {
            add(ObsidianReadNoteTool.create(appSettings))
        }
        if (appSettings.isToolEnabledFor(profile, ObsidianWriteNoteTool.ID)) {
            add(ObsidianWriteNoteTool.create(appSettings))
        }
        if (appSettings.isToolEnabledFor(profile, ObsidianSearchNotesTool.ID)) {
            add(ObsidianSearchNotesTool.create(appSettings))
        }

        // Saving generated content needs no sandbox on the desktop either: both tools write files.
        if (appSettings.isToolEnabledFor(profile, SaveToDownloadsTool.ID)) {
            add(SaveToDownloadsTool.create())
        }
        if (appSettings.isToolEnabledFor(profile, SaveToNotesTool.ID)) {
            add(SaveToNotesTool.create(appSettings))
        }
        if (appSettings.isToolEnabledFor(profile, DownloadFileToDownloadsTool.ID)) {
            add(DownloadFileToDownloadsTool.create(DownloadsDirSink(defaultDownloadsDirectory())))
        }
    }
}

actual fun openUrl(url: String): Boolean = try {
    java.awt.Desktop.getDesktop().browse(URI(url))
    true
} catch (_: Exception) {
    false
}

actual fun decodeToImageBitmap(bytes: ByteArray): ImageBitmap? = try {
    org.jetbrains.skia.Image.makeFromEncoded(bytes).toComposeImageBitmap()
} catch (_: Exception) {
    null
}

@androidx.compose.runtime.Composable
actual fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit) {
    // No system back gesture on desktop
}

actual suspend fun saveFileToDevice(bytes: ByteArray, baseName: String, extension: String) {
    val file = FileKit.openFileSaver(suggestedName = baseName, defaultExtension = extension)
    file?.write(bytes)
}

/**
 * Posts a native OS notification. Each platform has its own surface:
 *   - macOS: `osascript` invokes the user-facing Notification Center.
 *   - Linux: `notify-send` (libnotify) is the freedesktop standard and ships in most distros.
 *   - Windows: AWT [java.awt.SystemTray] briefly registers a tray icon to display a balloon
 *     toast, then removes it so we don't leave a persistent tray entry.
 * All paths swallow failures — if the OS hook is missing the in-app heartbeat banner still fires.
 */
actual fun sendHeartbeatNotification(title: String, body: String) {
    try {
        when (currentPlatform as Platform.Desktop) {
            Platform.Desktop.Mac -> {
                // AppleScript string literals: backslash and double-quote need escaping.
                val safeTitle = title.replace("\\", "\\\\").replace("\"", "\\\"")
                val safeBody = body.replace("\\", "\\\\").replace("\"", "\\\"")
                ProcessBuilder("osascript", "-e", "display notification \"$safeBody\" with title \"$safeTitle\"")
                    .start()
            }

            Platform.Desktop.Windows -> {
                if (!java.awt.SystemTray.isSupported()) return
                val tray = java.awt.SystemTray.getSystemTray()
                // 1×1 transparent placeholder — Windows auto-supplies a fallback icon for the toast.
                val image = java.awt.image.BufferedImage(16, 16, java.awt.image.BufferedImage.TYPE_INT_ARGB)
                val trayIcon = java.awt.TrayIcon(image, "Pots")
                trayIcon.isImageAutoSize = true
                tray.add(trayIcon)
                trayIcon.displayMessage(title, body, java.awt.TrayIcon.MessageType.INFO)
                java.util.Timer(true).schedule(
                    object : java.util.TimerTask() {
                        override fun run() = tray.remove(trayIcon)
                    },
                    5_000,
                )
            }

            Platform.Desktop.Linux -> {
                // `--` terminator prevents a title or body starting with `-` from being parsed as a flag.
                ProcessBuilder("notify-send", "--", title, body).start()
            }
        }
    } catch (_: Exception) {
        // notify-send missing, AWT headless, sandboxed osascript, etc. — fall back silently.
    }
}

actual fun writeAppStorageFile(relativePath: String, content: String): Boolean = try {
    val file = File(getAppFilesDirectory(), relativePath)
    file.parentFile?.mkdirs()
    file.writeText(content)
    true
} catch (_: Exception) {
    false
}

actual fun deleteAppStorageFolder(relativePath: String): Boolean = try {
    File(getAppFilesDirectory(), relativePath).deleteRecursively()
} catch (_: Exception) {
    false
}

private fun appStorageBase(): File = File(getAppFilesDirectory())

actual fun writeAppStorageBytes(relativePath: String, bytes: ByteArray): Boolean = try {
    val file = File(appStorageBase(), relativePath)
    file.parentFile?.mkdirs()
    file.writeBytes(bytes)
    true
} catch (_: Exception) {
    false
}

actual fun readAppStorageBytes(relativePath: String): ByteArray? = try {
    File(appStorageBase(), relativePath).takeIf { it.isFile }?.readBytes()
} catch (_: Exception) {
    null
}

actual fun listAppStorageFiles(relativePath: String): List<String> {
    val root = appStorageBase()
    val base = File(root, relativePath)
    if (!base.isDirectory) return emptyList()
    return base.walkTopDown()
        .filter { it.isFile }
        .map { it.relativeTo(root).invariantSeparatorsPath }
        .toList()
}

actual fun moveAppStorageFolder(fromRelativePath: String, toRelativePath: String): Boolean = try {
    val root = appStorageBase()
    val from = File(root, fromRelativePath)
    val to = File(root, toRelativePath)
    if (!from.isDirectory) return false
    to.parentFile?.mkdirs()
    if (to.exists()) to.deleteRecursively()
    if (from.renameTo(to)) return true
    from.copyRecursively(to, overwrite = true)
    from.deleteRecursively()
    true
} catch (_: Exception) {
    false
}

actual suspend fun compressImageToJpeg(bytes: ByteArray, maxDim: Int, quality: Int): ByteArray? = try {
    val image = javax.imageio.ImageIO.read(java.io.ByteArrayInputStream(bytes)) ?: return null
    val scale = minOf(1.0, maxDim.toDouble() / maxOf(image.width, image.height))
    val width = (image.width * scale).toInt().coerceAtLeast(1)
    val height = (image.height * scale).toInt().coerceAtLeast(1)
    val rgb = java.awt.image.BufferedImage(width, height, java.awt.image.BufferedImage.TYPE_INT_RGB)
    val g2d = rgb.createGraphics()
    g2d.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR)
    g2d.drawImage(image, 0, 0, width, height, null)
    g2d.dispose()
    val writer = javax.imageio.ImageIO.getImageWritersByFormatName("jpg").next()
    val param = writer.defaultWriteParam.apply {
        compressionMode = javax.imageio.ImageWriteParam.MODE_EXPLICIT
        compressionQuality = quality / 100f
    }
    val out = java.io.ByteArrayOutputStream()
    javax.imageio.stream.MemoryCacheImageOutputStream(out).use { stream ->
        writer.output = stream
        writer.write(null, javax.imageio.IIOImage(rgb, null, null), param)
    }
    writer.dispose()
    out.toByteArray()
} catch (_: Exception) {
    null
}

actual val isImageCompressionSupported: Boolean = true

// No companion link on desktop: the message stays in the app.
actual fun sendCompanionMessage(title: String, text: String, cue: String) = Unit

// No companion bridge on the desktop build: nothing to tell.
actual fun sendCompanionTool(name: String) = Unit

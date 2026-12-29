package com.pusios.pots.tools

import com.pusios.pots.adb.AdbToolDependencies
import com.pusios.pots.adb.AdbTools
import com.pusios.pots.camera.CameraDeliveryInfo
import com.pusios.pots.camera.CameraVisionRoute
import com.pusios.pots.data.AgentProfile
import com.pusios.pots.data.AppSettings
import com.pusios.pots.data.Attachment
import com.pusios.pots.data.EmailStore
import com.pusios.pots.data.MemoryStore
import com.pusios.pots.data.TaskStore
import com.pusios.pots.data.isCrowdEnabled
import com.pusios.pots.data.miniapp.MiniAppRepository
import com.pusios.pots.data.vault.VaultToolDependencies
import com.pusios.pots.data.vault.VaultTools
import com.pusios.pots.devicecontrol.DeviceControlBridge
import com.pusios.pots.devicecontrol.DeviceControlTools
import com.pusios.pots.mcp.McpServerManager
import com.pusios.pots.media.ActiveMediaProvider
import com.pusios.pots.media.activeMediaService
import com.pusios.pots.network.tools.Tool
import com.pusios.pots.ui.potsik.PotsikStage

/**
 * The tool set every platform builds, in the order the agent receives it.
 *
 * Each platform's `getAvailableTools()` used to repeat this gating block verbatim, which is how
 * they drifted — Android in particular had re-implemented the common-tool checks inline instead
 * of calling [CommonTools.getCommonTools]. Platform-specific tools are contributed through
 * [platformExtras]; MCP tools stay last everywhere.
 */
fun buildAgentToolSet(
    appSettings: AppSettings,
    memoryStore: MemoryStore,
    taskStore: TaskStore,
    mcpServerManager: McpServerManager,
    // The profile whose switches/MCP selection gate the set; null = the active profile. A crowd
    // sub-agent passes its frozen profile so it gets that profile's tools, not the chat's.
    profile: AgentProfile? = null,
    // The character's stage: the tool the agent uses to move him around.
    potsikStage: PotsikStage,
    // Web has no email support and injects no store.
    emailStore: EmailStore? = null,
    // The app editor's data store. Injected so the tool and the runner share
    // one SQLite store; null in environments without it.
    miniAppRepository: MiniAppRepository? = null,
    // Image attachments of the current chat: media tools use the last photo
    // when the agent passes reference_image="attachment".
    attachmentProvider: () -> List<Attachment> = { emptyList() },
    // The encrypted vault's session and bridges; null in tests without Koin.
    vault: VaultToolDependencies? = null,
    // ADB over the local network; null on every platform without an ADB backend.
    adb: AdbToolDependencies? = null,
    // Live camera of the chat. Both are non-null only on platforms with a
    // camera backend; with the camera switched off the tool answers camera_unavailable.
    cameraController: com.pusios.pots.camera.HandsFreeCameraController? = null,
    cameraFrameInbox: com.pusios.pots.camera.CameraFrameInbox? = null,
    // How a frame taken right now reaches the active chat model, answered by the repository
    // before the tool result is built. Conservative default: the text-only route, so the
    // tool never claims a picture reached the model without the repository saying so.
    cameraDelivery: (() -> com.pusios.pots.camera.CameraDeliveryInfo)? = null,
    // Controller-side device control (LAN MCP agents); null where the platform lacks it.
    deviceControl: DeviceControlBridge? = null,
    // The «Толпа» queue controller; null before crowd wiring exists. Tools register only while
    // the crowd mode is switched on.
    crowd: com.pusios.pots.crowd.CrowdController? = null,
    // True only for a crowd sub-agent run: it keeps the ordinary working tools and never the
    // crowd orchestration names. The main chat agent keeps the default (false).
    forSubagent: Boolean = false,
    platformExtras: MutableList<Tool>.() -> Unit = {},
): List<Tool> = buildList {
    // «Толпа» while the mode is on: the main chat agent is an orchestrator and carries ONLY the
    // four queue tools. Every working tool (media, files, network, ADB, vault, MCP, …) belongs
    // to a sub-agent; the executor refuses anything else for the main agent too.
    if (crowd != null && appSettings.isCrowdEnabled() && !forSubagent) {
        addAll(CrowdTools.getCrowdTools(crowd, appSettings, profile))
        return@buildList
    }
    addAll(CommonTools.getCommonTools(appSettings, profile))

    if (appSettings.isMemoryEnabled()) {
        addAll(CommonTools.getMemoryTools(memoryStore))
    }

    // Heartbeat tools ride the scheduling switch — they are only reachable from a scheduled run.
    if (appSettings.isSchedulingEnabled()) {
        addAll(SchedulingTools.getSchedulingTools(taskStore))
        addAll(HeartbeatTools.getHeartbeatTools(memoryStore, appSettings))
    }

    if (emailStore != null && appSettings.isEmailEnabled()) {
        addAll(EmailTools.getEmailTools(emailStore))
    }

    // The mini-app designer rides the Dynamic UI switch: without pots-ui there
    // is no app to give a schema to.
    if (appSettings.isDynamicUiEnabled() && miniAppRepository != null) {
        add(MiniAppDbTool.create(miniAppRepository))
    }

    // The character's own tool. Off unless the user asks for it.
    if (appSettings.isToolEnabledFor(profile, PotsikTool.ID, defaultEnabled = false)) {
        add(PotsikTool.create(potsikStage))
    }

    // Media generation tools. Provider, key and model defaults all come from the
    // active media service (Settings → Services → «Сервис для медиатеки»),
    // resolved on every call so switching it applies without rebuilding the set.
    val mediaProvider = ActiveMediaProvider(appSettings)
    val mediaApiKey = { activeMediaService(appSettings)?.apiKey.orEmpty() }
    val mediaInstanceId = { activeMediaService(appSettings)?.instanceId.orEmpty() }
    if (appSettings.isToolEnabledFor(profile, MediaTools.ID_LIST_MODELS, defaultEnabled = true)) {
        add(MediaTools.listModelsTool(apiKey = mediaApiKey, provider = mediaProvider))
    }
    if (appSettings.isToolEnabledFor(profile, MediaTools.ID_ENHANCE_PROMPT, defaultEnabled = true)) {
        add(MediaTools.enhancePromptTool())
    }
    if (appSettings.isToolEnabledFor(profile, MediaTools.ID_GENERATE_IMAGE, defaultEnabled = true)) {
        add(
            MediaTools.generateImageTool(
                appSettings = appSettings,
                apiKey = mediaApiKey,
                instanceId = mediaInstanceId,
                provider = mediaProvider,
                attachmentProvider = attachmentProvider,
            ),
        )
    }
    if (appSettings.isToolEnabledFor(profile, MediaTools.ID_GENERATE_VIDEO, defaultEnabled = true)) {
        add(
            MediaTools.generateVideoTool(
                appSettings = appSettings,
                apiKey = mediaApiKey,
                instanceId = mediaInstanceId,
                provider = mediaProvider,
            ),
        )
    }
    if (appSettings.isToolEnabledFor(profile, MediaTools.ID_GENERATE_MUSIC, defaultEnabled = true)) {
        add(
            MediaTools.generateMusicTool(
                appSettings = appSettings,
                apiKey = mediaApiKey,
                instanceId = mediaInstanceId,
                provider = mediaProvider,
            ),
        )
    }
    if (appSettings.isToolEnabledFor(profile, MediaTools.ID_GENERATE_SPEECH, defaultEnabled = true)) {
        add(
            MediaTools.generateSpeechTool(
                appSettings = appSettings,
                apiKey = mediaApiKey,
                instanceId = mediaInstanceId,
                provider = mediaProvider,
            ),
        )
    }

    // Network & security tools: read-only diagnostics, enabled by default; each has its own
    // switch in Settings → Tools. `file_reputation` reads the VirusTotal key per call from the
    // encrypted settings store; uploads additionally require upload=true AND confirm_upload=true.
    if (appSettings.isToolEnabledFor(profile, NetworkScanTool.ID, defaultEnabled = true)) {
        add(NetworkScanTool.create())
    }
    if (appSettings.isToolEnabledFor(profile, NetworkProbeTool.ID, defaultEnabled = true)) {
        add(NetworkProbeTool.create())
    }
    if (appSettings.isToolEnabledFor(profile, FileReputationTool.ID, defaultEnabled = true)) {
        add(FileReputationTool.create(apiKey = { appSettings.getVirusTotalApiKey() }))
    }

    // Password vault tools. One master toggle, on by default — the owner can turn the
    // whole set off from the Tools tab; the spend-tools additionally ask the owner on
    // every use. Null where Koin has no vault session.
    if (vault != null && appSettings.isToolEnabledFor(profile, VaultTools.MASTER_ID, defaultEnabled = true)) {
        addAll(VaultTools.create(vault))
    }

    // ADB devices. One master toggle, OFF by default: reaching into another device is a
    // privilege the owner grants deliberately in Settings → ADB devices.
    if (adb != null && appSettings.isToolEnabledFor(profile, AdbTools.MASTER_ID, defaultEnabled = false)) {
        addAll(AdbTools.create(adb))
    }

    // Live camera: the tool is offered only while the user switched the camera on inside
    // the active chat screen, so the model never sees a tool it cannot use. A frame already in
    // flight when the camera goes off still returns a structured camera_unavailable.
    if (cameraController != null && cameraFrameInbox != null && shouldOfferCameraTool(cameraController, appSettings, profile)) {
        add(
            CameraCaptureTool.create(
                controller = cameraController,
                inbox = cameraFrameInbox,
                delivery = cameraDelivery ?: { CameraDeliveryInfo(CameraVisionRoute.TEXT_ONLY, inCurrentTurn = false) },
            ),
        )
    }

    // Devices controlled over LAN ("Remote" / «Пульт»). Same rule as ADB: OFF by default. Remote
    // tools of enabled devices join the set; destructive ones ask the owner through the MCP gate.
    if (deviceControl != null && deviceControl.available &&
        appSettings.isToolEnabledFor(profile, DeviceControlTools.MASTER_ID, defaultEnabled = false)
    ) {
        addAll(DeviceControlTools.create(deviceControl, mcpServerManager.gate))
    }

    // «Толпа»: the main agent's handle on the sub-agent queue is the early return at the top;
    // a sub-agent run never receives these names (its allowlist forbids them as well).

    platformExtras()

    // MCP administration (list/add/remove/enable/refresh/authorize). Before the MCP tools so the
    // model can discover a server it does not see yet; every mutation is gated on the owner.
    addAll(mcpServerManager.adminTools())

    addAll(mcpServerManager.getEnabledMcpTools(reservedNames = mapTo(HashSet()) { it.schema.name }, profile = profile))
}

/**
 * Whether `camera_capture` is offered to the model in this turn: only while the user
 * switched the live camera on in the chat (plain chat or Hands-Free) and the tool switch
 * is enabled.
 */
internal fun shouldOfferCameraTool(
    cameraController: com.pusios.pots.camera.HandsFreeCameraController?,
    appSettings: AppSettings,
    profile: AgentProfile? = null,
): Boolean = cameraController != null &&
    cameraController.state.value.enabled &&
    appSettings.isToolEnabledFor(profile, CameraCaptureTool.ID, defaultEnabled = true)

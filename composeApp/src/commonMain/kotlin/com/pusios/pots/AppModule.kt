package com.pusios.pots

import com.pusios.pots.adb.AdbGate
import com.pusios.pots.camera.CameraFrameInbox
import com.pusios.pots.camera.HandsFreeCameraController
import com.pusios.pots.data.AppSettings
import com.pusios.pots.data.ConversationStorage
import com.pusios.pots.data.DataRepository
import com.pusios.pots.data.EmailStore
import com.pusios.pots.data.HeartbeatManager
import com.pusios.pots.data.MemoryStore
import com.pusios.pots.data.NotificationStore
import com.pusios.pots.data.RemoteDataRepository
import com.pusios.pots.data.SmsDraftStore
import com.pusios.pots.data.SmsStore
import com.pusios.pots.data.TaskScheduler
import com.pusios.pots.data.TaskStore
import com.pusios.pots.data.ToolExecutor
import com.pusios.pots.data.createConversationPersistence
import com.pusios.pots.data.getConfiguredServiceInstances
import com.pusios.pots.data.isCrowdEnabled
import com.pusios.pots.data.miniapp.MiniAppRepository
import com.pusios.pots.data.miniapp.MiniAppServer
import com.pusios.pots.data.miniapp.MiniAppServerController
import com.pusios.pots.data.miniapp.createMiniAppPersistence
import com.pusios.pots.data.miniapp.createMiniAppServer
import com.pusios.pots.data.miniapp.createMiniAppServerController
import com.pusios.pots.data.runMigrations
import com.pusios.pots.data.vault.VaultBiometricUnlock
import com.pusios.pots.data.vault.VaultBiometricUnlockUnavailable
import com.pusios.pots.data.vault.VaultFormBridge
import com.pusios.pots.data.vault.VaultGate
import com.pusios.pots.data.vault.VaultRevealBridge
import com.pusios.pots.data.vault.VaultSession
import com.pusios.pots.data.vault.VaultStore
import com.pusios.pots.data.vault.createVaultBiometricUnlock
import com.pusios.pots.data.vault.createVaultCryptoEngine
import com.pusios.pots.data.vault.createVaultFileAccess
import com.pusios.pots.devicecontrol.DeviceControlBridge
import com.pusios.pots.devicecontrol.UnsupportedDeviceControlBridge
import com.pusios.pots.devicecontrol.createDeviceControlBridge
import com.pusios.pots.email.EmailPoller
import com.pusios.pots.inference.createLocalInferenceEngine
import com.pusios.pots.inference.createVectorizationManager
import com.pusios.pots.mcp.McpServerManager
import com.pusios.pots.network.Requests
import com.pusios.pots.notifications.NotificationReader
import com.pusios.pots.pinsession.PinCreationSink
import com.pusios.pots.pinsession.PinSessionActions
import com.pusios.pots.pinsession.PinSessionCards
import com.pusios.pots.pinsession.PinSessionStore
import com.pusios.pots.pinsession.createPinCreationSink
import com.pusios.pots.pinsession.createPinSessionStore
import com.pusios.pots.skills.SkillManager
import com.pusios.pots.sms.SmsPoller
import com.pusios.pots.sms.SmsReader
import com.pusios.pots.sms.SmsSender
import com.pusios.pots.splinterlands.SplinterlandsApi
import com.pusios.pots.splinterlands.SplinterlandsBattleRunner
import com.pusios.pots.splinterlands.SplinterlandsStore
import com.pusios.pots.tools.AppPermission
import com.pusios.pots.tools.NotificationListenerController
import com.pusios.pots.tools.PermissionController
import com.pusios.pots.ui.build.PotsBuildViewModel
import com.pusios.pots.ui.chat.ChatViewModel
import com.pusios.pots.ui.potsik.PotsikStage
import com.pusios.pots.ui.sandbox.SandboxFileBrowserViewModel
import com.pusios.pots.ui.sandbox.SandboxPackagesViewModel
import com.pusios.pots.ui.sandbox.SandboxSessionViewModel
import com.pusios.pots.ui.settings.MiniAppServerViewModel
import com.pusios.pots.ui.settings.SandboxViewModel
import com.pusios.pots.ui.settings.SettingsViewModel
import com.pusios.pots.ui.settings.SplinterlandsViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.koin.core.module.dsl.viewModel
import org.koin.core.qualifier.named
import org.koin.dsl.module

/** Picks the file browser bound to Pots Build's Debian rather than the chat sandbox. */
val POTS_BUILD_FILES = named("potsBuildFiles")

/** Qualifier for the [PermissionController] singleton handling [permission]. */
fun permissionQualifier(permission: AppPermission) = named(permission.name)

val appModule = module {
    AppPermission.entries.forEach { permission ->
        single(permissionQualifier(permission)) { PermissionController(permission) }
    }
    single<SmsReader> { SmsReader() }
    single<SmsSender> { SmsSender() }
    single<NotificationListenerController> { NotificationListenerController() }
    single<NotificationReader> { NotificationReader() }
    single<AppSettings> {
        AppSettings(createSecureSettings()).also {
            it.runMigrations(createLegacySettings())
        }
    }
    single<Requests> {
        Requests()
    }
    single<ConversationStorage> {
        ConversationStorage(get(), createConversationPersistence(get()))
    }
    single<MiniAppRepository> {
        MiniAppRepository(get(), createMiniAppPersistence(get()), get())
    }
    single<MiniAppServer> {
        createMiniAppServer(get(), get())
    }
    single<MiniAppServerController> {
        createMiniAppServerController()
    }
    single<ToolExecutor> {
        val settings = get<AppSettings>()
        ToolExecutor(crowdMainMode = { settings.isCrowdEnabled() })
    }
    single {
        VaultStore(createVaultFileAccess(), createVaultCryptoEngine())
    }
    single {
        VaultSession(get())
    }
    single<VaultBiometricUnlock> {
        createVaultBiometricUnlock() ?: VaultBiometricUnlockUnavailable
    }
    single {
        VaultFormBridge(get())
    }
    single {
        VaultRevealBridge(get())
    }
    single {
        VaultGate()
    }
    single<PotsikStage> {
        PotsikStage()
    }
    single<MemoryStore> {
        MemoryStore(get())
    }
    single<TaskStore> {
        TaskStore(get())
    }
    // «Пин»: the encrypted session store, the three destinations of «Добавить»,
    // and the bridge the card in the chat draws from. The actions are created at
    // start rather than on first use because they install that bridge: a card
    // restored from a previous run must find it ready, and a card drawn from a
    // session finished while the app was away is the whole point of the feature.
    single<PinSessionStore> {
        createPinSessionStore()
    }
    single<PinCreationSink> {
        createPinCreationSink()
    }
    single<PinSessionActions>(createdAtStart = true) {
        val store = get<PinSessionStore>()
        PinSessionActions(store, get<PinCreationSink>()).also { PinSessionCards.install(store, it) }
    }
    single<EmailStore> {
        EmailStore(get())
    }
    single<EmailPoller> {
        EmailPoller(get<EmailStore>())
    }
    single<SmsStore> {
        SmsStore(get())
    }
    single<SmsPoller> {
        SmsPoller(get<SmsStore>(), get<SmsReader>())
    }
    single<SmsDraftStore> {
        SmsDraftStore(get())
    }
    single<NotificationStore> {
        NotificationStore(get())
    }
    single<SplinterlandsStore> {
        SplinterlandsStore(get())
    }
    single<SplinterlandsApi> {
        SplinterlandsApi()
    }
    single<HeartbeatManager> {
        HeartbeatManager(get(), get(), get(), get())
    }
    single<McpServerManager> {
        McpServerManager(get())
    }
    single<DeviceControlBridge> {
        createDeviceControlBridge() ?: UnsupportedDeviceControlBridge
    }
    single<SkillManager> {
        SkillManager(get<SandboxController>())
    }
    single<com.pusios.pots.data.VectorizationManager> { createVectorizationManager(createLocalInferenceEngine(), get()) }
    // Live camera of the chat: one controller for the chat screen, the send path
    // and the camera_capture tool; one inbox the repository drains into the model context.
    single { CameraFrameInbox() }
    single {
        val settings = get<AppSettings>()
        HandsFreeCameraController(
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
            initialLens = settings.getHandsFreeCameraLens(),
            persistLens = { lens -> settings.setHandsFreeCameraLens(lens) },
        )
    }
    single<RemoteDataRepository> {
        RemoteDataRepository(
            requests = get(),
            appSettings = get(),
            conversationStorage = get(),
            toolExecutor = get(),
            memoryStore = get(),
            taskStore = get(),
            heartbeatManager = get(),
            emailStore = get(),
            emailPoller = get(),
            smsStore = get(),
            smsPoller = get(),
            smsReader = get(),
            smsPermissionController = get(permissionQualifier(AppPermission.READ_SMS)),
            smsSendPermissionController = get(permissionQualifier(AppPermission.SEND_SMS)),
            smsSender = get(),
            smsDraftStore = get(),
            notificationStore = get(),
            notificationListenerController = get(),
            mcpServerManager = get(),
            skillManager = get(),
            sandboxController = get(),
            localInferenceEngine = createLocalInferenceEngine(),
            cameraController = get(),
            cameraFrameInbox = get(),
        )
    }
    single<DataRepository> { get<RemoteDataRepository>() }
    single<com.pusios.pots.crowd.CrowdController> { get<DataRepository>() }
    single<com.pusios.pots.voicenotes.VoiceNoteFiles> { com.pusios.pots.voicenotes.createVoiceNoteFiles() }
    single { com.pusios.pots.voicenotes.VoiceNoteRecorder(get()) }
    single {
        val settings = get<AppSettings>()
        val repository = get<DataRepository>()
        com.pusios.pots.voicenotes.VoiceNoteStore(
            files = get(),
            model = com.pusios.pots.voicenotes.VoiceNoteModel { request ->
                repository.askOnce(
                    system = request.system,
                    user = request.user,
                    instanceId = request.instanceId,
                    modelIdOverride = request.modelIdOverride,
                )
            },
            vault = com.pusios.pots.voicenotes.createVoiceNoteVaultSink(settings),
            vaultConfigured = { settings.getObsidianVaultUri().isNotBlank() },
        )
    }
    single<SplinterlandsBattleRunner> {
        SplinterlandsBattleRunner(get(), get(), get<DataRepository>(), get<DaemonController>())
    }
    single<TaskScheduler> {
        TaskScheduler(
            get<DataRepository>(),
            get(),
            get(),
            get(),
            get(),
            get<EmailPoller>(),
            get<SmsStore>(),
            get<SmsPoller>(),
            get<NotificationStore>(),
        )
    }
    single<DaemonController> { createDaemonController() }
    single<SandboxBackgroundController> { createSandboxBackgroundController() }
    single<SandboxController> { createSandboxController() }
    single<PotsBuildController> { createPotsBuildController() }
    single<com.pusios.pots.companion.CompanionController> { com.pusios.pots.companion.createCompanionController(get<DataRepository>()) }
    viewModel { SettingsViewModel(get<DataRepository>(), get<DaemonController>(), get(permissionQualifier(AppPermission.POST_NOTIFICATIONS)), get<TaskScheduler>(), localNetworkPermissionController = get(permissionQualifier(AppPermission.LOCAL_NETWORK)), potsBuildController = get()) }
    viewModel { SandboxViewModel(get<DataRepository>(), get<SandboxController>()) }
    viewModel { SandboxFileBrowserViewModel(get<SandboxController>()) }
    viewModel { SandboxPackagesViewModel(get<SandboxController>()) }
    viewModel { SandboxSessionViewModel(get<SandboxController>(), get<DataRepository>()) }
    viewModel { PotsBuildViewModel(get<PotsBuildController>(), get<DataRepository>()) }
    // Same browser, second environment: Pots Build's Debian instead of the chat sandbox.
    viewModel(POTS_BUILD_FILES) { SandboxFileBrowserViewModel(get<PotsBuildController>().files) }
    viewModel { SplinterlandsViewModel(get<DataRepository>(), get(), get(), get<SplinterlandsApi>()) }
    viewModel { MiniAppServerViewModel(get(), get(), get(), get()) }
    // The ADB confirmation gate is an Android-only singleton (adbModule); getOrNull keeps desktop
    // and other platforms, where the bean is not registered, free of an ADB dialog.
    viewModel { ChatViewModel(get<DataRepository>(), get<TaskScheduler>(), localNetworkPermissionController = get(permissionQualifier(AppPermission.LOCAL_NETWORK)), miniAppRepository = get(), taskStore = get(), cameraController = get(), adbGate = getOrNull<AdbGate>()) }
    single<com.pusios.pots.media.MediaProvider> { com.pusios.pots.media.ActiveMediaProvider(get()) }
    single<com.pusios.pots.media.MediaGenerationRepository> {
        com.pusios.pots.media.MediaGenerationRepository(get(), kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default))
    }
    single<com.pusios.pots.media.MediaHistoryStore> {
        com.pusios.pots.media.MediaHistoryStore(
            repository = get(),
            scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default),
            apiKeyProvider = {
                com.pusios.pots.media.activeMediaService(get<AppSettings>())?.apiKey.orEmpty()
            },
        )
    }
    viewModel {
        com.pusios.pots.ui.media.MediaStudioViewModel(
            appSettings = get(),
            apiKeyProvider = {
                com.pusios.pots.media.activeMediaService(get<AppSettings>())?.apiKey.orEmpty()
            },
            instanceIdProvider = {
                com.pusios.pots.media.activeMediaService(get<AppSettings>())?.instanceId.orEmpty()
            },
            repository = get(),
            history = get(),
            enhancer = { text -> get<DataRepository>().askSilently(text) },
        )
    }
}

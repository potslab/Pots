package com.pusios.pots.testutil

import com.pusios.pots.inference.DownloadError
import com.pusios.pots.inference.DownloadedModel
import com.pusios.pots.inference.EngineState
import com.pusios.pots.inference.InferenceMessage
import com.pusios.pots.inference.LocalChatResult
import com.pusios.pots.inference.LocalInferenceEngine
import com.pusios.pots.inference.LocalModel
import com.pusios.pots.inference.LocalModelCapabilities
import com.pusios.pots.inference.LocalTool
import com.pusios.pots.inference.ModelImportError
import com.pusios.pots.inference.ModelImportResult
import io.github.vinceglb.filekit.PlatformFile
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.random.Random

/**
 * Scripted [LocalInferenceEngine] for tests that must not touch real LiteRT weights:
 * downloaded/available catalogs, an optional scripted reply and the recorded calls.
 */
class FakeLocalInferenceEngine(
    var available: List<LocalModel> = emptyList(),
    var downloaded: List<DownloadedModel> = emptyList(),
    override var currentModelId: String? = null,
) : LocalInferenceEngine {

    private val _engineState = MutableStateFlow(EngineState.UNINITIALIZED)
    override val engineState: StateFlow<EngineState> = _engineState.asStateFlow()
    override val downloadingModelId: StateFlow<String?> = MutableStateFlow(null).asStateFlow()
    override val downloadProgress: StateFlow<Float?> = MutableStateFlow(null).asStateFlow()
    override val downloadError: StateFlow<DownloadError?> = MutableStateFlow(null).asStateFlow()
    override val importingFileName: StateFlow<String?> = MutableStateFlow(null).asStateFlow()
    override val importProgress: StateFlow<Float?> = MutableStateFlow(null).asStateFlow()
    override val importError: StateFlow<ModelImportError?> = MutableStateFlow(null).asStateFlow()

    var replyText: String = "На снимке стол и чашка."
    var chatDelayMs: Long = 0L

    /** Capabilities the engine reports for every model; null keeps the default (no tools). */
    var capabilities: LocalModelCapabilities? = null

    /** Runs inside [chat] before the reply; lets a test model a blocking native call. */
    var chatHook: (suspend () -> Unit)? = null
    var failChat: Boolean = false
    var failInitialize: Boolean = false
    val initialized = mutableListOf<String>()
    val chatCalls = mutableListOf<List<InferenceMessage>>()
    val chatTools = mutableListOf<List<LocalTool>>()
    val chatSystemPrompts = mutableListOf<String?>()

    /** Puts the fake engine into the state a loaded model would have: READY on [modelId]. */
    fun markReady(modelId: String? = currentModelId) {
        currentModelId = modelId
        _engineState.value = EngineState.READY
    }

    override suspend fun initialize(model: DownloadedModel, contextTokens: Int) {
        if (failInitialize) error("cannot load model")
        initialized += model.id
        currentModelId = model.id
        _engineState.value = EngineState.READY
    }

    override suspend fun release() {
        _engineState.value = EngineState.UNINITIALIZED
        currentModelId = null
    }

    override fun releaseInBackground() = Unit

    override suspend fun chat(
        messages: List<InferenceMessage>,
        systemPrompt: String?,
        tools: List<LocalTool>,
    ): LocalChatResult {
        chatCalls += messages
        chatTools += tools
        chatSystemPrompts += systemPrompt
        chatHook?.invoke()
        if (chatDelayMs > 0L) delay(chatDelayMs)
        if (failChat) error("runtime rejected the request")
        return LocalChatResult(text = replyText)
    }

    override fun getDownloadedModels(): List<DownloadedModel> = downloaded

    override suspend fun modelCapabilities(modelId: String): LocalModelCapabilities? = capabilities

    override fun getAvailableModels(): List<LocalModel> = available

    override fun getImportedLocalModels(): List<LocalModel> = emptyList()

    override fun getFreeSpaceBytes(): Long = 10L * 1024 * 1024 * 1024

    override fun startDownload(model: LocalModel) = Unit

    override fun cancelDownload() = Unit

    override suspend fun deleteModel(modelId: String) = Unit

    override suspend fun importModel(source: PlatformFile): ModelImportResult = ModelImportResult.Success(modelId = "imported", matchedCatalog = false)

    override fun cancelImport() = Unit
}

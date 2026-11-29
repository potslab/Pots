// The bridge between a stored session and the card in the chat.
//
// The chat message holds one line — the session id — and the card reads the rest
// from the store. That is deliberate: the analysis is a document that can be
// hundreds of lines, a message is capped (`MAX_MESSAGE_JSON_BYTES`), and the
// decisions have to outlive the message anyway. So the card subscribes to this
// object, and the object is the only writer of the decisions.

package com.pusios.pots.pinsession

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

/** What the card draws: the session, what is in flight, and the last refusal. */
data class PinSessionCardData(
    val session: PinSession,
    val busy: Set<String> = emptySet(),
    /** «Нет доступа к календарю» — a refusal the user has to see. */
    val message: String? = null,
)

/**
 * Process-wide holder of the sessions the chat is showing.
 *
 * Process-wide on purpose, like the cloud's draft: the card is drawn from a
 * message, the actions write to a file, and both have to agree on the same
 * object. [install] is called once at app start; before that the card simply
 * shows «сессия не загружена», which is also what a desktop build shows for a
 * session recorded on the phone.
 */
@OptIn(ExperimentalTime::class)
object PinSessionCards {

    private val _cards = MutableStateFlow<Map<String, PinSessionCardData>>(emptyMap())

    val cards: StateFlow<Map<String, PinSessionCardData>> = _cards.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private var store: PinSessionStore? = null
    private var actions: PinSessionActions? = null

    fun install(store: PinSessionStore, actions: PinSessionActions) {
        this.store = store
        this.actions = actions
    }

    /** True when a card can do anything at all — the chat hides the buttons otherwise. */
    val isInstalled: Boolean get() = store != null && actions != null

    fun publish(session: PinSession) {
        _cards.update { cards ->
            val previous = cards[session.id]
            cards + (session.id to (previous ?: PinSessionCardData(session)).copy(session = session))
        }
    }

    /** Reads the session from the store once, for a card restored from an old message. */
    fun load(id: String) {
        if (_cards.value.containsKey(id)) return
        val store = store ?: return
        scope.launch {
            val session = withContext(Dispatchers.Default) { store.load(id) }
            if (session != null) publish(session)
        }
    }

    fun add(sessionId: String, itemId: String) {
        val actions = actions ?: return
        val store = store ?: return
        scope.launch {
            setBusy(sessionId, itemId, true)
            val result = actions.add(sessionId, itemId)
            val session = withContext(Dispatchers.Default) { store.load(sessionId) }
            if (session != null) {
                publish(session)
                setMessage(sessionId, result.message)
            }
            setBusy(sessionId, itemId, false)
        }
    }

    fun skip(sessionId: String, itemId: String) {
        val actions = actions ?: return
        val store = store ?: return
        scope.launch {
            actions.skip(sessionId, itemId)
            withContext(Dispatchers.Default) { store.load(sessionId) }?.let(::publish)
        }
    }

    /** «Изменить»: title and, for a dated item, the time the user typed. */
    fun edit(sessionId: String, itemId: String, title: String, whenText: String?) {
        val actions = actions ?: return
        val store = store ?: return
        scope.launch {
            // A tap is not allowed to take the process down: this coroutine has no
            // supervisor to catch it, and the card would simply vanish.
            val message = runCatching {
                actions.edit(
                    sessionId = sessionId,
                    itemId = itemId,
                    title = title,
                    whenText = whenText,
                    referenceMs = Clock.System.now().toEpochMilliseconds(),
                )
            }.getOrElse { "не удалось сохранить" }
            withContext(Dispatchers.Default) { store.load(sessionId) }?.let(::publish)
            setMessage(sessionId, message)
        }
    }

    fun addAll(sessionId: String) {
        val actions = actions ?: return
        val store = store ?: return
        scope.launch {
            setBusy(sessionId, BULK, true)
            val result = actions.addAll(sessionId)
            val session = withContext(Dispatchers.Default) { store.load(sessionId) }
            if (session != null) {
                publish(session)
                setMessage(sessionId, result.failure)
            }
            setBusy(sessionId, BULK, false)
        }
    }

    /** «Удалить запись»: the file goes, and the card says so instead of pretending. */
    fun discard(sessionId: String) {
        val store = store ?: return
        scope.launch {
            withContext(Dispatchers.Default) { store.delete(sessionId) }
            _cards.update { it - sessionId }
        }
    }

    /** Drops a session from the cache without touching the file (the card's «закрыть»). */
    fun forget(sessionId: String) {
        _cards.update { it - sessionId }
    }

    fun dismissMessage(sessionId: String) = setMessage(sessionId, null)

    private fun setBusy(sessionId: String, itemId: String, busy: Boolean) {
        _cards.update { cards ->
            val card = cards[sessionId] ?: return@update cards
            val next = if (busy) card.busy + itemId else card.busy - itemId
            cards + (sessionId to card.copy(busy = next))
        }
    }

    private fun setMessage(sessionId: String, message: String?) {
        _cards.update { cards ->
            val card = cards[sessionId] ?: return@update cards
            cards + (sessionId to card.copy(message = message))
        }
    }

    /** The key of the whole-card action in [PinSessionCardData.busy]. */
    const val BULK = "*"
}

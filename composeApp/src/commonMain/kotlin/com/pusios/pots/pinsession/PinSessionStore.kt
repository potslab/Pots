// Where a session lives between «стоп» and the user's decision.
//
// One sealed file per session under `pin/` in the app's storage: the transcript
// is appended as it is recognised, so a process kill costs at most the fragment
// being decoded, and the result and the user's decisions are saved next to it, so
// the card in the chat survives a restart.
//
// No audio is stored — the measurements behind the feature put Opus at 7 MB/h and
// raw PCM at 115 MB/h (`docs/features/pin-session.md`, «Storage and privacy»), and
// the analysis needs the text, not the sound. Nothing here is logged: a transcript
// is somebody's conversation.

package com.pusios.pots.pinsession

import com.pusios.pots.createSecureSettings
import com.pusios.pots.data.vault.VaultCryptoEngine
import com.pusios.pots.data.vault.createVaultCryptoEngine
import com.pusios.pots.deleteAppStorageFolder
import com.pusios.pots.listAppStorageFiles
import com.pusios.pots.readAppStorageBytes
import com.pusios.pots.writeAppStorageBytes
import kotlinx.serialization.json.Json
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

/** The file operations the store needs, named relative to the app storage root. */
interface PinFileIo {
    fun write(name: String, bytes: ByteArray): Boolean
    fun read(name: String): ByteArray?
    fun list(): List<String>
    fun delete(name: String): Boolean
}

/** Seals a session document. A null sealer means «this platform cannot encrypt» — nothing is written. */
interface PinSealer {
    fun seal(plain: ByteArray): ByteArray?
    fun open(sealed: ByteArray): ByteArray?
}

/**
 * Stores sessions as sealed files and answers the questions the UI asks: which
 * sessions exist, which one was left unfinished by a kill, what the user decided.
 *
 * [retentionDays] is the privacy promise: a transcript nobody looked at for that
 * long is deleted without being asked about. Deleting a session deletes its file
 * and with it the result and the decisions — there is no second copy.
 */
class PinSessionStore(
    private val io: PinFileIo,
    private val sealer: PinSealer?,
    private val clock: () -> Long,
    private val retentionDays: Int = 30,
) {

    /** True when sessions can be kept at all: without a cipher nothing is written. */
    val isPersistent: Boolean get() = sealer != null

    fun save(session: PinSession): Boolean {
        val cipher = sealer ?: return false
        val plain = JSON.encodeToString(PinSession.serializer(), session).encodeToByteArray()
        val sealed = cipher.seal(plain) ?: return false
        return io.write(fileName(session.id), sealed)
    }

    fun load(id: String): PinSession? {
        val cipher = sealer ?: return null
        val sealed = io.read(fileName(id)) ?: return null
        val plain = cipher.open(sealed) ?: return null
        return runCatching { JSON.decodeFromString(PinSession.serializer(), plain.decodeToString()) }.getOrNull()
    }

    /** Every stored session, newest first. Unreadable files are skipped, not repaired. */
    fun list(): List<PinSession> = io.list()
        .filter { it.endsWith(FILE_SUFFIX) }
        .mapNotNull { path -> load(path.substringAfterLast('/').removeSuffix(FILE_SUFFIX)) }
        .sortedByDescending { it.startedAtMs }

    /**
     * The session a kill left behind: the newest one that is still marked
     * [PinSessionState.Recording]. The overlay resumes it instead of starting a
     * second one, so a phone call or an out-of-memory kill costs the fragments
     * that were in flight and nothing else.
     */
    fun unfinished(): PinSession? = list().firstOrNull { it.isResumable }

    /**
     * The session a kill caught in the middle of its analysis: the transcript is
     * stored, the result is not, and the card was never posted. The controller
     * re-runs it at the next start instead of letting the retention purge throw
     * away words the user did say.
     */
    fun interruptedAnalysis(): PinSession? = list().firstOrNull { it.state == PinSessionState.Analysing }

    fun update(id: String, transform: (PinSession) -> PinSession): PinSession? {
        val current = load(id) ?: return null
        val next = transform(current)
        return if (save(next)) next else null
    }

    /** Appends one fragment and saves at once — this is the kill-recovery write. */
    fun append(session: PinSession, segment: PinSegment): PinSession? =
        update(session.id) { it.copy(segments = it.segments + segment) }

    fun decide(id: String, itemId: String, decision: PinItemDecision): PinSession? =
        update(id) { it.copy(decisions = it.decisions + (itemId to decision)) }

    fun delete(id: String): Boolean = io.delete(fileName(id))

    /**
     * Drops what the retention promise says is over, and every session the user
     * threw away. Returns how many files went.
     */
    fun purgeExpired(): Int {
        val horizon = clock() - retentionDays.toLong() * DAY_MS
        var removed = 0
        for (session in list()) {
            if (session.state == PinSessionState.Discarded || session.startedAtMs < horizon) {
                if (delete(session.id)) removed++
            }
        }
        return removed
    }

    private fun fileName(id: String): String = "$DIRECTORY/$id$FILE_SUFFIX"

    companion object {
        const val DIRECTORY = "pin"
        const val FILE_SUFFIX = ".pin"

        private const val DAY_MS = 24L * 60 * 60 * 1000

        private val JSON = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }
    }
}

/** The app's own storage under `pin/`; the same directory the mini-apps use for their files. */
class AppPinFileIo : PinFileIo {
    override fun write(name: String, bytes: ByteArray): Boolean = writeAppStorageBytes(name, bytes)

    override fun read(name: String): ByteArray? = readAppStorageBytes(name)

    override fun list(): List<String> = listAppStorageFiles(PinSessionStore.DIRECTORY)

    override fun delete(name: String): Boolean = deleteAppStorageFolder(name)
}

/**
 * AES-256-GCM over the vault's own primitives.
 *
 * The key is 32 random bytes generated once and kept in the platform's secure
 * settings (`EncryptedSharedPreferences` on Android, an encrypted file on the
 * desktop) — the same place the app keeps its other secrets, and never in the
 * repository, a log line or a backup of the sessions themselves. The file layout
 * is `[version][12-byte nonce][ciphertext+tag]`; the version byte is what lets a
 * future format be recognised instead of mis-decrypted.
 */
class VaultPinSealer(
    private val crypto: VaultCryptoEngine,
    private val key: ByteArray,
) : PinSealer {

    override fun seal(plain: ByteArray): ByteArray? = runCatching {
        val nonce = crypto.randomBytes(NONCE_BYTES)
        val ciphertext = crypto.aesGcmEncrypt(key, nonce, AAD, plain)
        byteArrayOf(VERSION) + nonce + ciphertext
    }.getOrNull()

    override fun open(sealed: ByteArray): ByteArray? {
        if (sealed.size <= 1 + NONCE_BYTES) return null
        if (sealed[0] != VERSION) return null
        val nonce = sealed.copyOfRange(1, 1 + NONCE_BYTES)
        val ciphertext = sealed.copyOfRange(1 + NONCE_BYTES, sealed.size)
        return runCatching { crypto.aesGcmDecrypt(key, nonce, AAD, ciphertext) }.getOrNull()
    }

    private companion object {
        const val VERSION: Byte = 1
        const val NONCE_BYTES = 12
        val AAD = "pots.pin.session/1".encodeToByteArray()
    }
}

/** The sealing key of this install, or null when the platform has no AES-GCM (iOS, web). */
fun createPinSealer(): PinSealer? {
    val crypto = createVaultCryptoEngine() ?: return null
    val settings = createSecureSettings()
    val stored = settings.getStringOrNull(PIN_KEY_SETTING)
    val key = stored?.let(crypto::decodeBase64)
        ?: crypto.randomBytes(KEY_BYTES).also { settings.putString(PIN_KEY_SETTING, crypto.encodeBase64(it)) }
    return VaultPinSealer(crypto, key)
}

/** The store the app uses. */
@OptIn(ExperimentalTime::class)
fun createPinSessionStore(): PinSessionStore = PinSessionStore(
    io = AppPinFileIo(),
    sealer = createPinSealer(),
    clock = { Clock.System.now().toEpochMilliseconds() },
)

private const val PIN_KEY_SETTING = "pin.session.key"

private const val KEY_BYTES = 32

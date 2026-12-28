package com.pusios.pots.media

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlin.math.min
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/**
 * The quote-then-submit decision shared by the media studio and Cloud TTS:
 * metered models («за 1000 символов», «за секунду»), `mirelo-sfx-2`,
 * `chargeBasis=quote` price tables and unknown models are quoted first; fixed
 * prices submit straight away. A failed quote degrades to submit-without-quote
 * — the provider still charges the documented price.
 */
internal suspend fun quoteBeforeSubmit(
    provider: MediaProvider,
    apiKey: String,
    request: MediaJobRequest,
    knownModel: MediaModel?,
    quoteBasisTable: Boolean = false,
): MediaPriceQuote? {
    val shouldQuote = request.quoteId == null && (knownModel == null || requiresPriceQuote(knownModel) || quoteBasisTable)
    if (!shouldQuote) return null
    return try {
        provider.quotePrice(apiKey, request)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        MediaLog.w("Quote failed (will submit without quote): ${e.message}")
        null
    }
}

/**
 * Runs one job against an explicit [provider] to a terminal state: quotes the
 * price first when the model needs it, submits once with an idempotency key,
 * then polls with doubling gaps starting at [pollStartMs] and capped at
 * [pollMaxMs] (Cloud TTS wants 1–3 s so an utterance is not kept waiting).
 *
 * [isCancelled] lets the caller abort between attempts without cancelling its
 * own coroutine (Cloud TTS `stop`). A job that is still not decided after
 * [timeoutMs], or poll errors that do not clear within [maxPollErrors] tries,
 * fail with a typed [MediaException] instead of blocking the caller forever.
 */
@OptIn(ExperimentalUuidApi::class)
suspend fun runMediaJob(
    provider: MediaProvider,
    apiKey: String,
    request: MediaJobRequest,
    model: MediaModel?,
    pollStartMs: Long = DEFAULT_POLL_START_MS,
    pollMaxMs: Long = DEFAULT_POLL_MAX_MS,
    maxPollErrors: Int = DEFAULT_MAX_POLL_ERRORS,
    timeoutMs: Long = DEFAULT_TIMEOUT_MS,
    isCancelled: () -> Boolean = { false },
): MediaJobState {
    val quoted = quoteBeforeSubmit(provider, apiKey, request, model)
    val submit = request.copy(
        quoteId = request.quoteId ?: quoted?.quoteId,
        maxPriceRub = request.maxPriceRub ?: quoted?.priceRub,
        idempotencyKey = request.idempotencyKey ?: Uuid.random().toString(),
    )
    var state = provider.submitJob(apiKey, submit)
    var waitMs = pollStartMs.coerceAtLeast(1L)
    var waitedMs = 0L
    var errors = 0
    while (!state.isTerminal) {
        if (isCancelled()) return state
        val gap = waitMs.coerceAtMost(pollMaxMs)
        if (waitedMs + gap > timeoutMs) throw MediaException.UpstreamFailed("Media job did not finish in ${timeoutMs / 1000} s")
        delay(gap)
        waitedMs += gap
        if (isCancelled()) return state
        try {
            state = provider.pollJob(apiKey, state.jobId)
            errors = 0
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            errors += 1
            MediaLog.w("Poll error ($errors/$maxPollErrors) jobId=${state.jobId}: ${e.message}")
            if (errors >= maxPollErrors) {
                throw e as? MediaException ?: MediaException.UpstreamFailed(e.message)
            }
        }
        waitMs = min(waitMs * 2, pollMaxMs)
    }
    return state
}

const val DEFAULT_POLL_START_MS: Long = 1_000L
const val DEFAULT_POLL_MAX_MS: Long = 3_000L
const val DEFAULT_MAX_POLL_ERRORS: Int = 3
const val DEFAULT_TIMEOUT_MS: Long = 120_000L

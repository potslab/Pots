package com.pusios.pots.camera

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Frames the agent captured through `camera_capture` and that have not yet been handed to
 * the model as an observation.
 *
 * The repository drains it right after the tool result lands in history: a vision model
 * gets the frame itself as a user observation message, a text-only model gets a local
 * vision description (or an honest note that the frame could not be shown).
 */
class CameraFrameInbox {
    private val mutex = Mutex()
    private val frames = mutableListOf<CameraFrame>()

    suspend fun add(frame: CameraFrame) = mutex.withLock {
        frames += frame
    }

    suspend fun peek(): List<CameraFrame> = mutex.withLock { frames.toList() }

    suspend fun drain(): List<CameraFrame> = mutex.withLock {
        val out = frames.toList()
        frames.clear()
        out
    }

    suspend fun clear() = mutex.withLock { frames.clear() }
}

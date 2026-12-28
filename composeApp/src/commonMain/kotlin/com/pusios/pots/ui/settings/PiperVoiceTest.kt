package com.pusios.pots.ui.settings

/**
 * Speaks [phrase] with the Piper voice [voiceId] (the built-in irina when that
 * voice is not installed) and returns whether it worked. Platforms without
 * Piper always return false.
 */
expect suspend fun testPiperVoice(voiceId: String, phrase: String): Boolean

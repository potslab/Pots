package com.pusios.pots.ui.miniapp

import androidx.compose.runtime.mutableStateListOf

/**
 * The screens the user walked through inside one mini-app.
 *
 * It is plain logic rather than navigation state, so the toolbar can be tested
 * without Compose: "back" walks this stack, and only an empty stack means the
 * next press closes the app.
 */
class MiniAppBackStack {
    private val screens = mutableStateListOf<String>()

    val size: Int get() = screens.size

    val isAtRoot: Boolean get() = screens.isEmpty()

    fun push(screenId: String) {
        val id = screenId.trim()
        if (id.isEmpty() || screens.lastOrNull() == id) return
        screens.add(id)
    }

    fun peek(): String? = screens.lastOrNull()

    fun pop(): String? = if (screens.isEmpty()) null else screens.removeAt(screens.lastIndex)

    fun clear() {
        screens.clear()
    }
}

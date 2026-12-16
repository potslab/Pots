package com.pusios.pots.ui.chat

/** Width classes the chat adapts to; the acceptance widths are 320, 600 and 1200 dp. */
enum class PotsWidthClass {
    Compact,
    Medium,
    Expanded,
}

/**
 * Layout decisions derived from the window, so they can be checked at the
 * acceptance widths with a large font and with the keyboard open without
 * rendering the whole screen.
 */
data class PotsLayoutPolicy(
    val widthClass: PotsWidthClass,
    /** «при открытой клавиатуре площадка сворачивается»: the platform row steps aside. */
    val platformCollapsed: Boolean,
    /** The platform chips scroll when the width or the font scale would clip them. */
    val platformScrollable: Boolean,
    /** Panels sit in the column flow instead of floating over the messages. */
    val inlinePanels: Boolean,
    /** Vector buttons stay 48 dp even at large font scales. */
    val minTouchTargetDp: Int,
)

/** Width classes: compact phones, tablets/split screens, desktop. */
fun potsWidthClass(widthDp: Int): PotsWidthClass = when {
    widthDp < 480 -> PotsWidthClass.Compact
    widthDp < 900 -> PotsWidthClass.Medium
    else -> PotsWidthClass.Expanded
}

fun potsLayoutPolicy(
    widthDp: Int,
    fontScale: Float,
    imeVisible: Boolean,
): PotsLayoutPolicy {
    val widthClass = potsWidthClass(widthDp)
    return PotsLayoutPolicy(
        widthClass = widthClass,
        platformCollapsed = imeVisible,
        platformScrollable = widthClass == PotsWidthClass.Compact || fontScale > 1.15f,
        inlinePanels = true,
        minTouchTargetDp = 48,
    )
}

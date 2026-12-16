package com.pusios.pots.ui.chat

/** Width classes the chat adapts to; the acceptance widths are 320, 600 and 1200 dp. */
enum class PotsWidthClass {
    Compact,
    Medium,
    Expanded,
}

/**
 * Layout decisions derived from the window: the keyboard collapses the platform
 * row, compact widths or a large font scale make the row scroll, and chips keep
 * the 48 dp touch target at any font scale.
 */
data class PotsLayoutPolicy(
    /** «при открытой клавиатуре площадка сворачивается»: the platform row steps aside. */
    val platformCollapsed: Boolean,
    /** The platform chips scroll when the width or the font scale would clip them. */
    val platformScrollable: Boolean,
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
        platformCollapsed = imeVisible,
        platformScrollable = widthClass == PotsWidthClass.Compact || fontScale > 1.15f,
        minTouchTargetDp = 48,
    )
}

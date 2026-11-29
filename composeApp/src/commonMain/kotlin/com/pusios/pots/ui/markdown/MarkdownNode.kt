package com.pusios.pots.ui.markdown

import androidx.compose.runtime.Immutable
import com.pusios.pots.ui.dynamicui.PotsUiNode
import kotlinx.collections.immutable.ImmutableList

@Immutable
data class MarkdownDocument(val blocks: ImmutableList<BlockNode>)

@Immutable
sealed interface BlockNode

@Immutable
data class Heading(val level: Int, val inlines: ImmutableList<InlineNode>) : BlockNode

@Immutable
data class Paragraph(val inlines: ImmutableList<InlineNode>) : BlockNode

@Immutable
data class CodeFence(
    val language: String?,
    val code: String,
    val closed: Boolean,
) : BlockNode

@Immutable
data class Blockquote(val children: ImmutableList<BlockNode>) : BlockNode

@Immutable
data class BulletList(val items: ImmutableList<ListItem>, val tight: Boolean) : BlockNode

@Immutable
data class OrderedList(
    val start: Int,
    val items: ImmutableList<ListItem>,
    val tight: Boolean,
) : BlockNode

@Immutable
data class ListItem(val children: ImmutableList<BlockNode>)

@Immutable
data class Table(
    val headers: ImmutableList<ImmutableList<InlineNode>>,
    val alignments: ImmutableList<ColumnAlign>,
    val rows: ImmutableList<ImmutableList<ImmutableList<InlineNode>>>,
) : BlockNode

enum class ColumnAlign { LEFT, CENTER, RIGHT, NONE }

@Immutable
data object HorizontalRule : BlockNode

@Immutable
data class DisplayMath(val latex: String) : BlockNode

@Immutable
data class PotsUiBlock(val node: PotsUiNode, val rawJson: String) : BlockNode

@Immutable
data class PotsUiError(val rawJson: String) : BlockNode

/**
 * The result of a continuous session, drawn as a native card.
 *
 * The block carries only the session id: the analysis is a document of its own,
 * stored next to the transcript, and a message is capped
 * (`MAX_MESSAGE_JSON_BYTES`). The card reads the rest from the store, which is
 * also what makes the decisions survive a restart — and what makes a card whose
 * file is gone say «сессия не загружена» instead of inventing an empty session.
 */
@Immutable
data class PinSessionBlock(val sessionId: String) : BlockNode

@Immutable
sealed interface InlineNode

@Immutable
data class Text(val value: String) : InlineNode

@Immutable
data class Emphasis(val children: ImmutableList<InlineNode>) : InlineNode

@Immutable
data class Strong(val children: ImmutableList<InlineNode>) : InlineNode

@Immutable
data class Strike(val children: ImmutableList<InlineNode>) : InlineNode

@Immutable
data class InlineCode(val code: String) : InlineNode

@Immutable
data class Link(val href: String, val children: ImmutableList<InlineNode>) : InlineNode

@Immutable
data class Image(val src: String, val alt: String) : InlineNode

@Immutable
data object LineBreak : InlineNode

@Immutable
data class InlineMath(val latex: String) : InlineNode

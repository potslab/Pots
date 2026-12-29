package com.pusios.pots.ui.chat.composables

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BluetoothDisabled
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.HourglassEmpty
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.Widgets
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.pusios.pots.camera.CAMERA_FRAME_AFTERGLOW_MS
import com.pusios.pots.camera.CameraFrameDotState
import com.pusios.pots.camera.CameraLens
import com.pusios.pots.camera.HandsFreeCameraState
import com.pusios.pots.camera.cameraFrameDotState
import com.pusios.pots.companion.CompanionStatus
import com.pusios.pots.handsfree.HandsFreeStatus
import com.pusios.pots.ui.chat.ChatActions
import com.pusios.pots.ui.handCursor
import com.pusios.pots.ui.tts.PotsTextToSpeech
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.jetbrains.compose.resources.vectorResource
import pots.composeapp.generated.resources.Res
import pots.composeapp.generated.resources.agent_profiles_content_description
import pots.composeapp.generated.resources.chat_history_content_description
import pots.composeapp.generated.resources.hands_free_camera_content_description
import pots.composeapp.generated.resources.hands_free_camera_frame_capturing
import pots.composeapp.generated.resources.hands_free_camera_frame_delivered
import pots.composeapp.generated.resources.hands_free_camera_lens_back
import pots.composeapp.generated.resources.hands_free_camera_lens_front
import pots.composeapp.generated.resources.hands_free_camera_lens_requires_camera
import pots.composeapp.generated.resources.hands_free_camera_lens_unavailable
import pots.composeapp.generated.resources.hands_free_camera_state_off
import pots.composeapp.generated.resources.hands_free_camera_state_ready
import pots.composeapp.generated.resources.hands_free_camera_switch_lens_content_description
import pots.composeapp.generated.resources.hands_free_camera_viewfinder_content_description
import pots.composeapp.generated.resources.handsfree_content_description
import pots.composeapp.generated.resources.ic_add
import pots.composeapp.generated.resources.ic_camera
import pots.composeapp.generated.resources.ic_camera_active
import pots.composeapp.generated.resources.ic_handsfree
import pots.composeapp.generated.resources.ic_handsfree_active
import pots.composeapp.generated.resources.ic_history
import pots.composeapp.generated.resources.ic_image
import pots.composeapp.generated.resources.ic_miniapp_library
import pots.composeapp.generated.resources.ic_settings
import pots.composeapp.generated.resources.ic_stop
import pots.composeapp.generated.resources.ic_volume_off
import pots.composeapp.generated.resources.ic_volume_up
import pots.composeapp.generated.resources.mini_app_toolbar_content_description
import pots.composeapp.generated.resources.new_chat_content_description
import pots.composeapp.generated.resources.pots_read_aloud_control_content_description
import pots.composeapp.generated.resources.pots_stop_speech_content_description
import pots.composeapp.generated.resources.pots_voice_notes_title
import pots.composeapp.generated.resources.sandbox_content_description
import pots.composeapp.generated.resources.settings_content_description
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

/**
 * Below this width the bar cannot hold the sandbox action next to the chat actions,
 * the local voice, the companion and hands-free: five 48 dp slots plus the leading
 * actions overflow a 320 dp phone. The sandbox action then lives in the Tools menu,
 * so the chat actions stay whole instead of being clipped.
 */
private val CompactTopBarWidth = 360.dp

@Composable
internal fun TopBar(
    textToSpeech: PotsTextToSpeech? = null,
    isSpeechOutputEnabled: Boolean,
    isSpeaking: Boolean,
    actions: ChatActions,
    isChatHistoryEmpty: Boolean,
    hasSavedConversations: Boolean,
    onNavigateToSettings: () -> Unit,
    isSandboxAvailable: Boolean,
    isSandboxOpen: Boolean,
    isShellExecuting: Boolean,
    onToggleSandbox: () -> Unit,
    onShowHistory: () -> Unit,
    navigationTabBar: (@Composable () -> Unit)? = null,
    handsFreeStatus: HandsFreeStatus? = null,
    onToggleHandsFree: (() -> Unit)? = null,
    /** Live camera of the chat: the button is shown whenever the platform supports a camera. */
    cameraState: HandsFreeCameraState? = null,
    onToggleCamera: (() -> Unit)? = null,
    onSelectCameraLens: ((CameraLens) -> Unit)? = null,
    /** Live preview slot drawn in the mini viewfinder under the camera button while it is on. */
    cameraPreview: (@Composable (Modifier) -> Unit)? = null,
    companionStatus: CompanionStatus? = null,
    onToggleCompanion: (() -> Unit)? = null,
    miniAppsOpen: Boolean = false,
    onToggleMiniApps: (() -> Unit)? = null,
    profilesOpen: Boolean = false,
    onToggleProfiles: (() -> Unit)? = null,
    mediaOpen: Boolean = false,
    onToggleMedia: (() -> Unit)? = null,
    onOpenVoiceNotes: (() -> Unit)? = null,
) {
    val tools = remember { mutableStateOf(false) }
    val ru = com.pusios.pots.LocalAppLanguageCode.current.startsWith("ru", true)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        // On a narrow phone the sandbox action is the one that moves aside: the chat
        // actions (history, new chat) must keep their touch targets whole next to the
        // local voice, the companion and hands-free. Its place in the Tools menu keeps
        // it one tap away, and the Tools icon carries the shell-running signal.
        val sandboxInMenu = isSandboxAvailable && maxWidth < CompactTopBarWidth
        Row(Modifier.fillMaxWidth().defaultMinSize(minHeight = 56.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                LeadingButtons(textToSpeech, actions, isChatHistoryEmpty, hasSavedConversations, onShowHistory, isSandboxAvailable && !sandboxInMenu, isSandboxOpen, isShellExecuting, onToggleSandbox)
            }
            if (navigationTabBar != null) {
                Box(Modifier.weight(2f), contentAlignment = Alignment.Center) { navigationTabBar() }
            }
            // The phone's own voice, as a first-class control: the owner should not have to
            // open the tools menu to silence or enable answers. One slot, never two — the
            // local route only, and the companion's speaker stays a separate switch.
            if (textToSpeech != null) {
                SpeechControl(textToSpeech, isSpeechOutputEnabled, isSpeaking, actions)
            }
            if (companionStatus != null) CompanionIndicator(status = companionStatus, onClick = onToggleCompanion)
            if (handsFreeStatus != null && onToggleHandsFree != null) {
                HandsFreeButton(status = handsFreeStatus, onClick = onToggleHandsFree)
            }
            if (
                cameraState != null &&
                cameraState.supported &&
                onToggleCamera != null &&
                onSelectCameraLens != null
            ) {
                CameraButton(
                    state = cameraState,
                    onToggle = onToggleCamera,
                    onSelectLens = onSelectCameraLens,
                    cameraPreview = cameraPreview,
                )
            }
            Box {
                FilledTonalIconButton(onClick = { tools.value = true }, modifier = Modifier.handCursor()) {
                    Icon(
                        Icons.Default.MoreHoriz,
                        if (ru) "Инструменты" else "Tools",
                        tint = if (sandboxInMenu && isShellExecuting) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            LocalContentColor.current
                        },
                    )
                }
                DropdownMenu(expanded = tools.value, onDismissRequest = { tools.value = false }) {
                    if (sandboxInMenu) {
                        DropdownMenuItem(
                            text = {
                                Text(
                                    if (isSandboxOpen) {
                                        if (ru) "Вернуться в чат" else "Back to chat"
                                    } else if (ru) {
                                        "Песочница"
                                    } else {
                                        "Sandbox"
                                    },
                                )
                            },
                            leadingIcon = { Icon(Icons.Filled.Dns, null) },
                            onClick = {
                                tools.value = false
                                onToggleSandbox()
                            },
                        )
                    }
                    if (onToggleProfiles != null) {
                        DropdownMenuItem(
                            text = { Text(if (ru) "Агенты" else "Agents") },
                            leadingIcon = { Icon(Icons.Default.Person, null) },
                            onClick = {
                                tools.value = false
                                onToggleProfiles()
                            },
                        )
                    }
                    if (onToggleMiniApps != null) {
                        DropdownMenuItem(
                            text = { Text(if (ru) "Миниаппы" else "Mini apps") },
                            leadingIcon = { Icon(Icons.Default.Widgets, null) },
                            onClick = {
                                tools.value = false
                                onToggleMiniApps()
                            },
                        )
                    }
                    if (onToggleMedia != null) {
                        DropdownMenuItem(
                            text = {
                                Text(
                                    if (mediaOpen) {
                                        if (ru) "Вернуться в чат" else "Back to chat"
                                    } else if (ru) {
                                        "Медиастудия"
                                    } else {
                                        "Media studio"
                                    },
                                )
                            },
                            leadingIcon = { Icon(Icons.Default.Brush, null) },
                            onClick = {
                                tools.value = false
                                onToggleMedia()
                            },
                        )
                    }
                    if (onOpenVoiceNotes != null) {
                        DropdownMenuItem(
                            text = { Text(stringResource(Res.string.pots_voice_notes_title)) },
                            leadingIcon = { Icon(Icons.Filled.Mic, null) },
                            onClick = {
                                tools.value = false
                                onOpenVoiceNotes()
                            },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text(stringResource(Res.string.settings_content_description)) },
                        leadingIcon = { Icon(vectorResource(Res.drawable.ic_settings), null) },
                        onClick = {
                            tools.value = false
                            onNavigateToSettings()
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun MediaStudioButton(open: Boolean, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.handCursor()) {
        if (open) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.Chat,
                contentDescription = "Вернуться в чат",
                tint = MaterialTheme.colorScheme.onBackground,
            )
        } else {
            Icon(
                imageVector = vectorResource(Res.drawable.ic_image),
                contentDescription = "Медиа-студия",
                tint = MaterialTheme.colorScheme.onBackground,
            )
        }
    }
}

@Composable
private fun AgentProfilesButton(open: Boolean, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.handCursor()) {
        Icon(
            imageVector = Icons.Default.Person,
            contentDescription = stringResource(Res.string.agent_profiles_content_description),
            tint = if (open) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onBackground,
        )
    }
}

@Composable
private fun MiniAppsButton(open: Boolean, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.handCursor()) {
        Icon(
            imageVector = vectorResource(Res.drawable.ic_miniapp_library),
            contentDescription = stringResource(Res.string.mini_app_toolbar_content_description),
            tint = if (open) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onBackground,
        )
    }
}

@Composable
private fun LeadingButtons(
    textToSpeech: PotsTextToSpeech?,
    actions: ChatActions,
    isChatHistoryEmpty: Boolean,
    hasSavedConversations: Boolean,
    onShowHistory: () -> Unit,
    isSandboxAvailable: Boolean,
    isSandboxOpen: Boolean,
    isShellExecuting: Boolean,
    onToggleSandbox: () -> Unit,
) {
    if (hasSavedConversations) {
        IconButton(
            modifier = Modifier.handCursor(),
            onClick = onShowHistory,
        ) {
            Icon(
                imageVector = vectorResource(Res.drawable.ic_history),
                contentDescription = stringResource(Res.string.chat_history_content_description),
                tint = MaterialTheme.colorScheme.onBackground,
            )
        }
    }
    if (!isChatHistoryEmpty) {
        IconButton(
            modifier = Modifier.handCursor(),
            onClick = {
                // A new chat ends whatever the old one was saying; the state
                // flag lags behind a reply started from a message button.
                actions.setIsSpeaking(false, "")
                textToSpeech?.stop()
                actions.startNewChat()
            },
        ) {
            Icon(
                imageVector = vectorResource(Res.drawable.ic_add),
                contentDescription = stringResource(Res.string.new_chat_content_description),
                tint = MaterialTheme.colorScheme.onBackground,
            )
        }
    }
    if (isSandboxAvailable) {
        val flashAlpha = remember { Animatable(0f) }
        LaunchedEffect(isShellExecuting) {
            if (isShellExecuting) {
                flashAlpha.snapTo(0.4f)
                flashAlpha.animateTo(
                    targetValue = 0f,
                    animationSpec = tween(durationMillis = 800, easing = FastOutSlowInEasing),
                )
            }
        }
        val primary = MaterialTheme.colorScheme.primary
        val checkedContainer = primary.copy(alpha = 0.2f)
        val flashContainer = primary.copy(alpha = flashAlpha.value)
        IconToggleButton(
            checked = isSandboxOpen,
            onCheckedChange = { onToggleSandbox() },
            modifier = Modifier.handCursor(),
            colors = IconButtonDefaults.iconToggleButtonColors(
                containerColor = flashContainer,
                checkedContainerColor = if (flashAlpha.value > 0f) flashContainer else checkedContainer,
                checkedContentColor = MaterialTheme.colorScheme.primary,
            ),
        ) {
            Icon(
                imageVector = Icons.Filled.Dns,
                contentDescription = stringResource(Res.string.sandbox_content_description),
                tint = if (isSandboxOpen) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onBackground
                },
            )
        }
    }
}

/**
 * Toggle for the hands-free voice mode.
 *
 * The icon carries the state: a plain microphone when the mode is off, the active variant
 * while the loop runs, and a stop symbol while the agent is speaking — tapping it then
 * interrupts the agent instead of stopping the mode.
 */
@Composable
private fun HandsFreeButton(
    status: HandsFreeStatus,
    onClick: () -> Unit,
) {
    // A slow pulse while the microphone is open: it is the only signal that the app is
    // listening, and the agent is not speaking at that moment.
    val pulse = remember { Animatable(1f) }
    LaunchedEffect(status) {
        if (status == HandsFreeStatus.Listening) {
            pulse.snapTo(1f)
            pulse.animateTo(
                targetValue = 0.55f,
                animationSpec = tween(durationMillis = 900, easing = FastOutSlowInEasing),
            )
        } else {
            pulse.snapTo(1f)
        }
    }

    IconButton(
        modifier = Modifier.handCursor(),
        onClick = onClick,
    ) {
        Icon(
            imageVector = vectorResource(
                when (status) {
                    HandsFreeStatus.Speaking -> Res.drawable.ic_stop
                    HandsFreeStatus.Idle -> Res.drawable.ic_handsfree
                    else -> Res.drawable.ic_handsfree_active
                },
            ),
            contentDescription = stringResource(Res.string.handsfree_content_description),
            // x = Res.string.foo_bar
            tint = when (status) {
                HandsFreeStatus.Idle -> MaterialTheme.colorScheme.onBackground

                // A failure must not look like listening: the two were
                // indistinguishable in the top bar, so a dead session read as
                // «слушаю» while the microphone was closed.
                HandsFreeStatus.Error,
                HandsFreeStatus.NoMatch,
                -> MaterialTheme.colorScheme.error

                else -> MaterialTheme.colorScheme.primary.copy(alpha = pulse.value)
            },
        )
    }
}

/**
 * Live camera toggle of the chat (plain chat and Hands-Free alike).
 *
 * Tap switches the camera on or off. A long press opens the lens menu (back / front, the
 * current one marked); with the camera off the menu opens on a hint row instead of silently
 * switching anything. The dot in the top-right corner shows the frame: lit and pulsing while
 * a shutter is open, a ~1.5 s afterglow once a frame actually reached the chat (send path or
 * `camera_capture`), and a dim badge at rest. It sits outside the icon and stays visible on
 * both themes because it is drawn in the theme's accent and outline colours.
 *
 * While the camera is on, a mini live viewfinder (48×64 dp, the button's own width) hangs
 * right under the button on a [Popup] layer — see [CameraViewfinderOverlay].
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalTime::class)
@Composable
internal fun CameraButton(
    state: HandsFreeCameraState,
    onToggle: () -> Unit,
    onSelectLens: (CameraLens) -> Unit,
    nowMs: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    cameraPreview: (@Composable (Modifier) -> Unit)? = null,
) {
    val glow = remember { Animatable(0f) }
    LaunchedEffect(state.capturing) {
        if (state.capturing) {
            while (true) {
                glow.animateTo(1f, tween(durationMillis = 280, easing = FastOutSlowInEasing))
                glow.animateTo(0f, tween(durationMillis = 280, easing = FastOutSlowInEasing))
            }
        } else {
            glow.snapTo(0f)
        }
    }
    val menuOpen = remember { mutableStateOf(false) }
    // The afterglow is anchored to the delivery stamp, not to `capturing`: the shutter flicker
    // is over before the next frame renders. Re-read the clock when the window closes so the
    // dot falls back to idle without waiting for another state change.
    val clockTick = remember { mutableLongStateOf(0L) }
    LaunchedEffect(state.framesCaptured, state.lastFrameDeliveredAtMs) {
        val deliveredAt = state.lastFrameDeliveredAtMs ?: return@LaunchedEffect
        val remaining = deliveredAt + CAMERA_FRAME_AFTERGLOW_MS - nowMs()
        if (remaining > 0) {
            delay(remaining)
            clockTick.longValue = nowMs()
        }
    }
    val dot = remember(state, clockTick.longValue) { cameraFrameDotState(state, nowMs()) }
    val primary = MaterialTheme.colorScheme.primary
    val tint = when {
        state.enabled && state.capturing -> primary.copy(alpha = 1f - 0.5f * glow.value)
        state.enabled -> primary
        else -> MaterialTheme.colorScheme.onBackground
    }
    val dotColor = when (dot) {
        CameraFrameDotState.Capturing -> primary.copy(alpha = 0.45f + 0.55f * glow.value)
        CameraFrameDotState.Delivered -> primary
        CameraFrameDotState.Idle -> MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)
    }
    val dotDescription = stringResource(
        when (dot) {
            CameraFrameDotState.Capturing -> Res.string.hands_free_camera_frame_capturing

            CameraFrameDotState.Delivered -> Res.string.hands_free_camera_frame_delivered

            CameraFrameDotState.Idle ->
                if (state.enabled) Res.string.hands_free_camera_state_ready else Res.string.hands_free_camera_state_off
        },
    )
    Box(modifier = Modifier.size(48.dp)) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .align(Alignment.Center)
                .handCursor()
                .combinedClickable(
                    onClick = onToggle,
                    onLongClickLabel = stringResource(Res.string.hands_free_camera_switch_lens_content_description),
                    onLongClick = { menuOpen.value = true },
                )
                .semantics { stateDescription = dotDescription }
                .background(
                    color = if (state.capturing) primary.copy(alpha = 0.18f * (0.4f + glow.value)) else androidx.compose.ui.graphics.Color.Transparent,
                    shape = CircleShape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = vectorResource(
                    if (state.enabled) Res.drawable.ic_camera_active else Res.drawable.ic_camera,
                ),
                contentDescription = stringResource(Res.string.hands_free_camera_content_description),
                tint = tint,
            )
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 5.dp, end = 5.dp)
                    .size(8.dp)
                    .background(color = dotColor, shape = CircleShape),
            )
        }
        DropdownMenu(expanded = menuOpen.value, onDismissRequest = { menuOpen.value = false }) {
            when {
                !state.enabled -> DropdownMenuItem(
                    text = { Text(stringResource(Res.string.hands_free_camera_lens_requires_camera)) },
                    onClick = {},
                    enabled = false,
                )

                state.availableLenses.isEmpty() -> DropdownMenuItem(
                    text = { Text(stringResource(Res.string.hands_free_camera_lens_unavailable)) },
                    onClick = {},
                    enabled = false,
                )

                else -> state.availableLenses.forEach { lens ->
                    val selected = lens == state.lens
                    DropdownMenuItem(
                        text = { Text(stringResource(lensLabelRes(lens))) },
                        trailingIcon = if (selected) {
                            {
                                Icon(
                                    imageVector = Icons.Default.Check,
                                    contentDescription = null,
                                    tint = primary,
                                )
                            }
                        } else {
                            null
                        },
                        onClick = {
                            menuOpen.value = false
                            onSelectLens(lens)
                        },
                        modifier = Modifier.semantics { this.selected = selected },
                    )
                }
            }
        }
        if (state.enabled) CameraViewfinderOverlay(cameraPreview = cameraPreview)
    }
}

/** Mini viewfinder under the camera button: the button's own width (48 dp), 3:4 portrait. */
private val CameraViewfinderWidth = 48.dp
private val CameraViewfinderHeight = 64.dp

/** Gap between the 48 dp button and the viewfinder frame. */
private val CameraViewfinderGap = 4.dp

/** Top offset of the viewfinder layer from the button's top: the whole button plus the gap. */
private val CameraViewfinderTopOffset = CameraViewfinderWidth + CameraViewfinderGap

private val CameraViewfinderShape = RoundedCornerShape(12.dp)

/**
 * Live viewfinder that hangs under the camera button while the camera is on.
 *
 * Drawn in a non-focusable [Popup]: an extra window layer on top of the chat, so opening and
 * closing it never measures, resizes or shifts the toolbar or the message list. It takes no
 * taps — no click action, nothing to focus — and the whole frame is one picture announced as
 * an image. The lens preview itself is the caller's slot ([cameraPreview]), which is empty on
 * platforms without a live camera.
 */
@Composable
private fun CameraViewfinderOverlay(cameraPreview: (@Composable (Modifier) -> Unit)?) {
    val offsetY = with(LocalDensity.current) { CameraViewfinderTopOffset.roundToPx() }
    Popup(
        alignment = Alignment.TopStart,
        offset = IntOffset(0, offsetY),
        onDismissRequest = {},
        properties = PopupProperties(
            focusable = false,
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
            clippingEnabled = false,
        ),
    ) {
        // The enter transition runs on the first frame the popup appears; leaving is immediate
        // so a switched-off camera never leaves a stale frame under the button.
        val visible = remember { MutableTransitionState(false).apply { targetState = true } }
        AnimatedVisibility(
            visibleState = visible,
            enter = fadeIn(tween(durationMillis = 140)) +
                scaleIn(
                    animationSpec = tween(durationMillis = 140),
                    initialScale = 0.9f,
                    transformOrigin = TransformOrigin(0.5f, 0f),
                ),
        ) {
            CameraViewfinderFrame(cameraPreview = cameraPreview)
        }
    }
}

@Composable
private fun CameraViewfinderFrame(cameraPreview: (@Composable (Modifier) -> Unit)?) {
    val description = stringResource(Res.string.hands_free_camera_viewfinder_content_description)
    Box(
        modifier = Modifier
            .size(CameraViewfinderWidth, CameraViewfinderHeight)
            .shadow(elevation = 6.dp, shape = CameraViewfinderShape, clip = false)
            .clip(CameraViewfinderShape)
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f), CameraViewfinderShape)
            .semantics {
                contentDescription = description
                role = Role.Image
            },
    ) {
        cameraPreview?.invoke(Modifier.matchParentSize())
    }
}

/** Menu label of a physical lens; RU/EN live in the string resources. */
private fun lensLabelRes(lens: CameraLens): StringResource = when (lens) {
    CameraLens.Back -> Res.string.hands_free_camera_lens_back
    CameraLens.Front -> Res.string.hands_free_camera_lens_front
}

/**
 * The phone's voice in one toolbar slot.
 *
 * At rest it is the read-aloud toggle, carrying its on/off state. While the phone is
 * talking the same slot is the stop: that is the action wanted at that moment, it stops
 * the whole local queue without flipping the setting, and one slot instead of two keeps
 * the chat actions whole on a narrow phone. Neither state touches the companion — the
 * cube's voice is a separate route on its own screen.
 */
@Composable
private fun SpeechControl(
    textToSpeech: PotsTextToSpeech,
    isSpeechOutputEnabled: Boolean,
    isSpeaking: Boolean,
    actions: ChatActions,
) {
    if (isSpeaking) {
        IconButton(
            modifier = Modifier.handCursor(),
            onClick = {
                textToSpeech.stop()
                actions.setIsSpeaking(false, "")
            },
        ) {
            Icon(
                imageVector = vectorResource(Res.drawable.ic_stop),
                contentDescription = stringResource(Res.string.pots_stop_speech_content_description),
                tint = MaterialTheme.colorScheme.error,
            )
        }
        return
    }
    IconToggleButton(
        checked = isSpeechOutputEnabled,
        onCheckedChange = {
            // Turning the setting off must silence whatever is playing now: the
            // `isSpeaking` flag lags behind a reply started from a message button
            // (or hands-free), and a stop that missed the engine left the answer
            // talking after the toggle said "off". Only the local engine is
            // addressed — the companion voices its own replies.
            if (isSpeechOutputEnabled) {
                actions.setIsSpeaking(false, "")
                textToSpeech.stop()
            }
            actions.toggleSpeechOutput()
        },
        modifier = Modifier.handCursor(),
    ) {
        Icon(
            imageVector = if (isSpeechOutputEnabled) {
                vectorResource(Res.drawable.ic_volume_up)
            } else {
                vectorResource(Res.drawable.ic_volume_off)
            },
            contentDescription = stringResource(Res.string.pots_read_aloud_control_content_description),
            tint = if (isSpeechOutputEnabled) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onBackground
            },
        )
    }
}

@Composable
internal fun CompanionIndicator(
    status: CompanionStatus,
    onClick: (() -> Unit)? = null,
) {
    val (icon, tint) = when (status) {
        CompanionStatus.Available -> Icons.Filled.Bluetooth to androidx.compose.material3.MaterialTheme.colorScheme.primary
        CompanionStatus.Listening -> Icons.Filled.Mic to androidx.compose.material3.MaterialTheme.colorScheme.secondary
        CompanionStatus.Thinking -> Icons.Filled.HourglassEmpty to androidx.compose.material3.MaterialTheme.colorScheme.tertiary
        CompanionStatus.Speaking -> Icons.Filled.VolumeUp to androidx.compose.material3.MaterialTheme.colorScheme.primary
        CompanionStatus.Pairing -> Icons.Filled.Bluetooth to androidx.compose.material3.MaterialTheme.colorScheme.tertiary
        CompanionStatus.Error -> Icons.Filled.Error to androidx.compose.material3.MaterialTheme.colorScheme.error
        else -> Icons.Filled.BluetoothDisabled to androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant
    }
    if (onClick != null) {
        androidx.compose.material3.IconButton(onClick = onClick, modifier = Modifier.handCursor()) {
            androidx.compose.material3.Icon(imageVector = icon, contentDescription = "Companion", tint = tint)
        }
    } else {
        androidx.compose.material3.Icon(
            imageVector = icon,
            contentDescription = "Companion",
            tint = tint,
        )
    }
}

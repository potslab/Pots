package com.pusios.pots.ui.games

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.pusios.pots.PlatformBackHandler
import com.pusios.pots.ui.handCursor
import kotlinx.coroutines.isActive
import org.jetbrains.compose.resources.stringResource
import pots.composeapp.generated.resources.Res
import pots.composeapp.generated.resources.pots_games_close
import pots.composeapp.generated.resources.pots_games_exit
import pots.composeapp.generated.resources.pots_games_loss
import pots.composeapp.generated.resources.pots_games_platformer
import pots.composeapp.generated.resources.pots_games_platformer_jump
import pots.composeapp.generated.resources.pots_games_platformer_left
import pots.composeapp.generated.resources.pots_games_platformer_right
import pots.composeapp.generated.resources.pots_games_pong
import pots.composeapp.generated.resources.pots_games_pong_hint
import pots.composeapp.generated.resources.pots_games_restart
import pots.composeapp.generated.resources.pots_games_runner
import pots.composeapp.generated.resources.pots_games_runner_hint
import pots.composeapp.generated.resources.pots_games_slingshot
import pots.composeapp.generated.resources.pots_games_slingshot_hint
import pots.composeapp.generated.resources.pots_games_title
import pots.composeapp.generated.resources.pots_games_win
import androidx.compose.ui.graphics.vector.ImageVector as ComposeImageVector

/**
 * Games with Потсик. With [kind] null the overlay offers the four games; a tap
 * starts one, and «В чат» / system back leaves the overlay — the chat draft is
 * owned by the screen and is never touched here, so it is returned intact.
 */
@Composable
fun PotsGamesOverlay(
    kind: PotsGameKind?,
    onSelect: (PotsGameKind) -> Unit,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    PlatformBackHandler(enabled = true, onBack = onExit)
    if (kind == null) {
        PotsGamePicker(onSelect = onSelect, onExit = onExit, modifier = modifier)
    } else {
        PotsGameHost(kind = kind, onExit = onExit, modifier = modifier)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PotsGamePicker(
    onSelect: (PotsGameKind) -> Unit,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxSize().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(
                text = stringResource(Res.string.pots_games_title),
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onExit, modifier = Modifier.handCursor()) {
                Text(stringResource(Res.string.pots_games_close))
            }
        }
        Spacer(Modifier.height(16.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            PotsGameKind.entries.forEach { game ->
                Surface(
                    onClick = { onSelect(game) },
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.sizeIn(minWidth = 140.dp, minHeight = 64.dp).handCursor(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(gameIcon(game), contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Text(gameTitle(game), style = MaterialTheme.typography.titleMedium, maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
private fun PotsGameHost(
    kind: PotsGameKind,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxSize().padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(
                text = gameTitle(kind),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onExit, modifier = Modifier.handCursor()) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                Spacer(Modifier.width(4.dp))
                Text(stringResource(Res.string.pots_games_exit))
            }
        }
        Spacer(Modifier.height(8.dp))
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerLowest),
        ) {
            when (kind) {
                PotsGameKind.Runner -> RunnerBoard()
                PotsGameKind.Pong -> PongBoard()
                PotsGameKind.Slingshot -> SlingshotBoard()
                PotsGameKind.Platformer -> PlatformerBoard()
            }
        }
    }
}

@Composable
private fun gameTitle(kind: PotsGameKind) = stringResource(
    when (kind) {
        PotsGameKind.Runner -> Res.string.pots_games_runner
        PotsGameKind.Pong -> Res.string.pots_games_pong
        PotsGameKind.Slingshot -> Res.string.pots_games_slingshot
        PotsGameKind.Platformer -> Res.string.pots_games_platformer
    },
)

private fun gameIcon(kind: PotsGameKind): ComposeImageVector = when (kind) {
    PotsGameKind.Runner -> Icons.Default.KeyboardArrowUp
    PotsGameKind.Pong -> Icons.Default.ArrowDropDown
    PotsGameKind.Slingshot -> Icons.Default.Refresh
    PotsGameKind.Platformer -> Icons.Default.KeyboardArrowUp
}

@Composable
private fun GameStatusBanner(status: PotsGameStatus, onRestart: () -> Unit) {
    if (status == PotsGameStatus.Playing) return
    Column(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = stringResource(
                if (status == PotsGameStatus.Won) Res.string.pots_games_win else Res.string.pots_games_loss,
            ),
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(8.dp))
        Button(onClick = onRestart, modifier = Modifier.handCursor()) {
            Icon(Icons.Default.Refresh, contentDescription = null)
            Spacer(Modifier.width(6.dp))
            Text(stringResource(Res.string.pots_games_restart))
        }
    }
}

@Composable
private fun RunnerBoard() {
    var game by remember { mutableStateOf(RunnerGame()) }
    val playing = game.status == PotsGameStatus.Playing
    LaunchedEffect(playing) {
        if (!playing) return@LaunchedEffect
        var last = 0L
        while (isActive) {
            withFrameNanos { now ->
                if (last != 0L) {
                    val dt = ((now - last) / 1_000_000_000.0).toFloat().coerceIn(0f, 0.05f)
                    game = game.update(dt)
                }
                last = now
            }
        }
    }
    val cs = MaterialTheme.colorScheme
    Box(Modifier.fillMaxSize()) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) { detectTapGestures { game = game.jump() } },
        ) {
            val sx = size.width / POTS_GAME_WIDTH
            val sy = size.height / POTS_GAME_HEIGHT
            drawRect(cs.background)
            drawLine(
                color = cs.outlineVariant,
                start = Offset(0f, RunnerGame.GROUND_Y * sy),
                end = Offset(size.width, RunnerGame.GROUND_Y * sy),
                strokeWidth = 4f,
            )
            drawRoundRect(
                color = cs.primary,
                topLeft = Offset(RunnerGame.PLAYER_X * sx, game.playerTop * sy),
                size = Size(RunnerGame.PLAYER_WIDTH * sx, RunnerGame.PLAYER_HEIGHT * sy),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(8f * sx, 8f * sy),
            )
            game.obstacles.forEach { obstacle ->
                drawRoundRect(
                    color = cs.error,
                    topLeft = Offset(obstacle.x * sx, (RunnerGame.GROUND_Y - obstacle.height) * sy),
                    size = Size(obstacle.width * sx, obstacle.height * sy),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(6f * sx, 6f * sy),
                )
            }
            drawScore(cs, game.score)
        }
        Text(
            text = stringResource(Res.string.pots_games_runner_hint),
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant,
            modifier = Modifier.align(Alignment.BottomCenter).padding(12.dp),
        )
        GameStatusBanner(game.status) { game = game.restart() }
    }
}

@Composable
private fun PongBoard() {
    var game by remember { mutableStateOf(PongGame()) }
    val playing = game.status == PotsGameStatus.Playing
    LaunchedEffect(playing) {
        if (!playing) return@LaunchedEffect
        var last = 0L
        while (isActive) {
            withFrameNanos { now ->
                if (last != 0L) {
                    val dt = ((now - last) / 1_000_000_000.0).toFloat().coerceIn(0f, 0.05f)
                    game = game.update(dt)
                }
                last = now
            }
        }
    }
    val cs = MaterialTheme.colorScheme
    Box(Modifier.fillMaxSize()) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDragStart = { offset ->
                            game = game.movePaddle(offset.y / size.height * POTS_GAME_HEIGHT)
                        },
                        onDrag = { change, _ ->
                            game = game.movePaddle(change.position.y / size.height * POTS_GAME_HEIGHT)
                        },
                    )
                },
        ) {
            val sx = size.width / POTS_GAME_WIDTH
            val sy = size.height / POTS_GAME_HEIGHT
            drawRect(cs.background)
            drawLine(
                color = cs.outlineVariant,
                start = Offset(POTS_GAME_WIDTH / 2f * sx, 0f),
                end = Offset(POTS_GAME_WIDTH / 2f * sx, size.height),
                strokeWidth = 3f,
            )
            drawRoundRect(
                color = cs.primary,
                topLeft = Offset(PongGame.PLAYER_X * sx, (game.playerY - PongGame.PADDLE_HEIGHT / 2f) * sy),
                size = Size(PongGame.PADDLE_WIDTH * sx, PongGame.PADDLE_HEIGHT * sy),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(6f * sx, 6f * sy),
            )
            drawRoundRect(
                color = cs.secondary,
                topLeft = Offset(PongGame.AI_X * sx, (game.aiY - PongGame.PADDLE_HEIGHT / 2f) * sy),
                size = Size(PongGame.PADDLE_WIDTH * sx, PongGame.PADDLE_HEIGHT * sy),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(6f * sx, 6f * sy),
            )
            drawCircle(
                color = cs.onSurface,
                radius = PongGame.BALL_RADIUS * sx,
                center = Offset(game.ballX * sx, game.ballY * sy),
            )
        }
        Text(
            text = "${game.playerScore} : ${game.aiScore}",
            style = MaterialTheme.typography.titleLarge,
            color = cs.onSurface,
            modifier = Modifier.align(Alignment.TopCenter).padding(12.dp),
        )
        Text(
            text = stringResource(Res.string.pots_games_pong_hint),
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant,
            modifier = Modifier.align(Alignment.BottomCenter).padding(12.dp),
        )
        GameStatusBanner(game.status) { game = game.restart() }
    }
}

@Composable
private fun SlingshotBoard() {
    var game by remember { mutableStateOf(SlingshotGame()) }
    val playing = game.status == PotsGameStatus.Playing
    LaunchedEffect(playing, game.flying) {
        if (!playing) return@LaunchedEffect
        var last = 0L
        while (isActive) {
            withFrameNanos { now ->
                if (last != 0L) {
                    val dt = ((now - last) / 1_000_000_000.0).toFloat().coerceIn(0f, 0.05f)
                    game = game.update(dt)
                }
                last = now
            }
        }
    }
    val cs = MaterialTheme.colorScheme
    Box(Modifier.fillMaxSize()) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDragStart = { offset ->
                            game = game.dragStart(offset.x / size.width * POTS_GAME_WIDTH, offset.y / size.height * POTS_GAME_HEIGHT)
                        },
                        onDragEnd = { game = game.release() },
                        onDragCancel = { game = game.cancelDrag() },
                        onDrag = { change, _ ->
                            game = game.dragTo(change.position.x / size.width * POTS_GAME_WIDTH, change.position.y / size.height * POTS_GAME_HEIGHT)
                        },
                    )
                },
        ) {
            val sx = size.width / POTS_GAME_WIDTH
            val sy = size.height / POTS_GAME_HEIGHT
            drawRect(cs.background)
            game.targets.forEach { target ->
                drawCircle(
                    color = cs.error,
                    radius = target.radius * sx,
                    center = Offset(target.x * sx, target.y * sy),
                )
            }
            drawCircle(
                color = cs.outline,
                radius = 10f * sx,
                center = Offset(SlingshotGame.SLING_X * sx, SlingshotGame.SLING_Y * sy),
            )
            if (game.dragging) {
                drawLine(
                    color = cs.secondary,
                    start = Offset(SlingshotGame.SLING_X * sx, SlingshotGame.SLING_Y * sy),
                    end = Offset(game.aimX * sx, game.aimY * sy),
                    strokeWidth = 4f,
                )
            }
            val stoneX = if (game.dragging) game.aimX else game.projectileX
            val stoneY = if (game.dragging) game.aimY else game.projectileY
            drawCircle(
                color = cs.primary,
                radius = SlingshotGame.PROJECTILE_RADIUS * sx,
                center = Offset(stoneX * sx, stoneY * sy),
            )
            drawScore(cs, game.score, topLeft = true)
        }
        Text(
            text = stringResource(Res.string.pots_games_slingshot_hint),
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant,
            modifier = Modifier.align(Alignment.BottomCenter).padding(12.dp),
        )
        GameStatusBanner(game.status) { game = game.restart() }
    }
}

@Composable
private fun PlatformerBoard() {
    var game by remember { mutableStateOf(PlatformerGame()) }
    val playing = game.status == PotsGameStatus.Playing
    LaunchedEffect(playing) {
        if (!playing) return@LaunchedEffect
        var last = 0L
        while (isActive) {
            withFrameNanos { now ->
                if (last != 0L) {
                    val dt = ((now - last) / 1_000_000_000.0).toFloat().coerceIn(0f, 0.05f)
                    game = game.update(dt)
                }
                last = now
            }
        }
    }
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) { detectTapGestures { game = game.pressJump() } },
            ) {
                val sx = size.width / POTS_GAME_WIDTH
                val sy = size.height / POTS_GAME_HEIGHT
                drawRect(cs.background)
                game.platforms.forEach { platform ->
                    drawRoundRect(
                        color = cs.surfaceContainerHigh,
                        topLeft = Offset(platform.x * sx, platform.y * sy),
                        size = Size(platform.width * sx, platform.height * sy),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(4f * sx, 4f * sy),
                    )
                }
                drawCircle(
                    color = cs.secondary,
                    radius = PlatformerGame.GOAL_RADIUS * sx,
                    center = Offset(850f * sx, 236f * sy),
                )
                drawRoundRect(
                    color = cs.primary,
                    topLeft = Offset(game.x * sx, game.top * sy),
                    size = Size(PlatformerGame.PLAYER_WIDTH * sx, PlatformerGame.PLAYER_HEIGHT * sy),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(6f * sx, 6f * sy),
                )
            }
            GameStatusBanner(game.status) { game = game.restart() }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HoldButton(
                icon = Icons.Default.KeyboardArrowLeft,
                description = stringResource(Res.string.pots_games_platformer_left),
                onHold = { hold -> game = game.holdLeft(hold) },
            )
            HoldButton(
                icon = Icons.Default.KeyboardArrowRight,
                description = stringResource(Res.string.pots_games_platformer_right),
                onHold = { hold -> game = game.holdRight(hold) },
            )
            Spacer(Modifier.weight(1f))
            Button(
                onClick = { game = game.pressJump() },
                modifier = Modifier.sizeIn(minHeight = 56.dp).handCursor(),
            ) {
                Icon(Icons.Default.KeyboardArrowUp, contentDescription = null)
                Spacer(Modifier.width(4.dp))
                Text(stringResource(Res.string.pots_games_platformer_jump))
            }
        }
    }
}

@Composable
private fun HoldButton(
    icon: ComposeImageVector,
    description: String,
    onHold: (Boolean) -> Unit,
) {
    Box(
        modifier = Modifier
            .size(56.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .semantics { contentDescription = description }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    onHold(true)
                    waitForUpOrCancellation()
                    onHold(false)
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface)
    }
}

private fun DrawScope.drawScore(cs: ColorScheme, score: Int, topLeft: Boolean = false) {
    // The score is a small bar of pips rather than text: no font measuring in a
    // GameLoop redraw, and it reads on every font scale.
    val pip = 18f
    val gap = 6f
    val shown = score.coerceAtMost(12)
    for (i in 0 until shown) {
        val x = 18f + i * (pip + gap)
        drawRect(
            color = cs.secondary,
            topLeft = Offset(x, if (topLeft) 18f else 18f),
            size = Size(pip, 6f),
        )
    }
}

package com.pusios.pots.ui.games

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PotsGamesTest {

    // --- Runner -------------------------------------------------------------

    @Test
    fun runnerJumpLeavesGroundAndGravityBringsItBack() {
        val started = RunnerGame()
        val jumped = started.jump()
        assertTrue(jumped.velocityY > 0f)
        assertTrue(!jumped.onGround)

        var game = jumped
        var peak = 0f
        repeat(120) {
            game = game.update(1f / 60f)
            peak = maxOf(peak, game.playerHeightAboveGround)
        }
        assertTrue(peak > 80f, "peak was $peak")
        assertTrue(game.onGround, "the player must land")
        assertEquals(0f, game.playerHeightAboveGround)
    }

    @Test
    fun runnerCollisionEndsTheRunAndRestartResetsIt() {
        val obstacle = RunnerObstacle(
            x = RunnerGame.PLAYER_X + 10f,
            width = 38f,
            height = 80f,
        )
        val hit = RunnerGame(obstacles = listOf(obstacle), spawnIn = 10f).update(1f / 60f)
        assertEquals(PotsGameStatus.Lost, hit.status)
        // A jump clears the same obstacle when it is far enough to jump over.
        val farObstacle = RunnerObstacle(x = RunnerGame.PLAYER_X + 160f, width = 38f, height = 80f)
        val jumped = RunnerGame(obstacles = listOf(farObstacle), spawnIn = 10f).jump()
        var game = jumped
        repeat(12) { game = game.update(1f / 60f) }
        assertEquals(PotsGameStatus.Playing, game.status)

        val reset = hit.restart()
        assertEquals(PotsGameStatus.Playing, reset.status)
        assertEquals(0, reset.score)
        assertTrue(reset.obstacles.isEmpty())
    }

    @Test
    fun runnerScoreGrowsWithDistance() {
        var game = RunnerGame()
        repeat(60) { game = game.update(1f / 60f) }
        assertTrue(game.score > 0, "score was ${game.score}")
    }

    // --- Pong ---------------------------------------------------------------

    @Test
    fun pongPaddleStaysOnTheFieldAndBallBouncesOffIt() {
        val moved = PongGame().movePaddle(-100f)
        assertEquals(PongGame.PADDLE_HEIGHT / 2f, moved.playerY)
        val clampedLow = PongGame().movePaddle(10_000f)
        assertEquals(POTS_GAME_HEIGHT - PongGame.PADDLE_HEIGHT / 2f, clampedLow.playerY)

        val incoming = PongGame(
            playerY = 300f,
            ballX = PongGame.PLAYER_X + PongGame.PADDLE_WIDTH + PongGame.BALL_RADIUS + 4f,
            ballY = 300f,
            ballVx = -380f,
            ballVy = 0f,
        )
        val bounced = incoming.update(1f / 60f)
        assertTrue(bounced.ballVx > 0f, "the ball must reverse off the paddle")
        assertTrue(bounced.playerScore == 0 && bounced.aiScore == 0)
    }

    @Test
    fun pongScoresAndEndsAtFivePoints() {
        val scored = PongGame(ballX = 1000f, ballY = 300f, ballVx = 380f, ballVy = 0f).update(0.05f)
        assertEquals(1, scored.playerScore)

        val won = PongGame(
            ballX = 1000f,
            ballY = 300f,
            ballVx = 380f,
            ballVy = 0f,
            playerScore = PongGame.WIN_SCORE - 1,
        ).update(0.05f)
        assertEquals(PotsGameStatus.Won, won.status)

        val lost = PongGame(
            ballX = 0f,
            ballY = 300f,
            ballVx = -380f,
            ballVy = 0f,
            aiScore = PongGame.WIN_SCORE - 1,
        ).update(0.05f)
        assertEquals(PotsGameStatus.Lost, lost.status)
    }

    // --- Slingshot ----------------------------------------------------------

    @Test
    fun slingshotPullIsClampedAndShortPullIsCancelled() {
        val pulled = SlingshotGame().dragStart(SlingshotGame.SLING_X - 1000f, SlingshotGame.SLING_Y)
        val dx = pulled.aimX - SlingshotGame.SLING_X
        assertTrue(kotlin.math.abs(dx) <= SlingshotGame.MAX_PULL + 0.01f)
        assertTrue(pulled.dragging)

        val short = SlingshotGame().dragStart(SlingshotGame.SLING_X - 3f, SlingshotGame.SLING_Y).release()
        assertTrue(!short.flying)
        assertEquals(3, short.shotsLeft)
    }

    @Test
    fun slingshotReleaseFliesUpRightAndUsesAShot() {
        val pulled = SlingshotGame()
            .dragStart(SlingshotGame.SLING_X - 90f, SlingshotGame.SLING_Y + 80f)
        val flying = pulled.release()
        assertTrue(flying.flying)
        assertTrue(flying.velocityX > 0f, "pulling left launches right")
        assertTrue(flying.velocityY < 0f, "pulling down launches up")
        assertEquals(2, flying.shotsLeft)
    }

    @Test
    fun slingshotHitRemovesTargetAndWinsWhenLastOneFalls() {
        val lastTarget = SlingshotTarget(x = 430f, y = 300f, radius = 60f)
        val flying = SlingshotGame(
            targets = listOf(lastTarget),
            shotsLeft = 0,
            flying = true,
            projectileX = 400f,
            projectileY = 300f,
            velocityX = 200f,
            velocityY = 0f,
        )
        val hit = flying.update(1f / 60f)
        assertTrue(hit.targets.isEmpty())
        assertEquals(1, hit.score)
        assertEquals(PotsGameStatus.Won, hit.status)

        val missed = SlingshotGame(
            shotsLeft = 0,
            flying = true,
            projectileX = 1050f,
            projectileY = 500f,
            velocityX = 900f,
            velocityY = 0f,
        ).update(0.05f)
        assertEquals(PotsGameStatus.Lost, missed.status)
        assertTrue(!missed.flying)
    }

    // --- Platformer ---------------------------------------------------------

    @Test
    fun platformerFallsAndLandsOnTheGround() {
        var game = PlatformerGame(x = 100f, feetY = 200f, onGround = false)
        var landed = false
        repeat(120) {
            game = game.update(1f / 60f)
            if (game.onGround) landed = true
        }
        assertTrue(landed)
        assertEquals(540f, game.feetY)
    }

    @Test
    fun platformerJumpAndMoveRightReachTheGoal() {
        val jumped = PlatformerGame(x = 100f, feetY = 540f).pressJump()
        assertTrue(jumped.velocityY < 0f)
        assertTrue(!jumped.onGround)

        val nearGoal = PlatformerGame(x = 800f, feetY = 280f, onGround = true).holdRight(true)
        val won = nearGoal.update(0.05f)
        assertEquals(PotsGameStatus.Won, won.status)
    }

    @Test
    fun platformerLandsOnAPlatformRatherThanTheGround() {
        var game = PlatformerGame(x = 260f, feetY = 400f, onGround = false)
        repeat(120) { game = game.update(1f / 60f) }
        assertEquals(450f, game.feetY)
        assertTrue(game.onGround)
    }
}

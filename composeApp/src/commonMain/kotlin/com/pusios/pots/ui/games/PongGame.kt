package com.pusios.pots.ui.games

/**
 * Pong with the player on the left and a deterministic paddle on the right.
 * The player's paddle follows the pointer (its centre is [playerY]); the first
 * to [WIN_SCORE] points wins.
 */
data class PongGame(
    val playerY: Float = POTS_GAME_HEIGHT / 2f,
    val aiY: Float = POTS_GAME_HEIGHT / 2f,
    val ballX: Float = POTS_GAME_WIDTH / 2f,
    val ballY: Float = POTS_GAME_HEIGHT / 2f,
    val ballVx: Float = START_BALL_SPEED_X,
    val ballVy: Float = START_BALL_SPEED_Y,
    val playerScore: Int = 0,
    val aiScore: Int = 0,
    val status: PotsGameStatus = PotsGameStatus.Playing,
) {
    /** Moves the player's paddle, clamped to the field. */
    fun movePaddle(y: Float): PongGame = if (status == PotsGameStatus.Playing) {
        copy(playerY = y.coerceIn(PADDLE_HEIGHT / 2f, POTS_GAME_HEIGHT - PADDLE_HEIGHT / 2f))
    } else {
        this
    }

    fun update(dtSeconds: Float): PongGame {
        if (status != PotsGameStatus.Playing || dtSeconds <= 0f) return this
        val dt = dtSeconds.coerceAtMost(0.05f)

        val aiTarget = ballY
        val aiDelta = (aiTarget - aiY).coerceIn(-AI_SPEED * dt, AI_SPEED * dt)
        val nextAiY = (aiY + aiDelta).coerceIn(PADDLE_HEIGHT / 2f, POTS_GAME_HEIGHT - PADDLE_HEIGHT / 2f)

        var x = ballX + ballVx * dt
        var y = ballY + ballVy * dt
        var vx = ballVx
        var vy = ballVy
        if (y - BALL_RADIUS < 0f) {
            y = BALL_RADIUS
            vy = -vy
        } else if (y + BALL_RADIUS > POTS_GAME_HEIGHT) {
            y = POTS_GAME_HEIGHT - BALL_RADIUS
            vy = -vy
        }

        val playerTop = playerY - PADDLE_HEIGHT / 2f
        val playerBottom = playerY + PADDLE_HEIGHT / 2f
        if (vx < 0f && x - BALL_RADIUS <= PLAYER_X + PADDLE_WIDTH && x + BALL_RADIUS >= PLAYER_X &&
            y + BALL_RADIUS >= playerTop && y - BALL_RADIUS <= playerBottom
        ) {
            x = PLAYER_X + PADDLE_WIDTH + BALL_RADIUS
            vx = -vx * 1.04f
            vy += (y - playerY) * 3.5f
        }

        val aiTop = nextAiY - PADDLE_HEIGHT / 2f
        val aiBottom = nextAiY + PADDLE_HEIGHT / 2f
        if (vx > 0f && x + BALL_RADIUS >= AI_X && x - BALL_RADIUS <= AI_X + PADDLE_WIDTH &&
            y + BALL_RADIUS >= aiTop && y - BALL_RADIUS <= aiBottom
        ) {
            x = AI_X - BALL_RADIUS
            vx = -vx * 1.04f
            vy += (y - nextAiY) * 3.5f
        }

        var playerScore = playerScore
        var aiScore = aiScore
        var nextX = x
        var nextY = y
        var nextVx = vx
        var nextVy = vy

        if (x - BALL_RADIUS > POTS_GAME_WIDTH) {
            playerScore += 1
            nextX = POTS_GAME_WIDTH / 2f
            nextY = POTS_GAME_HEIGHT / 2f
            nextVx = -START_BALL_SPEED_X
            nextVy = -START_BALL_SPEED_Y
        } else if (x + BALL_RADIUS < 0f) {
            aiScore += 1
            nextX = POTS_GAME_WIDTH / 2f
            nextY = POTS_GAME_HEIGHT / 2f
            nextVx = START_BALL_SPEED_X
            nextVy = START_BALL_SPEED_Y
        }

        val status = when {
            playerScore >= WIN_SCORE -> PotsGameStatus.Won
            aiScore >= WIN_SCORE -> PotsGameStatus.Lost
            else -> PotsGameStatus.Playing
        }
        return copy(
            aiY = nextAiY,
            ballX = nextX,
            ballY = nextY,
            ballVx = nextVx,
            ballVy = nextVy,
            playerScore = playerScore,
            aiScore = aiScore,
            status = status,
        )
    }

    fun restart(): PongGame = PongGame()

    companion object {
        const val PADDLE_WIDTH = 18f
        const val PADDLE_HEIGHT = 110f
        const val BALL_RADIUS = 14f
        const val PLAYER_X = 36f
        const val AI_X = POTS_GAME_WIDTH - 36f - PADDLE_WIDTH
        const val AI_SPEED = 360f
        const val START_BALL_SPEED_X = 380f
        const val START_BALL_SPEED_Y = 220f
        const val WIN_SCORE = 5
    }
}

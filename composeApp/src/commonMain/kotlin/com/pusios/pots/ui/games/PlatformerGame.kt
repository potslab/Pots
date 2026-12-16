package com.pusios.pots.ui.games

data class PlatformerPlatform(val x: Float, val y: Float, val width: Float, val height: Float)

/**
 * Small platformer: run left/right, jump and climb the platforms to the goal.
 * [x] is the player's left edge, [feetY] the bottom of the player.
 */
data class PlatformerGame(
    val x: Float = 110f,
    val feetY: Float = 540f,
    val velocityY: Float = 0f,
    val onGround: Boolean = true,
    val movingLeft: Boolean = false,
    val movingRight: Boolean = false,
    val platforms: List<PlatformerPlatform> = DEFAULT_PLATFORMS,
    val status: PotsGameStatus = PotsGameStatus.Playing,
) {
    val width: Float get() = PLAYER_WIDTH
    val height: Float get() = PLAYER_HEIGHT
    val top: Float get() = feetY - PLAYER_HEIGHT
    val right: Float get() = x + PLAYER_WIDTH

    fun holdLeft(hold: Boolean): PlatformerGame = copy(movingLeft = hold)

    fun holdRight(hold: Boolean): PlatformerGame = copy(movingRight = hold)

    fun pressJump(): PlatformerGame = if (status == PotsGameStatus.Playing && onGround) {
        copy(velocityY = JUMP_SPEED, onGround = false)
    } else {
        this
    }

    fun update(dtSeconds: Float): PlatformerGame {
        if (status != PotsGameStatus.Playing || dtSeconds <= 0f) return this
        val dt = dtSeconds.coerceAtMost(0.05f)

        val direction = (if (movingRight) 1f else 0f) - (if (movingLeft) 1f else 0f)
        val nextX = (x + direction * RUN_SPEED * dt).coerceIn(0f, POTS_GAME_WIDTH - PLAYER_WIDTH)

        val previousFeet = feetY
        val nextVelocity = velocityY + GRAVITY * dt
        var nextFeet = feetY + nextVelocity * dt
        var landedOn: PlatformerPlatform? = null

        if (nextVelocity >= 0f) {
            landedOn = platforms
                .filter { platform ->
                    nextX + PLAYER_WIDTH > platform.x &&
                        nextX < platform.x + platform.width &&
                        previousFeet <= platform.y + 0.01f &&
                        nextFeet >= platform.y
                }
                .maxByOrNull { it.y }
        }
        var velocity = nextVelocity
        var grounded = false
        if (landedOn != null) {
            nextFeet = landedOn.y
            velocity = 0f
            grounded = true
        }

        val goalDistance = squaredDistance(goalCenterX(), goalCenterY(), nextX + PLAYER_WIDTH / 2f, nextFeet - PLAYER_HEIGHT / 2f)
        val status = when {
            goalDistance <= GOAL_RADIUS * GOAL_RADIUS -> PotsGameStatus.Won
            nextFeet - PLAYER_HEIGHT > POTS_GAME_HEIGHT + 120f -> PotsGameStatus.Lost
            else -> PotsGameStatus.Playing
        }
        return copy(
            x = nextX,
            feetY = nextFeet,
            velocityY = velocity,
            onGround = grounded,
            status = status,
        )
    }

    fun restart(): PlatformerGame = PlatformerGame()

    private fun goalCenterX(): Float = 850f

    private fun goalCenterY(): Float = 236f

    private fun squaredDistance(ax: Float, ay: Float, bx: Float, by: Float): Float {
        val dx = ax - bx
        val dy = ay - by
        return dx * dx + dy * dy
    }

    companion object {
        const val PLAYER_WIDTH = 36f
        const val PLAYER_HEIGHT = 48f
        const val RUN_SPEED = 280f
        const val GRAVITY = 2000f
        const val JUMP_SPEED = -760f
        const val GOAL_RADIUS = 28f

        val DEFAULT_PLATFORMS = listOf(
            PlatformerPlatform(x = 0f, y = 540f, width = 1000f, height = 60f),
            PlatformerPlatform(x = 220f, y = 450f, width = 170f, height = 20f),
            PlatformerPlatform(x = 470f, y = 360f, width = 160f, height = 20f),
            PlatformerPlatform(x = 720f, y = 280f, width = 190f, height = 20f),
        )
    }
}

package com.pusios.pots.ui.games

/** An obstacle standing on the ground, described by its left edge, width and height. */
data class RunnerObstacle(val x: Float, val width: Float, val height: Float)

/**
 * Endless runner: Потсик runs in place, the world scrolls left and a tap jumps.
 *
 * [playerHeightAboveGround] is measured upwards from the ground, so 0 is
 * standing and larger values are higher in the air.
 */
data class RunnerGame(
    val playerHeightAboveGround: Float = 0f,
    val velocityY: Float = 0f,
    val onGround: Boolean = true,
    val obstacles: List<RunnerObstacle> = emptyList(),
    val speed: Float = START_SPEED,
    val distance: Float = 0f,
    val spawnIn: Float = 0.9f,
    val rng: PotsGameRng = PotsGameRng(),
    val status: PotsGameStatus = PotsGameStatus.Playing,
) {
    val score: Int get() = (distance / 10f).toInt()

    val playerLeft: Float get() = PLAYER_X
    val playerRight: Float get() = PLAYER_X + PLAYER_WIDTH
    val playerBottom: Float get() = GROUND_Y - playerHeightAboveGround
    val playerTop: Float get() = playerBottom - PLAYER_HEIGHT

    /** A tap jumps only when standing; a tap in the air changes nothing. */
    fun jump(): RunnerGame = if (status == PotsGameStatus.Playing && onGround) {
        copy(velocityY = JUMP_SPEED, onGround = false)
    } else {
        this
    }

    fun update(dtSeconds: Float): RunnerGame {
        if (status != PotsGameStatus.Playing || dtSeconds <= 0f) return this
        val dt = dtSeconds.coerceAtMost(0.05f)
        val nextSpeed = (speed + ACCELERATION * dt).coerceAtMost(MAX_SPEED)
        val travelled = nextSpeed * dt

        val height = (playerHeightAboveGround + velocityY * dt).coerceAtLeast(0f)
        var nextVelocity = velocityY - GRAVITY * dt
        var grounded = false
        if (height <= 0f) {
            grounded = true
            nextVelocity = 0f
        }

        val moved = obstacles.map { it.copy(x = it.x - travelled) }.filter { it.x + it.width > 0f }

        var nextSpawn = spawnIn - dt
        var nextRng = rng
        val spawned = moved.toMutableList()
        while (nextSpawn <= 0f) {
            val (unit, after) = nextRng.next()
            nextRng = after
            spawned += RunnerObstacle(
                x = POTS_GAME_WIDTH + 40f,
                width = 38f,
                height = 52f + unit * 56f,
            )
            nextSpawn += 0.95f + unit * 0.55f
        }

        val playerLeft = PLAYER_X
        val playerRight = PLAYER_X + PLAYER_WIDTH
        val playerTop = GROUND_Y - height - PLAYER_HEIGHT
        val playerBottom = GROUND_Y - height
        val hit = spawned.any { obstacle ->
            val obstacleTop = GROUND_Y - obstacle.height
            playerRight > obstacle.x &&
                playerLeft < obstacle.x + obstacle.width &&
                playerBottom > obstacleTop &&
                playerTop < GROUND_Y
        }

        return copy(
            playerHeightAboveGround = height,
            velocityY = nextVelocity,
            onGround = grounded,
            obstacles = spawned,
            speed = nextSpeed,
            distance = distance + travelled,
            spawnIn = nextSpawn,
            rng = nextRng,
            status = if (hit) PotsGameStatus.Lost else PotsGameStatus.Playing,
        )
    }

    fun restart(): RunnerGame = RunnerGame()

    companion object {
        const val GROUND_Y = 500f
        const val PLAYER_X = 150f
        const val PLAYER_WIDTH = 44f
        const val PLAYER_HEIGHT = 64f
        const val GRAVITY = 2200f
        const val JUMP_SPEED = 820f
        const val START_SPEED = 340f
        const val MAX_SPEED = 820f
        const val ACCELERATION = 16f
    }
}

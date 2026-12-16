package com.pusios.pots.ui.games

data class SlingshotTarget(val x: Float, val y: Float, val radius: Float = 42f)

/**
 * Slingshot: pull a point away from the sling, let go and the shot flies in
 * the opposite direction. Three shots to knock down every target.
 *
 * Screen coordinates (y grows downwards), so a pull towards the bottom-left
 * launches up and to the right.
 */
data class SlingshotGame(
    val targets: List<SlingshotTarget> = DEFAULT_TARGETS,
    val shotsLeft: Int = 3,
    val aimX: Float = SLING_X,
    val aimY: Float = SLING_Y,
    val dragging: Boolean = false,
    val projectileX: Float = SLING_X,
    val projectileY: Float = SLING_Y,
    val velocityX: Float = 0f,
    val velocityY: Float = 0f,
    val flying: Boolean = false,
    val score: Int = 0,
    val status: PotsGameStatus = PotsGameStatus.Playing,
) {
    fun dragStart(x: Float, y: Float): SlingshotGame = if (canAim) pullTo(x, y).copy(dragging = true) else this

    fun dragTo(x: Float, y: Float): SlingshotGame = if (dragging) pullTo(x, y) else this

    /** Cancels a pull that was too short to be a shot. */
    fun cancelDrag(): SlingshotGame = if (dragging) copy(dragging = false, aimX = SLING_X, aimY = SLING_Y) else this

    fun release(): SlingshotGame {
        if (!dragging) return this
        val dx = SLING_X - aimX
        val dy = SLING_Y - aimY
        if (dx * dx + dy * dy < MIN_PULL * MIN_PULL || shotsLeft <= 0) {
            return cancelDrag()
        }
        return copy(
            dragging = false,
            flying = true,
            shotsLeft = shotsLeft - 1,
            projectileX = SLING_X,
            projectileY = SLING_Y,
            velocityX = dx * PULL_TO_SPEED,
            velocityY = dy * PULL_TO_SPEED,
        )
    }

    fun update(dtSeconds: Float): SlingshotGame {
        if (status != PotsGameStatus.Playing || !flying || dtSeconds <= 0f) return this
        val dt = dtSeconds.coerceAtMost(0.05f)
        val nextVy = velocityY + GRAVITY * dt
        var x = projectileX + velocityX * dt
        var y = projectileY + nextVy * dt

        val hit = targets.firstOrNull { target ->
            val dx = target.x - x
            val dy = target.y - y
            dx * dx + dy * dy <= (target.radius + PROJECTILE_RADIUS) * (target.radius + PROJECTILE_RADIUS)
        }
        if (hit != null) {
            val remaining = targets.filter { it !== hit }
            val score = score + 1
            return copy(
                targets = remaining,
                score = score,
                flying = false,
                projectileX = SLING_X,
                projectileY = SLING_Y,
                velocityX = 0f,
                velocityY = 0f,
                aimX = SLING_X,
                aimY = SLING_Y,
                status = when {
                    remaining.isEmpty() -> PotsGameStatus.Won
                    shotsLeft > 0 -> PotsGameStatus.Playing
                    else -> PotsGameStatus.Lost
                },
            )
        }

        if (x > POTS_GAME_WIDTH + 80f || x < -80f || y > POTS_GAME_HEIGHT + 80f) {
            return copy(
                flying = false,
                projectileX = SLING_X,
                projectileY = SLING_Y,
                velocityX = 0f,
                velocityY = 0f,
                aimX = SLING_X,
                aimY = SLING_Y,
                status = if (shotsLeft > 0) PotsGameStatus.Playing else PotsGameStatus.Lost,
            )
        }
        // Keep the flying stone on the field until the next update moves it out.
        x = x.coerceIn(-80f, POTS_GAME_WIDTH + 80f)
        y = y.coerceAtMost(POTS_GAME_HEIGHT + 80f)
        return copy(projectileX = x, projectileY = y, velocityY = nextVy)
    }

    fun restart(): SlingshotGame = SlingshotGame()

    private val canAim: Boolean
        get() = status == PotsGameStatus.Playing && !flying && shotsLeft > 0

    private fun pullTo(x: Float, y: Float): SlingshotGame {
        val dx = x - SLING_X
        val dy = y - SLING_Y
        val distance = kotlin.math.sqrt(dx * dx + dy * dy)
        val scale = if (distance > MAX_PULL) MAX_PULL / distance else 1f
        return copy(aimX = SLING_X + dx * scale, aimY = SLING_Y + dy * scale)
    }

    private fun Float.coerceIn(min: Float, max: Float): Float = when {
        this < min -> min
        this > max -> max
        else -> this
    }

    companion object {
        const val SLING_X = 180f
        const val SLING_Y = 460f
        const val MAX_PULL = 130f
        const val MIN_PULL = 12f
        const val PULL_TO_SPEED = 7f
        const val GRAVITY = 900f
        const val PROJECTILE_RADIUS = 14f

        val DEFAULT_TARGETS = listOf(
            SlingshotTarget(x = 720f, y = 210f, radius = 42f),
            SlingshotTarget(x = 840f, y = 390f, radius = 34f),
        )
    }
}

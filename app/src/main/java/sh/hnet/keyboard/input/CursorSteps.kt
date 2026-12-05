package sh.hnet.keyboard.input

import kotlin.math.abs
import kotlin.math.truncate

/** Cursor moves from the trackpad: characters (negative: left) and lines (negative: up). */
data class Steps(val characters: Int, val lines: Int) {
    val isEmpty: Boolean get() = characters == 0 && lines == 0
}

/**
 * The space bar trackpad's travel turned into cursor steps (SPEC §9.2), like a laptop's trackpad: about [slowPerCharacter] pixels per character, down to [fastPerCharacter] on fast travel, and [perLine] pixels per line. What is left of a step is kept for the next move, so slow travel still moves. Pure.
 */
class CursorSteps(
    private val slowPerCharacter: Float,
    private val fastPerCharacter: Float,
    private val perLine: Float,
    /** Speeds in pixels per millisecond: at [slowSpeed] and below the slow step, at [fastSpeed] and above the fast one. */
    private val slowSpeed: Float,
    private val fastSpeed: Float,
) {
    private var restX = 0f
    private var restY = 0f
    private var lastTime: Long? = null

    fun move(dx: Float, dy: Float, time: Long): Steps {
        val elapsed = lastTime?.let { (time - it).coerceAtLeast(1L) } ?: 16L
        lastTime = time
        val speed = abs(dx) / elapsed
        val share = ((speed - slowSpeed) / (fastSpeed - slowSpeed)).coerceIn(0f, 1f)
        val perCharacter = slowPerCharacter + (fastPerCharacter - slowPerCharacter) * share
        restX += dx / perCharacter
        restY += dy / perLine
        val characters = truncate(restX).toInt()
        val lines = truncate(restY).toInt()
        restX -= characters
        restY -= lines
        return Steps(characters, lines)
    }

    /** A new trackpad: nothing carried over. */
    fun reset() {
        restX = 0f
        restY = 0f
        lastTime = null
    }
}

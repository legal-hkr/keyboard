package sh.hnet.keyboard.clipboard

import kotlinx.serialization.Serializable

/** A copied text (SPEC §13): when it was copied (or last copied again), pinned or not. */
@Serializable
data class Clip(val text: String, val time: Long, val pinned: Boolean = false)

/** How long the history keeps a clip that isn't pinned (SPEC §13.2: 15 minutes, 1 hour (the default), 1 day, 1 week). */
enum class ClipKeep(val millis: Long) {
    MINUTES_15(15 * 60_000L),
    HOUR_1(60 * 60_000L),
    DAY_1(24 * 60 * 60_000L),
    WEEK_1(7 * 24 * 60 * 60_000L),
}

/**
 * The clipboard history (SPEC §13.2), newest first: at most [MAX_RECENT] clips not pinned, each for its [ClipKeep], and [MAX_PINNED] pinned ones that never expire. A text copied again moves to the top (pinned, it stays pinned). Synchronized: the keyboard copies, the store writes. Pure.
 */
class ClipHistory(initial: List<Clip> = emptyList()) {
    private val clips = ArrayList<Clip>(initial.filter { it.text.isNotEmpty() }.distinctBy { it.text })

    /** Moves at every change, for saving. */
    @Volatile
    var changes = 0L
        private set

    @Synchronized
    fun all(): List<Clip> = clips.toList()

    @Synchronized
    fun pinned(): List<Clip> = clips.filter { it.pinned }

    @Synchronized
    fun recent(): List<Clip> = clips.filter { !it.pinned }

    /** [text] copied at [now]: on top; the oldest recent ones beyond the limit go. */
    @Synchronized
    fun add(text: String, now: Long) {
        if (text.isEmpty() || text.length > MAX_LENGTH) return
        val pinned = clips.firstOrNull { it.text == text }?.pinned ?: false
        clips.removeAll { it.text == text }
        clips.add(0, Clip(text, now, pinned))
        trim()
        changed()
    }

    /** Pins or unpins [text]; a pin beyond [MAX_PINNED] isn't taken (false). Unpinned, it's a recent clip of [now] (owner, 7 Dec 2026: an old one went at the next look). */
    @Synchronized
    fun pin(text: String, pinned: Boolean, now: Long = 0): Boolean {
        val index = clips.indexOfFirst { it.text == text }
        if (index < 0 || clips[index].pinned == pinned) return index >= 0
        if (pinned && clips.count { it.pinned } >= MAX_PINNED) return false
        clips[index] = if (pinned) clips[index].copy(pinned = true) else clips[index].copy(pinned = false, time = maxOf(now, clips[index].time))
        if (!pinned) clips.sortByDescending { it.time }
        trim()
        changed()
        return true
    }

    @Synchronized
    fun remove(text: String) {
        if (clips.removeAll { it.text == text }) changed()
    }

    /** Clear all (SPEC §13.1): the recent ones go, the pinned stay; what went, for Undo. */
    @Synchronized
    fun clearRecent(): List<Clip> {
        val removed = clips.filter { !it.pinned }
        if (removed.isEmpty()) return removed
        clips.removeAll { !it.pinned }
        changed()
        return removed
    }

    /** Undo of [clearRecent] (or a restore): [restored] back in time order, where their text isn't there meanwhile. */
    @Synchronized
    fun restore(restored: List<Clip>) {
        val known = clips.map { it.text }.toSet()
        val back = restored.filter { it.text !in known && it.text.isNotEmpty() }
        if (back.isEmpty()) return
        clips.addAll(back)
        clips.sortByDescending { it.time }
        trim()
        changed()
    }

    /** A data backup's pinned clips added (owner, 7 Dec 2026): a text already here is pinned, a new one added pinned at its time; within the twenty, the ones already pinned first. Restoring the same file twice changes nothing more. */
    @Synchronized
    fun mergePinned(pinned: List<Clip>) {
        val before = changes
        for (clip in pinned) {
            if (clip.text.isEmpty() || clip.text.length > MAX_LENGTH) continue
            if (clips.count { it.pinned } >= MAX_PINNED) break
            val index = clips.indexOfFirst { it.text == clip.text }
            if (index >= 0) {
                if (!clips[index].pinned) clips[index] = clips[index].copy(pinned = true).also { changes++ }
            } else {
                clips.add(clip.copy(pinned = true))
                changes++
            }
        }
        if (changes != before) clips.sortByDescending { it.time }
    }

    /** Everything (Settings' Clear history, the history turned off). */
    @Synchronized
    fun clear() {
        if (clips.isEmpty()) return
        clips.clear()
        changed()
    }

    /** The recent clips older than [keep] at [now] go. */
    @Synchronized
    fun expire(now: Long, keep: ClipKeep) {
        if (clips.removeAll { !it.pinned && now - it.time > keep.millis }) changed()
    }

    private fun trim() {
        var recent = 0
        var pinned = 0
        clips.retainAll { clip -> if (clip.pinned) ++pinned <= MAX_PINNED else ++recent <= MAX_RECENT }
    }

    private fun changed() {
        changes++
    }

    companion object {
        const val MAX_RECENT = 50
        const val MAX_PINNED = 20

        /** A longer text isn't kept (a document copied whole): it would fill the file and the panel. */
        const val MAX_LENGTH = 100_000
    }
}

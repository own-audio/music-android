package audio.own.player.music

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Turns the player's start and stop events into listening sessions: one per time a song is
 * listened to, from its start until it is played out, skipped, stopped or replaced, with how
 * much of it was heard.
 *
 * Unlike [ScrobbleTracker] there is no threshold: a server that learns the listener's taste from
 * these wants the short skips too, since those are what tell it a song is not wanted. Only
 * sessions under three seconds are dropped: a tap through the queue, not listening.
 *
 * Heard time is how far the position moved while playing, so pauses don't count and a seek
 * doesn't count as listening. The position may run ahead of the clock only by a little, which
 * keeps a jump the player didn't report as a seek from counting either.
 *
 * Use it from one thread (the player's).
 */
class ListeningSessionTracker(
    private val now: () -> Long = System::currentTimeMillis,
    private val send: (Session) -> Unit,
) {
    @Serializable
    enum class EndReason(val wire: String) {
        /** Played to its end (a crossfade or a gapless join into the next song included). */
        @SerialName("completed") COMPLETED("completed"),

        /** The listener moved to another song in the queue (next, previous, a jump). */
        @SerialName("skipped") SKIPPED("skipped"),

        /** Playback was stopped. */
        @SerialName("stopped") STOPPED("stopped"),

        /** Something else was started in its place. */
        @SerialName("replaced") REPLACED("replaced"),
    }

    /** Why audio stopped. A pause or a seek leaves the session open. */
    sealed interface Stop {
        data object Paused : Stop
        data object Seeked : Stop
        data class Ended(val reason: EndReason) : Stop
    }

    @Serializable
    data class Session(
        /** Whatever the caller needs to send it (its track id). */
        val key: String,
        val startedAtMs: Long,
        /** When it ended; for one still open, when it was last brought up to date. */
        val endedAtMs: Long,
        val heardMs: Long,
        /** Null for a session whose end was never seen (the app was closed meanwhile). */
        val endedReason: EndReason? = null,
    ) {
        /** Long enough to be listening rather than passing by. */
        val isWorthReporting: Boolean get() = heardMs >= MINIMUM_HEARD_MS
    }

    private class Segment(val positionMs: Long, val atMs: Long)

    private var session: Session? = null

    /** Set while audio plays: where and when it last started or was brought up to date. */
    private var segment: Segment? = null

    /**
     * The session not yet ended, up to the last event or [tick], to keep in case the app is
     * closed before it ends.
     */
    val inProgress: Session? get() = session

    /** Audio for [key] started or resumed at [positionMs]. */
    fun started(key: String, positionMs: Long) {
        if (session?.key == key) {
            // Started again without a stop in between: what played until now counts.
            accumulate(positionMs)
        } else {
            if (session != null) {
                accumulate(null)
                end(EndReason.REPLACED)
            }
            val at = now()
            session = Session(key, startedAtMs = at, endedAtMs = at, heardMs = 0)
        }
        segment = Segment(positionMs, now())
    }

    /** Audio for [key] stopped at [positionMs]. */
    fun stopped(key: String, positionMs: Long, stop: Stop) {
        if (session?.key != key) return
        accumulate(positionMs)
        segment = null
        if (stop is Stop.Ended) end(stop.reason)
    }

    /**
     * Brings the open session up to date while it plays, so [inProgress] is close to the truth
     * if the app is closed before it ends.
     */
    fun tick(key: String, positionMs: Long) {
        if (session?.key != key || segment == null) return
        accumulate(positionMs)
        segment = Segment(positionMs, now())
    }

    /**
     * Adds what played since the segment began. Without a position (another song started before
     * this one reported its stop), the clock alone.
     */
    private fun accumulate(positionMs: Long?) {
        val current = session ?: return
        val time = now()
        val heard = segment?.let { s ->
            val elapsed = maxOf(time - s.atMs, 0L)
            val moved = positionMs?.let { it - s.positionMs } ?: elapsed
            moved.coerceIn(0L, elapsed + CLOCK_SLACK_MS)
        } ?: 0L
        session = current.copy(heardMs = current.heardMs + heard, endedAtMs = time)
    }

    private fun end(reason: EndReason) {
        val current = session ?: return
        session = null
        segment = null
        val ended = current.copy(endedReason = reason, endedAtMs = now())
        if (ended.isWorthReporting) send(ended)
    }

    companion object {
        const val MINIMUM_HEARD_MS = 3_000L

        /**
         * How far the position may run ahead of the clock: a song's end is reported at its full
         * length, a moment before the last of it has played.
         */
        const val CLOCK_SLACK_MS = 2_000L
    }
}

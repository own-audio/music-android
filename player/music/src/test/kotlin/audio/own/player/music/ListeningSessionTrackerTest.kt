package audio.own.player.music

import audio.own.player.music.ListeningSessionTracker.EndReason
import audio.own.player.music.ListeningSessionTracker.Session
import audio.own.player.music.ListeningSessionTracker.Stop
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ListeningSessionTrackerTest {
    private val began = 1_000_000_000L
    private var time = began
    private val sessions = mutableListOf<Session>()
    private val tracker = ListeningSessionTracker(now = { time }, send = { sessions += it })

    private fun advance(ms: Long) {
        time += ms
    }

    private fun ended(reason: EndReason) = Stop.Ended(reason)

    @Test
    fun `played to its end is completed, with the time heard`() {
        tracker.started("a", 0)
        advance(200_000)
        tracker.stopped("a", 200_000, ended(EndReason.COMPLETED))
        assertEquals(listOf(Session("a", began, began + 200_000, 200_000, EndReason.COMPLETED)), sessions)
    }

    @Test
    fun `next, previous or a jump in the queue is skipped, however early`() {
        tracker.started("a", 0)
        advance(12_000)
        tracker.stopped("a", 12_000, ended(EndReason.SKIPPED))
        assertEquals(listOf(Session("a", began, began + 12_000, 12_000, EndReason.SKIPPED)), sessions)
    }

    @Test
    fun `stop is stopped`() {
        tracker.started("a", 0)
        advance(30_000)
        tracker.stopped("a", 30_000, ended(EndReason.STOPPED))
        assertEquals(listOf(EndReason.STOPPED), sessions.map { it.endedReason })
    }

    @Test
    fun `something else started in its place is replaced`() {
        tracker.started("a", 0)
        advance(40_000)
        tracker.stopped("a", 40_000, ended(EndReason.REPLACED))
        tracker.started("b", 0)
        assertEquals(listOf(EndReason.REPLACED), sessions.map { it.endedReason })
        assertEquals("b", tracker.inProgress?.key)
    }

    @Test
    fun `another song starting while one is paused replaces it`() {
        tracker.started("a", 0)
        advance(50_000)
        tracker.stopped("a", 50_000, Stop.Paused)
        advance(300_000)
        tracker.started("b", 0)
        assertEquals(listOf(Session("a", began, began + 350_000, 50_000, EndReason.REPLACED)), sessions)
    }

    @Test
    fun `a pause neither ends the session nor counts as heard`() {
        tracker.started("a", 0)
        advance(60_000)
        tracker.stopped("a", 60_000, Stop.Paused)
        advance(600_000)
        assertTrue(sessions.isEmpty())
        tracker.started("a", 60_000)
        advance(40_000)
        tracker.stopped("a", 100_000, ended(EndReason.SKIPPED))
        assertEquals(listOf(Session("a", began, began + 700_000, 100_000, EndReason.SKIPPED)), sessions)
    }

    @Test
    fun `a seek is not listening, only what played on either side counts`() {
        tracker.started("a", 0)
        advance(20_000)
        tracker.stopped("a", 20_000, Stop.Seeked)
        tracker.started("a", 180_000)
        advance(20_000)
        tracker.stopped("a", 200_000, ended(EndReason.COMPLETED))
        assertEquals(listOf(40_000L), sessions.map { it.heardMs })
        assertEquals(listOf(EndReason.COMPLETED), sessions.map { it.endedReason })
    }

    @Test
    fun `heard time is the position moved, not the clock, so a stall doesn't count`() {
        tracker.started("a", 0)
        advance(30_000)
        // Ten of those seconds went buffering.
        tracker.stopped("a", 20_000, ended(EndReason.SKIPPED))
        assertEquals(listOf(20_000L), sessions.map { it.heardMs })
    }

    @Test
    fun `a jump the player didn't report as a seek doesn't count as heard`() {
        tracker.started("a", 0)
        advance(10_000)
        tracker.stopped("a", 150_000, ended(EndReason.SKIPPED))
        assertEquals(listOf(10_000L + ListeningSessionTracker.CLOCK_SLACK_MS), sessions.map { it.heardMs })
    }

    @Test
    fun `under three seconds is not reported`() {
        tracker.started("a", 0)
        advance(2_999)
        tracker.stopped("a", 2_999, ended(EndReason.SKIPPED))
        tracker.started("b", 0)
        advance(3_000)
        tracker.stopped("b", 3_000, ended(EndReason.SKIPPED))
        assertEquals(listOf("b"), sessions.map { it.key })
    }

    @Test
    fun `repeat one makes each time through its own session`() {
        repeat(2) {
            tracker.started("a", 0)
            advance(60_000)
            tracker.stopped("a", 60_000, ended(EndReason.COMPLETED))
        }
        assertEquals(2, sessions.size)
        assertEquals(began + 60_000, sessions[1].startedAtMs)
    }

    @Test
    fun `a start again without a stop keeps the session and what played before it`() {
        tracker.started("a", 0)
        advance(30_000)
        tracker.started("a", 30_000)
        advance(30_000)
        tracker.stopped("a", 60_000, ended(EndReason.SKIPPED))
        assertEquals(listOf(60_000L), sessions.map { it.heardMs })
    }

    @Test
    fun `ticks keep the open session up to date, to keep if the app is closed`() {
        tracker.started("a", 0)
        advance(15_000)
        tracker.tick("a", 15_000)
        advance(15_000)
        tracker.tick("a", 30_000)
        assertTrue(sessions.isEmpty())
        assertEquals(Session("a", began, began + 30_000, 30_000), tracker.inProgress)
        advance(10_000)
        tracker.stopped("a", 40_000, ended(EndReason.COMPLETED))
        assertEquals(listOf(40_000L), sessions.map { it.heardMs })
        assertNull(tracker.inProgress)
    }

    @Test
    fun `a tick while paused changes nothing`() {
        tracker.started("a", 0)
        advance(10_000)
        tracker.stopped("a", 10_000, Stop.Paused)
        val paused = tracker.inProgress
        advance(60_000)
        tracker.tick("a", 10_000)
        assertEquals(paused, tracker.inProgress)
    }

    @Test
    fun `a stop for another song is ignored`() {
        tracker.started("a", 0)
        advance(30_000)
        tracker.stopped("b", 30_000, ended(EndReason.SKIPPED))
        assertTrue(sessions.isEmpty())
        assertEquals("a", tracker.inProgress?.key)
    }

    @Test
    fun `a session in progress survives being written down, with no reason`() {
        tracker.started("a", 0)
        advance(45_000)
        tracker.tick("a", 45_000)
        val kept = Json.encodeToString(Session.serializer(), tracker.inProgress!!)
        val back = Json.decodeFromString(Session.serializer(), kept)
        assertEquals(Session("a", began, began + 45_000, 45_000, null), back)
        assertEquals(
            EndReason.SKIPPED,
            Json.decodeFromString(Session.serializer(), Json.encodeToString(Session.serializer(), back.copy(endedReason = EndReason.SKIPPED))).endedReason,
        )
    }
}

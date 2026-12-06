package audio.own.musicplayer.player

import audio.own.music.library.Capability
import audio.own.music.library.EditResult
import audio.own.music.library.ListeningSessions
import audio.own.music.library.MusicSource
import audio.own.music.library.OfflineEdit
import audio.own.music.library.SourceError
import audio.own.musicplayer.library.FakeMusicSource
import audio.own.player.music.ListeningSessionTracker.EndReason
import audio.own.player.music.ListeningSessionTracker.Session
import java.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlayReporterTest {
    private class Reporting(override val capabilities: Set<Capability>, val down: Boolean = false) : MusicSource by FakeMusicSource() {
        val log = mutableListOf<String>()
        override suspend fun reportNowPlaying(songId: String, positionMs: Long) {
            if (down) throw SourceError.Network()
            log += "start $songId $positionMs"
        }
        override suspend fun reportProgress(songId: String, positionMs: Long, isPaused: Boolean) { log += "progress $songId $positionMs" }
        override suspend fun reportStopped(songId: String, positionMs: Long) { log += "stopped $songId $positionMs" }
        override suspend fun reportPlayed(songId: String, at: Instant) { log += "played $songId" }
    }

    private fun TestScope.reporter(source: MusicSource, outbox: MutableList<String>) = PlayReporter(
        sourceOf = { source },
        enabled = { true },
        scope = this,
        recordPlay = { id, _, _ -> outbox += id },
    )

    @Test
    fun jellyfinHearsStartProgressAndStopButNoPlayItSawLive() = runTest(StandardTestDispatcher()) {
        val jellyfin = Reporting(setOf(Capability.COUNTS_PLAYS_FROM_REPORTS))
        val outbox = mutableListOf<String>()
        val r = reporter(jellyfin, outbox)
        r.started("j|1")
        advanceUntilIdle()
        r.progress("j|1", 15_000, isPlaying = true)
        r.progress("j|1", 20_000, isPlaying = false)
        r.progress("j|1", 20_000, isPlaying = false)
        r.resumed("j|1", 20_000)
        r.played("j|1", 0, 120_000)
        r.started("j|2")
        r.ended()
        advanceUntilIdle()
        assertEquals(
            listOf("start j|1 0", "progress j|1 15000", "stopped j|1 20000", "start j|1 20000", "stopped j|1 20000", "start j|2 0", "stopped j|2 0"),
            jellyfin.log,
        )
        assertTrue(outbox.isEmpty())
    }

    @Test
    fun aJellyfinPlayItNeverHeardStartGoesToTheOutbox() = runTest(StandardTestDispatcher()) {
        val offline = Reporting(setOf(Capability.COUNTS_PLAYS_FROM_REPORTS), down = true)
        val outbox = mutableListOf<String>()
        val r = reporter(offline, outbox)
        r.started("j|1")
        advanceUntilIdle()
        r.played("j|1", 0, 120_000)
        advanceUntilIdle()
        assertEquals(listOf("j|1"), outbox)
    }

    @Test
    fun subsonicGetsEveryPlay() = runTest(StandardTestDispatcher()) {
        val subsonic = Reporting(setOf(Capability.RATINGS))
        val outbox = mutableListOf<String>()
        val r = reporter(subsonic, outbox)
        r.started("n|1")
        advanceUntilIdle()
        r.played("n|1", 0, 120_000)
        advanceUntilIdle()
        assertEquals(listOf("n|1"), outbox)
    }

    @Test
    fun nothingIsSentWithReportPlaysOff() = runTest(StandardTestDispatcher()) {
        val source = Reporting(setOf(Capability.RATINGS))
        val outbox = mutableListOf<String>()
        val r = PlayReporter({ source }, { false }, this, { id, _, _ -> outbox += id })
        r.started("n|1")
        r.progress("n|1", 1, true)
        r.played("n|1", 0, 1)
        advanceUntilIdle()
        assertTrue(source.log.isEmpty())
        assertTrue(outbox.isEmpty())
    }
    /** own.audio: takes whole listenings through `/sync/push` while signed in with an account. */
    private class OwnAudio(override var takesListeningSessions: Boolean = true) : MusicSource by FakeMusicSource(), ListeningSessions {
        override suspend fun push(edits: List<OfflineEdit>): List<EditResult> = edits.map { EditResult(it.clientId, true) }
    }

    private fun TestScope.sessionReporter(sources: Map<String, MusicSource>, plays: MutableList<String>, listenings: MutableList<Session>, enabled: Boolean = true) = PlayReporter(
        sourceOf = { id -> sources[id.substringBefore('|')] },
        enabled = { enabled },
        scope = this,
        recordPlay = { id, _, _ -> plays += id },
        recordListening = { listenings += it },
    )

    private fun session(key: String, heardMs: Long = 20_000, reason: EndReason? = EndReason.SKIPPED) = Session(key, 1_000, 1_000 + heardMs, heardMs, reason)

    @Test
    fun ownAudioGetsEveryListeningWholeAndNoCountedPlay() = runTest(StandardTestDispatcher()) {
        val plays = mutableListOf<String>()
        val listenings = mutableListOf<Session>()
        val r = sessionReporter(mapOf("o" to OwnAudio()), plays, listenings)
        r.listened(session("o|1", 5_000, EndReason.SKIPPED))
        r.listened(session("o|2", 200_000, EndReason.COMPLETED))
        r.played("o|2", 1_000, 120_000)
        advanceUntilIdle()
        assertEquals(listOf("o|1" to EndReason.SKIPPED, "o|2" to EndReason.COMPLETED), listenings.map { it.key to it.endedReason })
        assertTrue(plays.isEmpty())
    }

    @Test
    fun subsonicAndJellyfinGetNoListeningsOnlyPlaysAsBefore() = runTest(StandardTestDispatcher()) {
        val plays = mutableListOf<String>()
        val listenings = mutableListOf<Session>()
        val r = sessionReporter(mapOf("n" to Reporting(setOf(Capability.RATINGS)), "j" to Reporting(setOf(Capability.COUNTS_PLAYS_FROM_REPORTS))), plays, listenings)
        r.listened(session("n|1"))
        r.listened(session("j|1"))
        r.played("n|1", 0, 120_000)
        advanceUntilIdle()
        assertTrue(listenings.isEmpty())
        assertEquals(listOf("n|1"), plays)
    }

    @Test
    fun ownAudioSignedInTheOldWayKeepsCountedPlays() = runTest(StandardTestDispatcher()) {
        val plays = mutableListOf<String>()
        val listenings = mutableListOf<Session>()
        val r = sessionReporter(mapOf("o" to OwnAudio(takesListeningSessions = false)), plays, listenings)
        r.listened(session("o|1"))
        r.played("o|1", 0, 120_000)
        advanceUntilIdle()
        assertTrue(listenings.isEmpty())
        assertEquals(listOf("o|1"), plays)
    }

    @Test
    fun aListeningLeftOverFromTheLastRunIsKeptBeforeItsServerIsKnown() = runTest(StandardTestDispatcher()) {
        val listenings = mutableListOf<Session>()
        val r = sessionReporter(emptyMap(), mutableListOf(), listenings)
        r.listened(session("o|1", reason = null))
        advanceUntilIdle()
        assertEquals(listOf<EndReason?>(null), listenings.map { it.endedReason })
    }

    @Test
    fun noListeningUnderThreeSecondsOrWithReportPlaysOff() = runTest(StandardTestDispatcher()) {
        val listenings = mutableListOf<Session>()
        sessionReporter(mapOf("o" to OwnAudio()), mutableListOf(), listenings).listened(session("o|1", 2_999))
        sessionReporter(mapOf("o" to OwnAudio()), mutableListOf(), listenings, enabled = false).listened(session("o|2"))
        advanceUntilIdle()
        assertTrue(listenings.isEmpty())
    }
}

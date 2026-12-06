package audio.own.player.music

import android.content.Context
import android.net.Uri
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.test.utils.FakeClock
import androidx.media3.test.utils.TestExoPlayerBuilder
import androidx.media3.test.utils.robolectric.TestPlayerRunHelper.advance
import androidx.media3.test.utils.robolectric.TestPlayerRunHelper.run
import androidx.test.core.app.ApplicationProvider
import audio.own.player.music.ListeningSessionTracker.EndReason
import audio.own.player.music.ListeningSessionTracker.Session
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * How the engine's real events become listenings: each reason from what the listener (or the
 * player) did, and heard time from the position. Both decks and the sessions share one fake
 * clock, so heard time and the clock agree as in real playback. Songs are 8 s tones.
 */
@RunWith(RobolectricTestRunner::class)
class MusicPlayerListeningTest {
    @get:Rule val folder = TemporaryFolder()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val clock = FakeClock(true)
    private val files = HashMap<String, Uri>()
    private val sessions = mutableListOf<Session>()
    private val inProgress = mutableListOf<Session?>()

    private val player: MusicPlayer by lazy {
        MusicPlayer(
            MusicPlayer.Config(
                newDeck = { TestExoPlayerBuilder(context).setClock(clock).build() },
                items = MusicMediaItems(localFile = { files[it] }),
                effects = { null },
                now = clock::currentTimeMillis,
            ),
        ).also {
            it.listener = object : MusicPlayer.Listener {
                override fun onListening(session: Session) {
                    sessions += session
                }

                override fun onListeningInProgress(session: Session?) {
                    inProgress += session
                }
            }
        }
    }

    private val exo: ExoPlayer get() = player.activeExo

    private fun songs(count: Int, prefix: String = "t"): List<Track> = (0 until count).map {
        val id = "$prefix$it"
        val file = File(folder.root, "$id.mp3")
        file.writeBytes(javaClass.getResource("/fixtures/tone-8s.mp3")!!.readBytes())
        files[id] = Uri.fromFile(file)
        Track(id = id, title = "Song $it", durationSecs = 8)
    }

    private fun assertHeard(expectedMs: Long, session: Session) {
        assertTrue("heard ${session.heardMs}, expected about $expectedMs", session.heardMs in (expectedMs - 600)..(expectedMs + 600))
    }

    @After
    fun tearDown() = player.release()

    @Test
    fun `a song played out into the next is completed, heard whole`() {
        player.setQueue(songs(2))
        advance(exo).untilPosition(1, 1_000)
        val first = sessions.single()
        assertEquals("t0", first.key)
        assertEquals(EndReason.COMPLETED, first.endedReason)
        assertHeard(8_000, first)
    }

    @Test
    fun `the last song played out is completed`() {
        player.setQueue(songs(1))
        run(exo).untilState(Player.STATE_ENDED)
        assertEquals(listOf(EndReason.COMPLETED), sessions.map { it.endedReason })
        assertHeard(8_000, sessions.single())
    }

    @Test
    fun `next is skipped, with what was heard`() {
        player.setQueue(songs(3))
        advance(exo).untilPosition(0, 4_000)
        player.player.seekToNext()
        run(exo).untilPendingCommandsAreFullyHandled()
        assertEquals(listOf("t0" to EndReason.SKIPPED), sessions.map { it.key to it.endedReason })
        assertHeard(4_000, sessions.single())
        assertEquals("t1", player.state.value.currentTrack?.id)
    }

    @Test
    fun `previous and a jump in the queue are skips too`() {
        player.setQueue(songs(3), startTrackId = "t1")
        advance(exo).untilPosition(1, 3_500)
        // More than 3 s in, Previous restarts the song: a seek inside the same listening.
        player.player.seekToPrevious()
        advance(exo).untilPosition(1, 500)
        player.player.seekToPrevious()
        run(exo).untilPendingCommandsAreFullyHandled()
        assertEquals(listOf("t1" to EndReason.SKIPPED), sessions.map { it.key to it.endedReason })
        assertHeard(4_000, sessions.single())

        advance(exo).untilPosition(0, 3_500)
        player.jumpTo("t2")
        run(exo).untilPendingCommandsAreFullyHandled()
        assertEquals(listOf("t1", "t0"), sessions.map { it.key })
        assertEquals(EndReason.SKIPPED, sessions.last().endedReason)
    }

    @Test
    fun `stop is stopped`() {
        player.setQueue(songs(2))
        advance(exo).untilPosition(0, 5_000)
        player.player.stop()
        assertEquals(listOf(EndReason.STOPPED), sessions.map { it.endedReason })
        assertHeard(5_000, sessions.single())
        assertNull(inProgress.last())
    }

    @Test
    fun `a new queue replaces what played`() {
        player.setQueue(songs(2))
        advance(exo).untilPosition(0, 4_000)
        player.setQueue(songs(2, prefix = "u"))
        assertEquals(listOf("t0" to EndReason.REPLACED), sessions.map { it.key to it.endedReason })
        advance(exo).untilPosition(0, 1_000)
        assertEquals("u0", inProgress.last()?.key)
    }

    @Test
    fun `a seek doesn't count as heard`() {
        player.setQueue(songs(1))
        advance(exo).untilPosition(0, 2_000)
        player.player.seekTo(6_000)
        run(exo).untilState(Player.STATE_ENDED)
        val session = sessions.single()
        assertEquals(EndReason.COMPLETED, session.endedReason)
        assertHeard(4_000, session)
    }

    @Test
    fun `a pause doesn't end the listening, and heard time adds up across it`() {
        player.setQueue(songs(2))
        advance(exo).untilPosition(0, 2_000)
        player.player.pause()
        run(exo).untilPendingCommandsAreFullyHandled()
        clock.advanceTime(60_000)
        assertTrue(sessions.isEmpty())
        val paused = inProgress.last()
        assertNotNull(paused)
        assertNull(paused!!.endedReason)
        assertHeard(2_000, paused)

        player.player.play()
        advance(exo).untilPosition(0, 4_000)
        player.player.seekToNext()
        run(exo).untilPendingCommandsAreFullyHandled()
        val session = sessions.single()
        assertEquals(EndReason.SKIPPED, session.endedReason)
        assertHeard(4_000, session)
        assertTrue(session.endedAtMs - session.startedAtMs >= 60_000)
    }

    @Test
    fun `under three seconds nothing is reported`() {
        player.setQueue(songs(3))
        advance(exo).untilPosition(0, 1_500)
        player.player.seekToNext()
        advance(exo).untilPosition(1, 1_000)
        player.player.seekToNext()
        run(exo).untilPendingCommandsAreFullyHandled()
        assertTrue(sessions.isEmpty())
    }

    @Test
    fun `a crossfade completes the song it fades out`() {
        player.setCrossfade(1.0)
        player.setQueue(songs(2))
        advance(exo).untilPosition(0, 4_000)
        assertTrue(player.beginCrossfade())
        assertEquals(listOf("t0" to EndReason.COMPLETED), sessions.map { it.key to it.endedReason })
        assertHeard(4_000, sessions.single())
    }

    @Test
    fun `repeat one makes each time through its own listening`() {
        player.setQueue(songs(1))
        player.setRepeatMode(RepeatMode.ONE)
        advance(exo).untilPosition(0, 1_000)
        run(exo).untilPositionDiscontinuityWithReason(Player.DISCONTINUITY_REASON_AUTO_TRANSITION)
        advance(exo).untilPosition(0, 4_000)
        player.player.stop()
        assertEquals(listOf(EndReason.COMPLETED, EndReason.STOPPED), sessions.map { it.endedReason })
    }
}

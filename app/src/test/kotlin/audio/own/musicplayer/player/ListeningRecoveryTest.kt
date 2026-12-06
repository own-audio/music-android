package audio.own.musicplayer.player

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import audio.own.musicplayer.sync.AppSync
import audio.own.player.music.ListeningSessionTracker
import audio.own.player.music.ListeningSessionTracker.Session
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A listening the app is killed in the middle of reaches the outbox at the next launch. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class ListeningRecoveryTest {
    private val prefs = ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("listening-test", Context.MODE_PRIVATE)

    @Test
    fun `the listening in progress is kept, read back once, and cleared when it ends`() {
        val store = ListeningInProgressStore(prefs)
        val session = Session("o|1", 1_000, 31_000, 30_000)
        store.keep(session)
        assertEquals(session, ListeningInProgressStore(prefs).take())
        assertNull(ListeningInProgressStore(prefs).take())
        store.keep(session)
        store.keep(null)
        assertNull(store.take())
    }

    @Test
    fun `a killed app's listening is sent at the next launch as far as it got, with no reason`() = runTest(StandardTestDispatcher()) {
        // The run that was killed: 40 s heard, last written by the player's periodic note.
        var time = 1_000L
        val tracker = ListeningSessionTracker(now = { time }, send = {})
        tracker.started("o|1", 0)
        time += 40_000
        tracker.tick("o|1", 40_000)
        ListeningInProgressStore(prefs).keep(tracker.inProgress)

        // The next launch, before the servers are read.
        val recorded = mutableListOf<Session>()
        val reporter = PlayReporter(sourceOf = { null }, enabled = { true }, scope = this, recordPlay = null, recordListening = { recorded += it })
        ListeningInProgressStore(prefs).take()?.let(reporter::listened)
        advanceUntilIdle()

        val left = recorded.single()
        assertEquals("o|1", left.key)
        assertEquals(40_000L, left.heardMs)
        assertNull(left.endedReason)
        val change = AppSync.listeningChange(left)!!
        assertEquals("o|1@1000", change.clientId)
        assertEquals(41_000L, change.madeAt)
        assertNull(ListeningInProgressStore(prefs).take())
    }
}

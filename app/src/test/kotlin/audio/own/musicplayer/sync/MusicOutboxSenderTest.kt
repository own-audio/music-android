package audio.own.musicplayer.sync

import audio.own.core.sync.Delivery
import audio.own.core.sync.Outbox
import audio.own.core.sync.PendingChange
import audio.own.core.sync.PendingPlay
import audio.own.music.library.BatchedOfflineEdits
import audio.own.music.library.EditResult
import audio.own.music.library.FavoriteKind
import audio.own.music.library.MusicSource
import audio.own.music.library.OfflineEdit
import audio.own.music.library.SourceError
import audio.own.musicplayer.library.FakeMusicSource
import audio.own.player.music.ListeningSessionTracker.EndReason
import audio.own.player.music.ListeningSessionTracker.Session
import java.time.Instant
import java.io.IOException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicOutboxSenderTest {
    /** A server that takes changes in one request, as own.audio's `/sync/push`. */
    private class Batched(private val fake: FakeMusicSource = FakeMusicSource()) : MusicSource by fake, BatchedOfflineEdits {
        val pushed = ArrayList<OfflineEdit>()
        var failure: Exception? = null
        var refused: Set<String> = emptySet()
        override suspend fun push(edits: List<OfflineEdit>): List<EditResult> {
            failure?.let { throw it }
            pushed += edits
            return edits.map { EditResult(it.clientId, it.clientId !in refused, if (it.clientId in refused) "not_found" else null) }
        }
    }

    private fun favourite(id: String, on: Boolean, kind: FavoriteKind = FavoriteKind.SONG) =
        PendingChange(serverId = "s", itemId = id, op = AppSync.OP_FAVOURITE, kind = kind.name, value = on.toString(), mergeKey = "favourite:$id", clientId = "$id/1", madeAt = 1_000)

    private fun rating(id: String, value: Int) =
        PendingChange(serverId = "s", itemId = id, op = AppSync.OP_RATING, kind = FavoriteKind.ALBUM.name, value = value.toString(), mergeKey = "rating:$id", clientId = "$id/2", madeAt = 2_000)

    @Test
    fun `own_audio gets favourites, ratings and plays in one push`() = runTest {
        val server = Batched()
        val sender = MusicOutboxSender({ server }, { true })
        assertEquals(listOf(Delivery.DONE, Delivery.DONE), sender.sendChanges("s", listOf(favourite("s|t1", true), rating("s|a1", 4))))
        assertEquals(OfflineEdit.Change.Favorite(FavoriteKind.SONG, true), server.pushed[0].change)
        assertEquals(OfflineEdit.Change.Rating(FavoriteKind.ALBUM, 4), server.pushed[1].change)
        assertEquals("s|t1/1", server.pushed[0].clientId)

        sender.sendPlays("s", listOf(PendingPlay("s|t1@5", "s", "s|t1", 5, 200_005, 180_000)))
        val played = server.pushed.last()
        assertEquals("s|t1@5", played.clientId)
        assertEquals(OfflineEdit.Change.Played(java.time.Instant.ofEpochMilli(5), 180_000), played.change)
    }

    @Test
    fun `a change the server refused is dropped and undone on screen`() = runTest {
        val server = Batched().apply { refused = setOf("s|gone/1") }
        val undone = ArrayList<String>()
        val sender = MusicOutboxSender({ server }, { true }) { undone += it.itemId }
        val answers = sender.sendChanges("s", listOf(favourite("s|t1", true), favourite("s|gone", true)))
        assertEquals(listOf(Delivery.DONE, Delivery.DROP), answers)
        assertEquals(listOf("s|gone"), undone)
    }

    @Test
    fun `a refusal one call at a time is undone too`() = runTest {
        val server = object : MusicSource by FakeMusicSource() {
            override suspend fun setRating(id: String, rating: Int) = throw SourceError.NotFound()
        }
        val undone = ArrayList<String>()
        assertEquals(listOf(Delivery.DROP), MusicOutboxSender({ server }, { true }) { undone += it.itemId }.sendChanges("s", listOf(rating("s|a1", 3))))
        assertEquals(listOf("s|a1"), undone)
    }

    @Test(expected = SourceError.Network::class)
    fun `a network failure keeps the batch`() = runTest {
        val server = Batched().apply { failure = SourceError.Network() }
        MusicOutboxSender({ server }, { true }).sendChanges("s", listOf(favourite("s|t1", true)))
    }

    @Test
    fun `other servers get one call each, a refusal is dropped, no network is kept`() = runTest {
        val server = object : MusicSource by FakeMusicSource() {
            val calls = ArrayList<String>()
            override suspend fun setFavorite(kind: FavoriteKind, id: String, isFavorite: Boolean) {
                calls += "fav $id $isFavorite"
                if (id == "s|gone") throw SourceError.NotFound()
                if (id == "s|later") throw IOException("no network")
            }
        }
        val sender = MusicOutboxSender({ server }, { true })
        val answers = sender.sendChanges("s", listOf(favourite("s|t1", false), favourite("s|gone", true), favourite("s|later", true)))
        assertEquals(listOf(Delivery.DONE, Delivery.DROP, Delivery.KEEP), answers)
        assertEquals("fav s|t1 false", server.calls.first())
    }

    @Test
    fun `a removed server's entries are dropped, a server not read yet keeps them`() = runTest {
        assertEquals(listOf(Delivery.DROP), MusicOutboxSender({ null }, { false }).sendChanges("s", listOf(favourite("s|t1", true))))
        val kept = runCatching { MusicOutboxSender({ null }, { true }).sendChanges("s", listOf(favourite("s|t1", true))) }
        assertTrue(kept.exceptionOrNull() is IOException)
    }
    @Test
    fun `a listening goes to own_audio with its heard time, its end and how it ended`() = runTest {
        val server = Batched()
        val change = AppSync.listeningChange(Session("s|t1", 5_000, 65_000, 41_000, EndReason.SKIPPED))!!
        assertEquals(Outbox.playId("s|t1", 5_000), change.clientId)
        assertEquals(listOf(Delivery.DONE), MusicOutboxSender({ server }, { true }).sendChanges("s", listOf(change)))
        val sent = server.pushed.single()
        assertEquals("s|t1@5000", sent.clientId)
        assertEquals(OfflineEdit.Change.Played(Instant.ofEpochMilli(5_000), 41_000, "skipped"), sent.change)
        assertEquals(Instant.ofEpochMilli(65_000), sent.madeAt)
    }

    @Test
    fun `one the app never saw end goes without a reason`() = runTest {
        val server = Batched()
        MusicOutboxSender({ server }, { true }).sendChanges("s", listOfNotNull(AppSync.listeningChange(Session("s|t1", 5_000, 20_000, 15_000, null))))
        assertEquals(OfflineEdit.Change.Played(Instant.ofEpochMilli(5_000), 15_000, null), server.pushed.single().change)
    }

    @Test
    fun `a refused listening is dropped, and nothing on screen is undone`() = runTest {
        val change = AppSync.listeningChange(Session("s|gone", 5_000, 20_000, 15_000, EndReason.COMPLETED))!!
        val server = Batched().apply { refused = setOf(change.clientId) }
        val undone = ArrayList<String>()
        assertEquals(listOf(Delivery.DROP), MusicOutboxSender({ server }, { true }) { undone += it.itemId }.sendChanges("s", listOf(change)))
        assertTrue(undone.isEmpty())
    }

    @Test
    fun `a listening for a server without sync push is dropped, the favourite beside it still sent`() = runTest {
        val calls = ArrayList<String>()
        val server = object : MusicSource by FakeMusicSource() {
            override suspend fun setFavorite(kind: FavoriteKind, id: String, isFavorite: Boolean) {
                calls += "fav $id"
            }
        }
        val play = AppSync.listeningChange(Session("s|t1", 5_000, 20_000, 15_000, EndReason.COMPLETED))!!
        assertEquals(listOf(Delivery.DROP, Delivery.DONE), MusicOutboxSender({ server }, { true }).sendChanges("s", listOf(play, favourite("s|t2", true))))
        assertEquals(listOf("fav s|t2"), calls)
    }
}

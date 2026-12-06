package audio.own.musicplayer.uploads

import androidx.work.ListenableWorker
import androidx.work.testing.TestListenableWorkerBuilder
import audio.own.kit.ownaudio.OwnAudioClient
import audio.own.kit.ownaudio.TokenSession
import audio.own.kit.ownaudio.Tokens
import audio.own.musicplayer.app.AppLog
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * The upload queue against a pretend own.audio server and storage: per song a link with kind
 * `track` and the exact size, the bytes with exactly the link's headers, the song with its job's
 * id as the `Idempotency-Key`; three at a time; a retry or a restart never makes a second song;
 * refusals become the list's sentences.
 */
@RunWith(RobolectricTestRunner::class)
class MusicUploadsTest {
    private val context = RuntimeEnvironment.getApplication()
    private val dir = File(context.filesDir, "uploads-${System.nanoTime()}")
    private val server = MockWebServer()
    private val requests: MutableList<RecordedRequest> = CopyOnWriteArrayList()

    /** Answers for this test; null falls through to the default server. */
    private var override: (RecordedRequest) -> MockResponse? = { null }
    private val links = AtomicInteger()
    private val tracks = AtomicInteger()

    /** Storage answers slowly, to see how many songs go up at once. */
    private var storageDelayMs = 0L
    private val inStorage = AtomicInteger()
    private var mostAtOnce = 0

    private val documents = mutableMapOf(
        "content://docs/1" to "first song".encodeToByteArray(),
        "content://docs/2" to "the second, longer song".encodeToByteArray(),
        "content://docs/3" to "third".encodeToByteArray(),
    )
    private val released = CopyOnWriteArrayList<String>()
    private val access = object : UploadFileAccess {
        override fun open(uri: String): InputStream? = documents[uri]?.let(::ByteArrayInputStream)
        override fun release(grant: String) {
            released += grant
        }
    }
    private val scheduler = object : UploadScheduler {
        var enqueued = 0
        override fun enqueue() {
            enqueued++
        }
    }
    private val made = CopyOnWriteArrayList<String>()

    init {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += request
                return override(request) ?: answer(request)
            }
        }
        server.start()
    }

    @After
    fun tearDown() {
        server.close()
        dir.deleteRecursively()
    }

    private fun answer(request: RecordedRequest): MockResponse = when ("${request.method} ${request.url.encodedPath}") {
        "POST /api/v2/uploads" -> {
            val n = links.incrementAndGet()
            val type = Json.parseToJsonElement(request.body!!.utf8()).jsonObject["content_type"]!!.jsonPrimitive.content
            json(
                """{"upload_id":"fam/music/up$n","url":"${server.url("/storage/$n")}?X-Amz-Signature=s$n","method":"PUT",""" +
                    """"headers":{"Content-Type":"$type","x-amz-meta-upload":"up$n"},"expires_at":"2099-01-01T00:00:00Z"}""",
                201,
            )
        }
        "POST /api/v2/tracks" -> json(track("t${tracks.incrementAndGet()}"), 201)
        else -> if (request.url.encodedPath.startsWith("/storage/")) {
            val now = inStorage.incrementAndGet()
            synchronized(this) { mostAtOnce = maxOf(mostAtOnce, now) }
            if (storageDelayMs > 0) Thread.sleep(storageDelayMs)
            inStorage.decrementAndGet()
            MockResponse.Builder().code(200).build()
        } else {
            problem("not_found", 404)
        }
    }

    private fun track(id: String) = """{"id":"$id","title":"Song","duration_ms":1000,"created_at":"2026-12-05T10:00:00Z","updated_at":"2026-12-05T10:00:00Z"}"""

    private fun json(body: String, code: Int = 200) = MockResponse.Builder().code(code).addHeader("Content-Type", if (code >= 400) "application/problem+json" else "application/json").body(body).build()

    private fun problem(code: String, status: Int) = json("""{"type":"urn:own-audio:problem:$code","title":"x","status":$status,"code":"$code"}""", status)

    private fun client() = OwnAudioClient(server.url("/").toString(), OkHttpClient(), "own.audio Music/0.0 (Android test)", TokenSession(Tokens("token", "r", Instant.now().plusSeconds(3600), "")))

    private fun uploads(client: OwnAudioClient? = client()) = MusicUploads(
        directory = dir,
        client = { client },
        access = access,
        scheduler = scheduler,
        log = AppLog(null, echo = false),
        onMade = { made += it },
    )

    private fun picked(n: Int, grant: String = "content://tree/album") =
        PickedSong("content://docs/$n", grant, "0$n Song.flac", "Album/0$n Song.flac", documents.getValue("content://docs/$n").size.toLong())

    private fun of(call: String) = requests.filter { "${it.method} ${it.url.encodedPath}" == call }

    private fun storage() = requests.filter { it.url.encodedPath.startsWith("/storage/") }

    @Test
    fun `each song gets a link, its bytes and a song with its own key`() = runBlocking {
        val uploads = uploads()
        assertEquals(2, uploads.add(listOf(picked(1), picked(2)), "s1"))
        assertEquals(1, scheduler.enqueued)
        assertEquals(MusicUploads.Outcome.DONE, uploads.run())

        val asked = of("POST /api/v2/uploads").map { Json.parseToJsonElement(it.body!!.utf8()).jsonObject }
        assertEquals(listOf("track", "track"), asked.map { it["kind"]!!.jsonPrimitive.content })
        assertEquals(setOf("01 Song.flac", "02 Song.flac"), asked.map { it["filename"]!!.jsonPrimitive.content }.toSet())
        assertEquals(setOf("10", "23"), asked.map { it["size_bytes"]!!.jsonPrimitive.content }.toSet())
        assertTrue(asked.all { it["content_type"]!!.jsonPrimitive.content == "audio/flac" })

        val put = storage().first { it.url.encodedPath == "/storage/1" }
        assertEquals("PUT", put.method)
        assertEquals("audio/flac", put.headers["Content-Type"])
        assertEquals("up1", put.headers["x-amz-meta-upload"])
        assertNull("storage never sees the token", put.headers["Authorization"])

        val jobs = uploads.state.value.jobs
        val creates = of("POST /api/v2/tracks")
        assertEquals(2, creates.size)
        assertEquals(jobs.map { it.id }.toSet(), creates.map { it.headers["Idempotency-Key"] }.toSet())
        val body = Json.parseToJsonElement(creates.first().body!!.utf8()).jsonObject
        assertTrue(body["upload_id"]!!.jsonPrimitive.content.startsWith("fam/music/up"))
        assertFalse("private by default: the server decides", body.containsKey("visibility"))

        assertTrue(jobs.all { it.stage == UploadStage.DONE && it.trackId != null && it.uploadUrl == null })
        assertEquals(2, uploads.state.value.made)
        assertEquals(listOf("s1", "s1"), made)
        assertEquals("the folder's permission goes back once its songs are up", listOf("content://tree/album"), released)
        assertEquals(1f, uploads.state.value.progress("s1"))
    }

    @Test
    fun `three songs go up at once, the rest wait their turn`() = runBlocking {
        for (n in 4..8) documents["content://docs/$n"] = "song number $n".encodeToByteArray()
        storageDelayMs = 300
        val uploads = uploads()
        uploads.add((1..8).map { picked(it) }, "s1")
        assertEquals(MusicUploads.Outcome.DONE, uploads.run())
        assertEquals(8, of("POST /api/v2/tracks").size)
        assertEquals(MusicUploads.PARALLEL, mostAtOnce)
    }

    @Test
    fun `a song whose file is up is only made again, with the same key`() = runBlocking {
        var refuse = true
        override = { if (it.url.encodedPath == "/api/v2/tracks" && refuse) problem("unavailable", 503) else null }
        val uploads = uploads()
        uploads.add(listOf(picked(1)), "s1")
        assertEquals(MusicUploads.Outcome.RETRY, uploads.run(attempt = 0))
        val waiting = uploads.state.value.jobs.single()
        assertEquals(UploadStage.CREATING, waiting.stage)
        assertTrue(waiting.uploaded)

        // The app was killed meanwhile: a new queue reads what was written down.
        refuse = false
        val again = uploads()
        assertEquals(MusicUploads.Outcome.DONE, again.run(attempt = 1))
        assertEquals("no second link", 1, of("POST /api/v2/uploads").size)
        assertEquals("no second upload", 1, storage().size)
        val keys = of("POST /api/v2/tracks").map { it.headers["Idempotency-Key"] }
        assertEquals(listOf(waiting.id, waiting.id), keys)
        assertEquals(UploadStage.DONE, again.state.value.jobs.single().stage)
    }

    @Test
    fun `a song cut off mid-send goes on with its link`() = runBlocking {
        val uploads = uploads()
        uploads.add(listOf(picked(1)), "s1")
        // As if the process died after the link was written down.
        val job = uploads.state.value.jobs.single()
        File(dir, "index.json").writeText(
            Json.encodeToString(
                kotlinx.serialization.builtins.ListSerializer(UploadJob.serializer()),
                listOf(job.copy(stage = UploadStage.SENDING, uploadId = "fam/music/old", uploadUrl = server.url("/storage/old").toString(), uploadMethod = "PUT", uploadHeaders = mapOf("Content-Type" to "audio/flac"), uploadExpiresAtMs = Instant.parse("2099-01-01T00:00:00Z").toEpochMilli())),
            ),
        )
        val again = uploads()
        assertEquals(MusicUploads.Outcome.DONE, again.run())
        assertEquals(0, of("POST /api/v2/uploads").size)
        assertEquals("/storage/old", storage().single().url.encodedPath)
        assertEquals("fam/music/old", Json.parseToJsonElement(of("POST /api/v2/tracks").single().body!!.utf8()).jsonObject["upload_id"]!!.jsonPrimitive.content)
    }

    @Test
    fun `refusals become the list's sentences, and Try Again sends them again`() = runBlocking {
        documents["content://docs/4"] = ByteArray(0)
        override = { request ->
            when {
                request.url.encodedPath == "/storage/1" -> MockResponse.Builder().code(403).build()
                else -> null
            }
        }
        val uploads = uploads()
        uploads.add(listOf(picked(1), picked(2).copy(uri = "content://docs/gone"), picked(4)), "s1")
        assertEquals(MusicUploads.Outcome.DONE, uploads.run())
        val byUri = uploads.state.value.jobs.associateBy { it.uri }
        assertEquals(UploadFailure(UploadFailure.STORAGE_REFUSED, 403), byUri.getValue("content://docs/1").failure)
        assertNull("a refused link is not used again", byUri.getValue("content://docs/1").uploadUrl)
        assertEquals(UploadFailure.FILE_GONE, byUri.getValue("content://docs/gone").failure?.code)
        assertEquals(UploadFailure.FILE_EMPTY, byUri.getValue("content://docs/4").failure?.code)
        assertTrue(uploads.state.value.jobs.all { it.stage == UploadStage.FAILED })
        assertEquals(3, uploads.state.value.failedCount("s1"))
        assertEquals(0, uploads.state.value.pendingCount("s1"))
        assertTrue("failed songs keep their permission for Try Again", released.isEmpty())

        override = { null }
        documents["content://docs/4"] = "now with bytes".encodeToByteArray()
        uploads.retryFailed("s1")
        assertEquals(3, uploads.state.value.pendingCount("s1"))
        assertEquals(MusicUploads.Outcome.DONE, uploads.run())
        assertEquals(1, uploads.state.value.doneCount("s1"))
        assertEquals("the size was read when picked; the file grew since", UploadFailure.FILE_EMPTY, uploads.state.value.jobs.first { it.uri == "content://docs/4" }.failure?.code)
    }

    @Test
    fun `a member who may not upload is told so`() = runBlocking {
        override = { if (it.url.encodedPath == "/api/v2/uploads") problem("forbidden", 403) else null }
        val uploads = uploads()
        uploads.add(listOf(picked(1)), "s1")
        uploads.run()
        assertEquals(UploadFailure(UploadFailure.NOT_ALLOWED), uploads.state.value.jobs.single().failure)
        assertEquals(audio.own.musicplayer.R.string.upload_not_allowed, uploads.state.value.jobs.single().failure!!.message().id)
    }

    @Test
    fun `no network for long shows as a failure after the last attempt`() = runBlocking {
        override = { if (it.url.encodedPath == "/api/v2/uploads") problem("unavailable", 503) else null }
        val uploads = uploads()
        uploads.add(listOf(picked(1)), "s1")
        assertEquals(MusicUploads.Outcome.RETRY, uploads.run(attempt = 0))
        assertEquals(UploadStage.WAITING, uploads.state.value.jobs.single().stage)
        assertEquals(MusicUploads.Outcome.FAILED, uploads.run(attempt = MusicUploads.MAX_ATTEMPTS))
        assertEquals(UploadFailure(UploadFailure.NETWORK), uploads.state.value.jobs.single().failure)
    }

    @Test
    fun `a server that is gone fails its songs`() = runBlocking {
        val uploads = uploads(client = null)
        uploads.add(listOf(picked(1)), "s1")
        uploads.run()
        assertEquals(UploadFailure(UploadFailure.SERVER_GONE), uploads.state.value.jobs.single().failure)
        assertTrue(requests.isEmpty())
    }

    @Test
    fun `Stop keeps the songs already made, Clear List forgets them, and each server keeps its own`() = runBlocking {
        val uploads = uploads()
        uploads.add(listOf(picked(1, grant = "content://docs/1")), "s1")
        uploads.run()
        uploads.add(listOf(picked(2, grant = "content://tree/b"), picked(3, grant = "content://tree/b")), "s1")
        uploads.add(listOf(picked(3, grant = "content://tree/c")), "s2")
        assertEquals(2, uploads.state.value.pendingCount("s1"))
        uploads.cancelAll("s1")
        assertEquals(0, uploads.state.value.pendingCount("s1"))
        assertEquals(1, uploads.state.value.doneCount("s1"))
        assertEquals(1, uploads.state.value.pendingCount("s2"))
        assertEquals(listOf("content://docs/1", "content://tree/b"), released)
        uploads.clearFinished("s1")
        assertTrue(uploads.state.value.on("s1").isEmpty())
        uploads.forgetServer("s2")
        assertTrue(uploads.state.value.jobs.isEmpty())
        assertEquals("content://tree/c", released.last())
    }

    @Test
    fun `progress counts finished songs whole and a song going up by its bytes`() {
        val base = UploadJob("a", "s1", "u", "g", "a.mp3", "a.mp3", 100, "audio/mpeg", 0)
        val snapshot = UploadsSnapshot(
            jobs = listOf(
                base.copy(id = "a", stage = UploadStage.DONE),
                base.copy(id = "b", stage = UploadStage.SENDING),
                base.copy(id = "c"),
                base.copy(id = "d", stage = UploadStage.FAILED),
                base.copy(id = "e", serverId = "s2"),
            ),
            sent = mapOf("b" to 50L),
        )
        assertEquals((1 + 0.475 + 0 + 1) / 4, snapshot.progress("s1").toDouble(), 0.001)
        assertEquals(2, snapshot.pendingCount("s1"))
        assertEquals(UploadStatus(2, 1, snapshot.progress("s1")), UploadStatus.of(snapshot, "s1"))
        assertNull(UploadStatus.of(UploadsSnapshot(listOf(base.copy(stage = UploadStage.DONE))), "s1"))
    }

    @Test
    fun `the worker runs the queue and succeeds`() = runBlocking {
        val uploads = uploads()
        uploads.add(listOf(picked(1)), "s1")
        val worker = TestListenableWorkerBuilder<UploadWorker>(context)
            .setWorkerFactory(UploadWorker.factory { uploads })
            .build()
        assertEquals(ListenableWorker.Result.success(), worker.doWork())
        assertEquals(1, of("POST /api/v2/tracks").size)
    }
}

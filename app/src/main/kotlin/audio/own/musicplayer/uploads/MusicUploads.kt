package audio.own.musicplayer.uploads

import audio.own.kit.ownaudio.NewTrack
import audio.own.kit.ownaudio.OwnAudioClient
import audio.own.kit.ownaudio.OwnAudioException
import audio.own.kit.ownaudio.UploadKinds
import audio.own.kit.ownaudio.UploadLink
import audio.own.kit.ownaudio.createTrack
import audio.own.kit.ownaudio.createUpload
import audio.own.kit.ownaudio.putUpload
import audio.own.musicplayer.app.AppLog
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.time.Clock
import java.time.Instant
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.RequestBody
import okio.BufferedSink

/** Where the queue's work runs: one WorkManager job in the app, kept across a kill. */
interface UploadScheduler {
    fun enqueue()
}

/** The picked documents, read again for each upload, and their permissions. */
interface UploadFileAccess {
    /** Null when the document is gone or its permission was taken away. */
    fun open(uri: String): InputStream?

    /** Gives back the read permission of a document or folder no song needs any more. */
    fun release(grant: String)
}

/** A song found among the picked files and folders. */
data class PickedSong(
    val uri: String,
    val grant: String,
    val fileName: String,
    val relativePath: String,
    val sizeBytes: Long,
)

/** Every song on its way, with the bytes sent so far of those going up now. */
data class UploadsSnapshot(
    val jobs: List<UploadJob> = emptyList(),
    val sent: Map<String, Long> = emptyMap(),
    /** Rises with every song made, so screens showing the library load it again. */
    val made: Int = 0,
) {
    fun on(serverId: String): List<UploadJob> = jobs.filter { it.serverId == serverId }

    /** Songs still to go on a server, failed ones aside. */
    fun pendingCount(serverId: String): Int = on(serverId).count { !it.isFinished }
    fun failedCount(serverId: String): Int = on(serverId).count { it.stage == UploadStage.FAILED }
    fun doneCount(serverId: String): Int = on(serverId).count { it.stage == UploadStage.DONE }

    /** 0…1 of the songs on a server, a song being sent counted by its bytes. */
    fun progress(serverId: String): Float {
        val mine = on(serverId)
        if (mine.isEmpty()) return 0f
        var have = 0.0
        for (job in mine) {
            have += when {
                job.isFinished -> 1.0
                job.stage == UploadStage.CREATING -> 0.95
                job.stage == UploadStage.SENDING && job.sizeBytes > 0 -> 0.95 * ((sent[job.id] ?: 0L).toDouble() / job.sizeBytes).coerceAtMost(1.0)
                else -> 0.0
            }
        }
        return (have / mine.size).toFloat().coerceIn(0f, 1f)
    }
}

/**
 * Songs on their way from this device to an own.audio server (music-ios `UploadManager`), a few at
 * once. Per song: a link (`POST /uploads`, kind `track`, the exact size), the bytes streamed from
 * the picked document with exactly the link's headers, then `POST /tracks` with the song's id as
 * its `Idempotency-Key`, so a retry can't make two. The server reads the tags; the song is
 * private to its uploader, as on the web. Every step is written to [directory] before the next,
 * so work killed half-way goes on where it was.
 */
class MusicUploads(
    private val directory: File,
    /** The server's client once the saved servers are read; null when it is gone or not own.audio. */
    private val client: suspend (serverId: String) -> OwnAudioClient?,
    private val access: UploadFileAccess,
    private val scheduler: UploadScheduler,
    private val log: AppLog,
    /** A song was made on this server: the catalogue catches up. */
    private val onMade: (serverId: String) -> Unit = {},
    private val clock: Clock = Clock.systemUTC(),
    private val parallel: Int = PARALLEL,
) {
    private val index = UploadIndex(File(directory, "index.json"))
    private val lock = Mutex()
    private val _state = MutableStateFlow(UploadsSnapshot(index.load()))
    val state: StateFlow<UploadsSnapshot> = _state.asStateFlow()

    /** The songs being worked on now, to stop when the listener stops them. */
    private val running = ConcurrentHashMap<String, Job>()

    enum class Outcome { DONE, RETRY, FAILED }

    // region Changing

    /** Adds [songs] for [serverId] and starts the queue. Returns how many were added. */
    suspend fun add(songs: List<PickedSong>, serverId: String): Int {
        if (songs.isEmpty()) return 0
        val now = clock.millis()
        val added = songs.map {
            UploadJob(
                id = UUID.randomUUID().toString(),
                serverId = serverId,
                uri = it.uri,
                grant = it.grant,
                fileName = it.fileName,
                relativePath = it.relativePath,
                sizeBytes = it.sizeBytes,
                contentType = UploadPicking.contentType(it.fileName),
                addedAtMs = now,
            )
        }
        change { it + added }
        log.info("uploads", "${added.size} songs added")
        scheduler.enqueue()
        return added.size
    }

    /** Failed songs go again; one whose file is already in storage is only made again. */
    suspend fun retryFailed(serverId: String) {
        change { jobs ->
            jobs.map { if (it.serverId == serverId && it.stage == UploadStage.FAILED) it.copy(stage = if (it.uploaded) UploadStage.CREATING else UploadStage.WAITING, failure = null) else it }
        }
        scheduler.enqueue()
    }

    /** Stops what hasn't been sent; songs already made stay on the server. */
    suspend fun cancelAll(serverId: String) {
        val stopping = _state.value.on(serverId).filter { it.stage != UploadStage.DONE }.map { it.id }.toSet()
        stopping.forEach { running.remove(it)?.cancel() }
        change { jobs -> jobs.filterNot { it.id in stopping } }
        _state.update { s -> s.copy(sent = s.sent - stopping) }
    }

    /** Forgets the finished list of a server. */
    suspend fun clearFinished(serverId: String) {
        change { jobs -> jobs.filterNot { it.serverId == serverId && it.stage == UploadStage.DONE } }
    }

    /** A removed server's songs are forgotten. */
    suspend fun forgetServer(serverId: String) {
        _state.value.on(serverId).forEach { running.remove(it.id)?.cancel() }
        change { jobs -> jobs.filterNot { it.serverId == serverId } }
    }

    /** At launch: what is still to do goes on (WorkManager keeps its job; this is for one it lost). */
    fun resume() {
        if (_state.value.jobs.any { !it.isFinished }) scheduler.enqueue()
    }

    // endregion

    // region The work

    /**
     * Works through the queue, [parallel] songs at a time, picking up songs added meanwhile.
     * [attempt] counts the runs so far: a passing failure (no network, the server busy) waits for
     * the next run a few times before the song shows as failed.
     */
    suspend fun run(attempt: Int = 0): Outcome {
        val waiting = ConcurrentHashMap.newKeySet<String>()
        coroutineScope {
            val active = HashMap<String, Job>()
            while (true) {
                while (active.size < parallel) {
                    val next = _state.value.jobs.firstOrNull { !it.isFinished && it.id !in active && it.id !in waiting } ?: break
                    val work = launch { if (!process(next.id)) waiting += next.id }
                    active[next.id] = work
                    running[next.id] = work
                }
                if (active.isEmpty()) break
                select { active.values.forEach { work -> work.onJoin {} } }
                active.entries.removeAll { (id, work) ->
                    (work.isCompleted).also { done -> if (done) running.remove(id, work) }
                }
            }
        }
        val left = waiting.filter { id -> _state.value.jobs.any { it.id == id && !it.isFinished } }
        return when {
            left.isEmpty() -> Outcome.DONE
            attempt < MAX_ATTEMPTS -> Outcome.RETRY
            else -> {
                left.forEach { fail(it, UploadFailure(UploadFailure.NETWORK)) }
                Outcome.FAILED
            }
        }
    }

    /** One song as far as it goes: true when it is done or failed for good, false to wait. */
    private suspend fun process(id: String): Boolean {
        var job = job(id) ?: return true
        val client = client(job.serverId) ?: return fail(id, UploadFailure(UploadFailure.SERVER_GONE))
        try {
            if (!job.uploaded) {
                if (job.sizeBytes <= 0) return fail(id, UploadFailure(UploadFailure.FILE_EMPTY))
                // Asked before the request: a failure inside it would read as a lost connection.
                readable(job)
                if (!job.hasLink(clock.millis())) {
                    val link = client.createUpload(UploadKinds.TRACK, job.fileName, job.contentType, job.sizeBytes)
                    job = update(id) {
                        it.copy(
                            stage = UploadStage.SENDING, uploadId = link.uploadId, uploadUrl = link.url, uploadMethod = link.method,
                            uploadHeaders = link.headers, uploadExpiresAtMs = link.expiresAt.toEpochMilli(),
                        )
                    } ?: return true
                } else {
                    job = update(id) { it.copy(stage = UploadStage.SENDING) } ?: return true
                }
                val sending = job
                val body = DocumentBody(sending.sizeBytes, sending.uploadHeaders, { access.open(sending.uri) }) { sent ->
                    _state.update { it.copy(sent = it.sent + (id to sent)) }
                }
                try {
                    client.putUpload(link(sending), body)
                } catch (e: OwnAudioException.Http) {
                    if (transient(e)) throw e
                    // Storage said no to this link (expired, or the file changed): a retry asks for a new one.
                    update(id) { it.withoutLink() }
                    return fail(id, UploadFailure(UploadFailure.STORAGE_REFUSED, e.status))
                }
                job = update(id) { it.copy(stage = UploadStage.CREATING, uploaded = true) } ?: return true
                _state.update { it.copy(sent = it.sent - id) }
            }
            val uploadId = job.uploadId ?: return fail(id, UploadFailure(UploadFailure.OTHER))
            val track = client.createTrack(NewTrack(uploadId = uploadId, filename = job.fileName), idempotencyKey = job.id)
            val made = update(id) { it.copy(stage = UploadStage.DONE, trackId = track.id, failure = null).withoutLink() } ?: return true
            _state.update { it.copy(made = it.made + 1, sent = it.sent - id) }
            releaseUnused()
            onMade(made.serverId)
            return true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (unreadable(e)) return fail(id, UploadFailure(UploadFailure.FILE_GONE))
            if (transient(e)) {
                log.info("uploads", "a song waits: ${e.message}")
                _state.update { it.copy(sent = it.sent - id) }
                return false
            }
            return fail(id, failure(e))
        }
    }

    // endregion

    private fun job(id: String): UploadJob? = _state.value.jobs.firstOrNull { it.id == id }

    private fun readable(job: UploadJob) {
        val stream = try {
            access.open(job.uri)
        } catch (_: SecurityException) {
            null
        } ?: throw UnreadableDocument()
        stream.close()
    }

    private fun link(job: UploadJob) = UploadLink(job.uploadId!!, job.uploadUrl!!, job.uploadMethod ?: "PUT", job.uploadHeaders.orEmpty(), Instant.ofEpochMilli(job.uploadExpiresAtMs ?: 0))

    private suspend fun fail(id: String, failure: UploadFailure): Boolean {
        log.error("uploads", "a song stopped: ${failure.code} ${failure.status ?: ""}")
        update(id) { it.copy(stage = UploadStage.FAILED, failure = failure) }
        _state.update { it.copy(sent = it.sent - id) }
        return true
    }

    private suspend fun update(id: String, change: (UploadJob) -> UploadJob): UploadJob? = lock.withLock {
        val jobs = _state.value.jobs
        val i = jobs.indexOfFirst { it.id == id }
        if (i < 0) return@withLock null
        val changed = change(jobs[i])
        val next = jobs.toMutableList().apply { set(i, changed) }
        index.save(next)
        _state.update { it.copy(jobs = next) }
        changed
    }

    private suspend fun change(block: (List<UploadJob>) -> List<UploadJob>) {
        lock.withLock {
            val next = block(_state.value.jobs)
            index.save(next)
            _state.update { it.copy(jobs = next) }
        }
        releaseUnused()
    }

    /** Read permissions that no song still to go (or to try again) needs. */
    private val held = ConcurrentHashMap.newKeySet<String>().apply { addAll(_state.value.jobs.filter { it.stage != UploadStage.DONE }.map { it.grant }) }

    private fun releaseUnused() {
        val needed = _state.value.jobs.filter { it.stage != UploadStage.DONE }.map { it.grant }.toSet()
        held.addAll(needed)
        val gone = held.filter { it !in needed }
        gone.forEach { grant ->
            held.remove(grant)
            runCatching { access.release(grant) }
        }
    }

    private fun unreadable(e: Throwable): Boolean = generateSequence(e) { it.cause }.take(4).any { it is UnreadableDocument }

    private fun transient(e: Throwable): Boolean = when (e) {
        is OwnAudioException.Network, OwnAudioException.Offline -> true
        is OwnAudioException.Http -> e.status >= 500 || e.status == 429
        is OwnAudioException.Problem -> e.status >= 500 || e.status == 429
        is IOException -> true
        else -> false
    }

    private fun failure(e: Throwable): UploadFailure = when (e) {
        is OwnAudioException.SignInRefused, is OwnAudioException.SignedOut -> UploadFailure(UploadFailure.SIGN_IN)
        is OwnAudioException.Problem -> when {
            e.status == 401 -> UploadFailure(UploadFailure.SIGN_IN)
            e.status == 402 -> UploadFailure(UploadFailure.NO_ROOM)
            e.status == 403 || e.code == "forbidden" -> UploadFailure(UploadFailure.NOT_ALLOWED)
            else -> UploadFailure(UploadFailure.HTTP, e.status)
        }
        is OwnAudioException.Http -> when (e.status) {
            401 -> UploadFailure(UploadFailure.SIGN_IN)
            402 -> UploadFailure(UploadFailure.NO_ROOM)
            403 -> UploadFailure(UploadFailure.NOT_ALLOWED)
            else -> UploadFailure(UploadFailure.HTTP, e.status)
        }
        else -> UploadFailure(UploadFailure.OTHER)
    }

    companion object {
        /** Songs worked on at once; the rest wait, so their links don't expire unused. */
        const val PARALLEL = 3

        /** Runs that end with songs waiting on a passing failure before they show as failed. */
        const val MAX_ATTEMPTS = 5
    }
}

/** A document that can't be opened any more. */
internal class UnreadableDocument : IOException("document can't be read")

/**
 * A picked document's bytes, read anew each time the request is written: exactly [size] bytes,
 * with the type the link was signed with so OkHttp sends that header as it is.
 */
internal class DocumentBody(
    private val size: Long,
    headers: Map<String, String>?,
    private val open: () -> InputStream?,
    private val onSent: (Long) -> Unit,
) : RequestBody() {
    private val type: MediaType? = headers?.entries?.firstOrNull { it.key.equals("Content-Type", ignoreCase = true) }?.value?.toMediaTypeOrNull()

    override fun contentType(): MediaType? = type

    override fun contentLength(): Long = size

    override fun writeTo(sink: BufferedSink) {
        val input = try {
            open()
        } catch (_: SecurityException) {
            null
        } ?: throw UnreadableDocument()
        input.use { stream ->
            val buffer = ByteArray(64 * 1024)
            var sent = 0L
            var reported = 0L
            while (sent < size) {
                val read = stream.read(buffer, 0, minOf(buffer.size.toLong(), size - sent).toInt())
                if (read < 0) throw UnreadableDocument()
                sink.write(buffer, 0, read)
                sent += read
                if (sent - reported >= REPORT_EVERY || sent == size) {
                    reported = sent
                    onSent(sent)
                }
            }
        }
    }

    private companion object {
        const val REPORT_EVERY = 256 * 1024L
    }
}

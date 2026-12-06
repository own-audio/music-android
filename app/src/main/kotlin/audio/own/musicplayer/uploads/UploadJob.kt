package audio.own.musicplayer.uploads

import java.io.File
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** Where a song is on its way up. */
@Serializable
enum class UploadStage { WAITING, SENDING, CREATING, DONE, FAILED }

/** Why a song didn't go up; the upload screen says it in the app's words. */
@Serializable
data class UploadFailure(val code: String, val status: Int? = null) {
    companion object {
        const val FILE_GONE = "file_gone"
        const val FILE_EMPTY = "file_empty"
        const val FILE_UNREADABLE = "file_unreadable"
        const val STORAGE_REFUSED = "storage_refused"
        const val NOT_ALLOWED = "not_allowed"
        const val NO_ROOM = "no_room"
        const val SIGN_IN = "sign_in"
        const val NETWORK = "network"
        const val SERVER_GONE = "server_gone"
        const val HTTP = "http"
        const val OTHER = "other"
    }
}

/**
 * One song from this device: everything needed to go on after the app was killed. Its [id] is
 * also the `Idempotency-Key` of `POST /tracks`, so a retry can't make two songs.
 */
@Serializable
data class UploadJob(
    val id: String,
    val serverId: String,
    /** The picked document, read again when it goes up (`content://`, its permission kept). */
    val uri: String,
    /** The document or folder whose read permission covers [uri], given back at the end. */
    val grant: String,
    val fileName: String,
    /** Where below the picked folder; the file name itself for a picked file. */
    val relativePath: String,
    val sizeBytes: Long,
    val contentType: String,
    val addedAtMs: Long,
    val stage: UploadStage = UploadStage.WAITING,
    val uploadId: String? = null,
    val uploadUrl: String? = null,
    val uploadMethod: String? = null,
    val uploadHeaders: Map<String, String>? = null,
    val uploadExpiresAtMs: Long? = null,
    /** The file is in storage: a retry only makes the song. */
    val uploaded: Boolean = false,
    val trackId: String? = null,
    val failure: UploadFailure? = null,
) {
    val isFinished: Boolean get() = stage == UploadStage.DONE || stage == UploadStage.FAILED

    /** A link that is still good for a while: a large file takes minutes to go up. */
    fun hasLink(nowMs: Long): Boolean = uploadId != null && uploadUrl != null && (uploadExpiresAtMs ?: 0) > nowMs + LINK_MARGIN_MS

    fun withoutLink() = copy(uploadId = null, uploadUrl = null, uploadMethod = null, uploadHeaders = null, uploadExpiresAtMs = null)

    companion object {
        const val LINK_MARGIN_MS = 5 * 60_000L
    }
}

/** Every song on its way, in one small JSON file written whole after each change. */
internal class UploadIndex(private val file: File) {
    private val serializer = ListSerializer(UploadJob.serializer())

    fun load(): List<UploadJob> = try {
        if (file.isFile) json.decodeFromString(serializer, file.readText()) else emptyList()
    } catch (_: Exception) {
        emptyList()
    }

    fun save(jobs: List<UploadJob>) {
        file.parentFile?.mkdirs()
        val temp = File(file.parentFile, "${file.name}.tmp")
        temp.writeText(json.encodeToString(serializer, jobs))
        if (!temp.renameTo(file)) {
            file.delete()
            temp.renameTo(file)
        }
    }

    private companion object {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    }
}

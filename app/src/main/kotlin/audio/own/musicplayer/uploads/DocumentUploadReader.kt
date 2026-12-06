package audio.own.musicplayer.uploads

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.core.net.toUri
import java.io.InputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The Storage Access Framework: what the system's file picker handed back, as songs. A picked
 * document's or folder's read permission is kept (`takePersistableUriPermission`) while its songs
 * wait, so the upload can read them again after a restart, and given back when they are up.
 */
class DocumentUploadReader(context: Context) : UploadFileAccess {
    private val resolver: ContentResolver = context.applicationContext.contentResolver

    /** Choose Songs…: the audio files among [uris], in the order picked. */
    suspend fun documents(uris: List<String>): List<PickedSong> = withContext(Dispatchers.IO) {
        uris.mapNotNull { text ->
            val uri = text.toUri()
            val (name, listed) = describe(uri) ?: return@mapNotNull null
            if (!UploadPicking.isAudio(name)) return@mapNotNull null
            keep(uri)
            PickedSong(text, text, name, name, size(uri, listed))
        }
    }

    /** Choose a Folder…: every song below the folder, subfolders too, in album order. */
    suspend fun folder(tree: String): List<PickedSong> = withContext(Dispatchers.IO) {
        val treeUri = tree.toUri()
        val rootId = DocumentsContract.getTreeDocumentId(treeUri)
        val found = UploadPicking.songs({ id -> children(treeUri, id) }, rootId)
        if (found.isNotEmpty()) keep(treeUri)
        found.map { song ->
            val uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, song.documentId)
            PickedSong(uri.toString(), tree, song.fileName, song.relativePath, size(uri, song.sizeBytes))
        }
    }

    override fun open(uri: String): InputStream? = resolver.openInputStream(uri.toUri())

    override fun release(grant: String) {
        runCatching { resolver.releasePersistableUriPermission(grant.toUri(), Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    }

    private fun children(tree: Uri, documentId: String): List<UploadPicking.Entry> {
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, documentId)
        val entries = mutableListOf<UploadPicking.Entry>()
        runCatching {
            resolver.query(
                uri,
                arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE),
                null, null, null,
            )?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getString(0) ?: continue
                    val name = c.getString(1) ?: continue
                    entries += UploadPicking.Entry(id, name, c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR, if (c.isNull(3)) -1L else c.getLong(3))
                }
            }
        }
        return entries
    }

    private fun keep(uri: Uri) {
        // Some providers give no persistable permission; the upload then works while the app lives.
        runCatching { resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    }

    private fun describe(uri: Uri): Pair<String, Long>? = runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (!c.moveToFirst()) return@use null
            (c.getString(0) ?: uri.lastPathSegment.orEmpty()) to (if (c.isNull(1)) -1L else c.getLong(1))
        }
    }.getOrNull()

    /** The size goes into the upload link and must be exact: the provider's figure, else the bytes counted. */
    private fun size(uri: Uri, listed: Long): Long = listed.takeIf { it >= 0 }
        ?: runCatching { resolver.openAssetFileDescriptor(uri, "r")?.use { it.length } }.getOrNull()?.takeIf { it >= 0 }
        ?: runCatching { resolver.openInputStream(uri)?.use { s -> s.skip(Long.MAX_VALUE) } }.getOrNull()
        ?: 0L
}

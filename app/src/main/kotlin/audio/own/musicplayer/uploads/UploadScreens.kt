package audio.own.musicplayer.uploads

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import audio.own.core.designsystem.theme.AppBrand
import audio.own.core.designsystem.theme.LocalPalette
import audio.own.core.designsystem.theme.Tokens
import audio.own.musicplayer.R
import audio.own.musicplayer.app.UiText
import audio.own.musicplayer.app.text
import audio.own.musicplayer.ui.ButtonRow
import audio.own.musicplayer.ui.NoteRow
import audio.own.musicplayer.ui.Page
import audio.own.musicplayer.ui.RowDivider
import audio.own.musicplayer.ui.Section
import audio.own.core.strings.R as SR

/** The web app's page for adding music, as the guide and the upload screen offer it. */
data class AddMusicLinks(val uploadPage: String, val webName: String) {
    companion object {
        fun of(host: String) = AddMusicLinks(OwnAudioWeb.uploadPage(host), OwnAudioWeb.displayName(host))
    }
}

/** The bottom of Home or the Upload button: "Songs left to upload: 3" or "Songs not uploaded: 1". */
data class UploadStatus(val pending: Int, val failed: Int, val progress: Float) {
    companion object {
        /** Null when nothing on the server is going up or has failed. */
        fun of(snapshot: UploadsSnapshot, serverId: String): UploadStatus? {
            val pending = snapshot.pendingCount(serverId)
            val failed = snapshot.failedCount(serverId)
            return if (pending == 0 && failed == 0) null else UploadStatus(pending, failed, snapshot.progress(serverId))
        }
    }
}

/** A failed song in the upload list, with why. */
data class FailedSong(val id: String, val fileName: String, val message: UiText)

data class UploadMusicUi(
    val links: AddMusicLinks,
    val total: Int = 0,
    val pending: Int = 0,
    val done: Int = 0,
    val failed: List<FailedSong> = emptyList(),
    val progress: Float = 0f,
    /** "No songs there…" after a pick that had none. */
    val notice: UiText? = null,
    /** Reading what was picked (a big folder takes a moment). */
    val reading: Boolean = false,
) {
    companion object {
        fun of(snapshot: UploadsSnapshot, serverId: String, links: AddMusicLinks, notice: UiText? = null, reading: Boolean = false): UploadMusicUi {
            val mine = snapshot.on(serverId)
            return UploadMusicUi(
                links = links,
                total = mine.size,
                pending = snapshot.pendingCount(serverId),
                done = snapshot.doneCount(serverId),
                failed = mine.filter { it.stage == UploadStage.FAILED }.map { FailedSong(it.id, it.fileName, (it.failure ?: UploadFailure(UploadFailure.OTHER)).message()) },
                progress = snapshot.progress(serverId),
                notice = notice,
                reading = reading,
            )
        }
    }
}

/** A song's failure in the app's words. */
fun UploadFailure.message(): UiText = when (code) {
    UploadFailure.FILE_GONE -> UiText(R.string.upload_file_gone)
    UploadFailure.FILE_EMPTY -> UiText(R.string.upload_file_empty)
    UploadFailure.FILE_UNREADABLE -> UiText(R.string.upload_file_unreadable)
    UploadFailure.STORAGE_REFUSED -> UiText.of(R.string.upload_storage_refused, status ?: 0)
    UploadFailure.NOT_ALLOWED -> UiText(R.string.upload_not_allowed)
    UploadFailure.NO_ROOM -> UiText(R.string.upload_no_room)
    UploadFailure.SIGN_IN -> UiText(SR.string.error_sign_in_refused)
    UploadFailure.NETWORK -> UiText(SR.string.error_network)
    UploadFailure.SERVER_GONE -> UiText(R.string.upload_server_gone)
    UploadFailure.HTTP -> status?.let { UiText.of(SR.string.error_http, it) } ?: UiText(SR.string.error_generic)
    else -> UiText(SR.string.error_generic)
}

class UploadActions(
    val onBack: () -> Unit,
    val onChooseSongs: () -> Unit,
    val onChooseFolder: () -> Unit,
    val onRetry: () -> Unit,
    val onStop: () -> Unit,
    val onClear: () -> Unit,
    val onOpenWeb: () -> Unit,
    val onSendLink: () -> Unit,
)

/**
 * Upload Music (music-ios `UploadMusicView`): songs, several at once, or a whole folder from the
 * system's file picker, then how far they are. The upload goes on in the background.
 */
@Composable
fun UploadMusicContent(ui: UploadMusicUi, actions: UploadActions) {
    val palette = LocalPalette.current
    Page(title = stringResource(R.string.upload_music), onBack = actions.onBack) {
        Section(header = null, footer = stringResource(R.string.upload_pick_footer)) {
            ButtonRow(
                stringResource(R.string.choose_songs), onClick = actions.onChooseSongs, icon = Icons.Filled.MusicNote,
                color = MaterialTheme.colorScheme.primary, enabled = !ui.reading, modifier = Modifier.testTag("upload.songs"),
            )
            RowDivider()
            ButtonRow(
                stringResource(R.string.choose_a_folder), onClick = actions.onChooseFolder, icon = Icons.Filled.CreateNewFolder,
                color = MaterialTheme.colorScheme.primary, enabled = !ui.reading, working = ui.reading, modifier = Modifier.testTag("upload.folders"),
            )
        }

        ui.notice?.let { notice -> Section(header = null) { NoteRow(notice.text(), color = palette.muted) } }

        if (ui.total > 0) {
            Section(header = stringResource(R.string.this_upload), footer = if (ui.pending > 0) stringResource(R.string.upload_goes_on) else null) {
                when {
                    ui.pending > 0 -> Column(
                        Modifier.fillMaxWidth().padding(horizontal = Tokens.Spacing.lg, vertical = Tokens.Spacing.md).testTag("upload.progress"),
                        verticalArrangement = Arrangement.spacedBy(Tokens.Spacing.sm),
                    ) {
                        Text(stringResource(R.string.uploaded_of, ui.done + ui.failed.size, ui.total))
                        LinearProgressIndicator(progress = { ui.progress }, modifier = Modifier.fillMaxWidth())
                    }
                    ui.failed.isEmpty() -> Row(
                        Modifier.fillMaxWidth().heightIn(min = Tokens.minTarget).padding(horizontal = Tokens.Spacing.lg).testTag("upload.done"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Tokens.Spacing.md),
                    ) {
                        Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = palette.success)
                        Text(stringResource(R.string.songs_uploaded, ui.done), color = palette.success)
                    }
                }
                ui.failed.forEach { song ->
                    if (ui.pending > 0 || song != ui.failed.first()) RowDivider()
                    Column(Modifier.fillMaxWidth().padding(horizontal = Tokens.Spacing.lg, vertical = Tokens.Spacing.sm)) {
                        Text(song.fileName, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(song.message.text(), style = MaterialTheme.typography.bodySmall, color = palette.error)
                    }
                }
                if (ui.failed.isNotEmpty()) {
                    RowDivider()
                    ButtonRow(stringResource(SR.string.try_again), onClick = actions.onRetry, color = MaterialTheme.colorScheme.primary, modifier = Modifier.testTag("upload.retry"))
                }
                RowDivider()
                if (ui.pending > 0) {
                    ButtonRow(stringResource(R.string.stop_uploading), onClick = actions.onStop, color = palette.error, modifier = Modifier.testTag("upload.stop"))
                } else {
                    ButtonRow(stringResource(R.string.clear_list), onClick = actions.onClear, color = MaterialTheme.colorScheme.primary, modifier = Modifier.testTag("upload.clear"))
                }
            }
        }

        Section(header = stringResource(R.string.from_a_computer), footer = stringResource(R.string.upload_computer_footer)) {
            ButtonRow(stringResource(R.string.open_web, ui.links.webName), onClick = actions.onOpenWeb, icon = Icons.Filled.OpenInBrowser, color = MaterialTheme.colorScheme.primary)
            RowDivider()
            ButtonRow(stringResource(R.string.send_link_to_computer), onClick = actions.onSendLink, icon = Icons.AutoMirrored.Filled.Send, color = MaterialTheme.colorScheme.primary)
        }
    }
}

/**
 * How music gets onto an own.audio server (music-ios `AddMusicGuide`): it has none of its own,
 * the listener brings their files, from this device or from a computer on the web. Nearly everyone
 * who made an account in the app left with an empty library and no idea where the music goes in,
 * so an empty Home shows this, [highlighted], instead of a bare "library is empty"; Settings keeps it.
 */
@Composable
fun AddMusicGuide(
    links: AddMusicLinks,
    canUpload: Boolean,
    onUpload: () -> Unit,
    onOpenWeb: () -> Unit,
    onSendLink: () -> Unit,
    modifier: Modifier = Modifier,
    highlighted: Boolean = true,
) {
    val palette = LocalPalette.current
    val shape = RoundedCornerShape(AppBrand.radii.card)
    val tablet = LocalConfiguration.current.smallestScreenWidthDp >= 600
    // On a tablet the card keeps a readable width, in the middle.
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier
                .widthIn(max = 640.dp)
                .fillMaxWidth()
                .then(
                    if (highlighted) {
                        Modifier.background(palette.accent.copy(alpha = 0.08f), shape).border(BorderStroke(1.5.dp, palette.accent.copy(alpha = 0.5f)), shape)
                    } else {
                        Modifier
                    },
                )
                .padding(Tokens.Spacing.lg)
                .testTag("addMusic"),
            verticalArrangement = Arrangement.spacedBy(Tokens.Spacing.md),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Tokens.Spacing.sm)) {
                Icon(Icons.Filled.LibraryMusic, contentDescription = null, tint = palette.accent)
                Text(stringResource(R.string.add_your_music), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = palette.accent)
            }
            Text(stringResource(R.string.add_music_intro), style = MaterialTheme.typography.bodyMedium)
            Button(
                onClick = onUpload,
                enabled = canUpload,
                modifier = Modifier.fillMaxWidth().heightIn(min = Tokens.minTarget).testTag("addMusic.upload"),
            ) {
                Icon(Icons.Filled.FileUpload, contentDescription = null)
                Text(
                    stringResource(if (tablet) R.string.upload_from_this_tablet else R.string.upload_from_this_phone),
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(start = Tokens.Spacing.sm),
                )
            }
            Text(stringResource(R.string.add_music_upload_footnote), style = MaterialTheme.typography.bodySmall, color = palette.muted)

            HorizontalDivider(color = palette.border)

            Text(stringResource(R.string.or_from_a_computer), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
            Text(stringResource(R.string.add_music_computer_text, links.webName), style = MaterialTheme.typography.bodyMedium)
            // One under the other: side by side, the server's address doesn't fit on a phone.
            Column(verticalArrangement = Arrangement.spacedBy(Tokens.Spacing.sm)) {
                OutlinedButton(onClick = onOpenWeb, modifier = Modifier.fillMaxWidth().heightIn(min = Tokens.minTarget).testTag("addMusic.open")) {
                    Icon(Icons.Filled.OpenInBrowser, contentDescription = null, modifier = Modifier.size(18.dp))
                    Text(stringResource(R.string.open_web, links.webName), modifier = Modifier.padding(start = Tokens.Spacing.sm))
                }
                OutlinedButton(onClick = onSendLink, modifier = Modifier.fillMaxWidth().heightIn(min = Tokens.minTarget).testTag("addMusic.share")) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(18.dp))
                    Text(stringResource(R.string.send_link), modifier = Modifier.padding(start = Tokens.Spacing.sm))
                }
            }
            Text(stringResource(R.string.add_music_audiobooks), style = MaterialTheme.typography.bodySmall, color = palette.muted)
        }
    }
}

/** Settings → Add Music: the same guide, plain. */
@Composable
fun AddMusicPage(links: AddMusicLinks, canUpload: Boolean, onBack: () -> Unit, onUpload: () -> Unit, onOpenWeb: () -> Unit, onSendLink: () -> Unit) {
    Page(title = stringResource(R.string.add_music), onBack = onBack) {
        AddMusicGuide(links, canUpload, onUpload, onOpenWeb, onSendLink, Modifier.padding(Tokens.Spacing.screenEdge), highlighted = false)
    }
}

/** What the upload screen asks the system for. */
class UploadPickers(val songs: () -> Unit, val folder: () -> Unit)

@Composable
fun rememberUploadPickers(onDocuments: (List<String>) -> Unit, onFolder: (String) -> Unit): UploadPickers {
    val documents = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> if (uris.isNotEmpty()) onDocuments(uris.map { it.toString() }) }
    val tree = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> uri?.let { onFolder(it.toString()) } }
    return remember(documents, tree) {
        UploadPickers(
            songs = { documents.launch(arrayOf("audio/*", "application/ogg", "video/webm")) },
            folder = { tree.launch(null) },
        )
    }
}

/** The share sheet with the web app's upload page, to open it on a computer. */
fun sendLink(context: Context, url: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, url)
    try {
        context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: ActivityNotFoundException) {
    }
}

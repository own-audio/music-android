package audio.own.musicplayer.uploads

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import audio.own.musicplayer.AppContainer
import audio.own.musicplayer.R
import audio.own.musicplayer.app.UiText
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Upload Music for the active server. */
@UnstableApi
@Composable
fun UploadRoute(container: AppContainer, onBack: () -> Unit) {
    val servers by container.servers.state.collectAsStateWithLifecycle()
    val server = servers.active
    if (server == null || !container.canUpload(server.id)) {
        LaunchedEffect(Unit) { onBack() }
        return
    }
    val snapshot by container.uploads.state.collectAsStateWithLifecycle()
    var notice by remember { mutableStateOf<UiText?>(null) }
    var reading by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val links = remember(server.host) { AddMusicLinks.of(server.host) }
    val uriHandler = LocalUriHandler.current

    fun take(read: suspend () -> List<PickedSong>) {
        reading = true
        notice = null
        // Outside the screen: a big folder read to the end even if the listener leaves meanwhile.
        container.scope.launch {
            val added = try {
                withContext(Dispatchers.IO) { container.uploads.add(read(), server.id) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                container.log.error("uploads", "reading the picked files failed: ${e.message}")
                0
            }
            notice = if (added == 0) UiText(R.string.upload_no_songs) else null
            reading = false
        }
    }

    val pickers = rememberUploadPickers(
        onDocuments = { uris -> take { container.uploadReader.documents(uris) } },
        onFolder = { tree -> take { container.uploadReader.folder(tree) } },
    )
    UploadMusicContent(
        ui = UploadMusicUi.of(snapshot, server.id, links, notice, reading),
        actions = UploadActions(
            onBack = onBack,
            onChooseSongs = pickers.songs,
            onChooseFolder = pickers.folder,
            onRetry = { container.scope.launch { container.uploads.retryFailed(server.id) } },
            onStop = { container.scope.launch { container.uploads.cancelAll(server.id) } },
            onClear = {
                container.scope.launch {
                    container.uploads.cancelAll(server.id)
                    container.uploads.clearFinished(server.id)
                }
            },
            onOpenWeb = { runCatching { uriHandler.openUri(links.uploadPage) } },
            onSendLink = { sendLink(context, links.uploadPage) },
        ),
    )
}

/** Settings → Add Music for the active own.audio server. */
@UnstableApi
@Composable
fun AddMusicRoute(container: AppContainer, onBack: () -> Unit, onUpload: () -> Unit) {
    val servers by container.servers.state.collectAsStateWithLifecycle()
    val offline by container.offlineState.collectAsStateWithLifecycle()
    val server = servers.active
    if (server == null) {
        LaunchedEffect(Unit) { onBack() }
        return
    }
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val links = remember(server.host) { AddMusicLinks.of(server.host) }
    AddMusicPage(
        links = links,
        canUpload = container.canUpload(server.id) && !offline.isOffline,
        onBack = onBack,
        onUpload = onUpload,
        onOpenWeb = { runCatching { uriHandler.openUri(links.uploadPage) } },
        onSendLink = { sendLink(context, links.uploadPage) },
    )
}

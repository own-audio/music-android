package audio.own.musicplayer.screens

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import audio.own.core.designsystem.theme.AccentChoice
import audio.own.core.designsystem.theme.OwnAudioTheme
import audio.own.core.servers.ServerAuth
import audio.own.core.servers.ServerRecord
import audio.own.core.servers.StoredTokens
import audio.own.music.library.model.Album
import audio.own.musicplayer.app.Load
import audio.own.musicplayer.app.UiText
import audio.own.musicplayer.home.HomeContent
import audio.own.musicplayer.home.HomeUi
import audio.own.musicplayer.library.HomeContentState
import audio.own.musicplayer.library.LibraryContent
import audio.own.musicplayer.uploads.AddMusicLinks
import audio.own.musicplayer.uploads.AddMusicPage
import audio.own.musicplayer.uploads.FailedSong
import audio.own.musicplayer.uploads.UploadActions
import audio.own.musicplayer.uploads.UploadFailure
import audio.own.musicplayer.uploads.UploadMusicContent
import audio.own.musicplayer.uploads.UploadMusicUi
import audio.own.musicplayer.uploads.UploadStatus
import audio.own.musicplayer.uploads.message
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Adding music: an empty own.audio library's Add Your Music card, Upload Music with songs going
 * up and some failed, Home and the Library tab with Upload in sight, and Settings → Add Music; in
 * light, dark, Czech and at twice the font size. Record with `:app:recordRoborazziPlayDebug`.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class UploadScreenshotTest {
    @get:Rule val compose = createComposeRule()

    private val servers = listOf(ServerRecord("s", "own_audio", "own.audio", "https://api.own.audio", ServerAuth.OwnAudio("a@example.com", StoredTokens("a", "r", 0))))
    private val links = AddMusicLinks.of("https://api.own.audio")

    private fun shoot(name: String, dark: Boolean, content: @Composable () -> Unit) {
        compose.setContent {
            OwnAudioTheme(accent = AccentChoice.APP, darkTheme = dark, reduceMotion = true) {
                Surface(color = MaterialTheme.colorScheme.background) { content() }
            }
        }
        compose.onRoot().captureRoboImage("src/test/screenshots/$name.png")
    }

    @Composable
    private fun EmptyHome() = HomeContent(
        ui = HomeUi(content = Load.Loaded(HomeContentState()), servers = servers, activeId = "s", canUpload = true, addMusic = links),
        onSelectServer = {}, onOfflineMode = {}, onSettings = {}, onShuffleAll = {}, onRefresh = {}, onRetry = {}, onAlbum = {}, onPlaylist = {}, onShelf = {},
    )

    @Composable
    private fun UploadingHome() = HomeContent(
        ui = HomeUi(
            content = Load.Loaded(HomeContentState(newest = listOf(Album("s|a1", "Jazz Sampler", artist = "Kevin MacLeod"), Album("s|a2", "The Run", artist = "Kai Engel")))),
            servers = servers,
            activeId = "s",
            canUpload = true,
            addMusic = links,
            uploadStatus = UploadStatus(pending = 9, failed = 0, progress = 0.4f),
        ),
        onSelectServer = {}, onOfflineMode = {}, onSettings = {}, onShuffleAll = {}, onRefresh = {}, onRetry = {}, onAlbum = {}, onPlaylist = {}, onShelf = {},
    )

    private val actions = UploadActions({}, {}, {}, {}, {}, {}, {}, {})

    @Composable
    private fun Upload() = UploadMusicContent(
        ui = UploadMusicUi(
            links = links,
            total = 14,
            pending = 9,
            done = 4,
            failed = listOf(FailedSong("f1", "07 Interlude.flac", UploadFailure(UploadFailure.STORAGE_REFUSED, 403).message())),
            progress = 0.38f,
        ),
        actions = actions,
    )

    @Composable
    private fun UploadDone() = UploadMusicContent(UploadMusicUi(links = links, total = 12, done = 12, progress = 1f), actions)

    @Composable
    private fun UploadNothing() = UploadMusicContent(UploadMusicUi(links = links, notice = UiText(audio.own.musicplayer.R.string.upload_no_songs)), actions)

    @Test fun emptyHomeLight() = shoot("home_empty_light", false) { EmptyHome() }
    @Test fun emptyHomeDark() = shoot("home_empty_dark", true) { EmptyHome() }
    @Test @Config(qualifiers = "+cs") fun emptyHomeCzech() = shoot("home_empty_cs", false) { EmptyHome() }
    @Test @Config(fontScale = 2f) fun emptyHomeLargestText() = shoot("home_empty_font200", false) { EmptyHome() }
    @Test @Config(qualifiers = "w800dp-h1280dp-xhdpi") fun emptyHomeTablet() = shoot("home_empty_tablet", false) { EmptyHome() }

    @Test fun uploadLight() = shoot("upload_light", false) { Upload() }
    @Test fun uploadDark() = shoot("upload_dark", true) { Upload() }
    @Test @Config(qualifiers = "+cs") fun uploadCzech() = shoot("upload_cs", false) { Upload() }
    @Test @Config(fontScale = 2f) fun uploadLargestText() = shoot("upload_font200", false) { Upload() }
    @Test fun uploadDoneLight() = shoot("upload_done_light", false) { UploadDone() }
    @Test fun uploadNothingLight() = shoot("upload_nothing_light", false) { UploadNothing() }

    @Test fun homeUploadingLight() = shoot("home_uploading_light", false) { UploadingHome() }
    @Test @Config(qualifiers = "+cs") fun homeUploadingCzech() = shoot("home_uploading_cs", false) { UploadingHome() }
    @Test fun libraryUploadLight() = shoot("library_upload_light", false) { LibraryContent(concerts = false, identify = true, onUpload = {}) {} }
    @Test fun addMusicLight() = shoot("add_music_light", false) { AddMusicPage(links, canUpload = true, onBack = {}, onUpload = {}, onOpenWeb = {}, onSendLink = {}) }
}

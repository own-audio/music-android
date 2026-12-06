package audio.own.musicplayer.uploads

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which picked files are songs, the folder walk and its order, and where the web app is. */
class UploadPickingTest {
    /** A pretend documents provider: paths as ids, folders end in `/`. */
    private fun tree(vararg files: String) = UploadPicking.Tree { parent ->
        val prefix = if (parent == "root") "" else "$parent/"
        files.filter { it.startsWith(prefix) }
            .map { it.removePrefix(prefix).substringBefore('/') to it.removePrefix(prefix).contains('/') }
            .distinct()
            .map { (name, folder) -> UploadPicking.Entry("$prefix$name", name, folder, if (folder) -1 else name.length.toLong()) }
    }

    @Test
    fun `a folder is walked down in album order, and covers, notes and hidden files stay behind`() {
        val found = UploadPicking.songs(
            tree(
                "CD2/01 Later.flac", "CD1/10 Ten.mp3", "CD1/2 Two.MP3", "CD1/cover.jpg", "notes.txt",
                ".DS_Store", ".hidden/01 Secret.mp3", "CD1/03 Three.m4a", "CD1/._03 Three.m4a",
            ),
            "root",
        )
        assertEquals(listOf("CD1/2 Two.MP3", "CD1/03 Three.m4a", "CD1/10 Ten.mp3", "CD2/01 Later.flac"), found.map { it.relativePath })
        assertEquals(listOf("2 Two.MP3", "03 Three.m4a", "10 Ten.mp3", "01 Later.flac"), found.map { it.fileName })
        assertEquals("CD1/2 Two.MP3", found.first().documentId)
        assertEquals("2 Two.MP3".length.toLong(), found.first().sizeBytes)
    }

    @Test
    fun `songs straight in the picked folder come before its subfolders`() {
        val found = UploadPicking.songs(tree("b.opus", "a.ogg", "Bonus/z.wav"), "root")
        assertEquals(listOf("a.ogg", "b.opus", "Bonus/z.wav"), found.map { it.relativePath })
    }

    @Test
    fun `the web app's extensions are songs, anything else is not`() {
        for (ext in listOf("mp3", "m4a", "m4b", "ogg", "opus", "flac", "wav", "aac", "wma", "webm", "aif", "aiff", "alac")) {
            assertTrue(ext, UploadPicking.isAudio("Song.${ext.uppercase()}"))
        }
        assertFalse(UploadPicking.isAudio("cover.jpg"))
        assertFalse(UploadPicking.isAudio("readme.pdf"))
        assertFalse(UploadPicking.isAudio("mp3"))
        assertEquals("audio/flac", UploadPicking.contentType("a.FLAC"))
        assertEquals("audio/mpeg", UploadPicking.contentType("a.mp3"))
        assertEquals("audio/mp4", UploadPicking.contentType("a.m4a"))
    }

    @Test
    fun `names compare as a person reads them`() {
        val names = listOf("Track 10", "track 2", "Track 1", "Track 01b", "Intro")
        assertEquals(listOf("Intro", "Track 1", "Track 01b", "track 2", "Track 10"), names.sortedWith(UploadPicking::naturalCompare))
    }

    @Test
    fun `the hosted service's web app is on its own host, a server someone runs serves its own`() {
        assertEquals("https://app.own.audio", OwnAudioWeb.address("https://api.own.audio"))
        assertEquals("https://app.own.audio", OwnAudioWeb.address("https://API.own.audio/"))
        assertEquals("http://192.168.1.20:8099", OwnAudioWeb.address("http://192.168.1.20:8099"))
        assertEquals("https://music.example.com", OwnAudioWeb.address("music.example.com"))
        assertEquals("https://app.own.audio/music/upload", OwnAudioWeb.uploadPage("https://api.own.audio"))
        assertEquals("192.168.1.20:8099", OwnAudioWeb.displayName("http://192.168.1.20:8099/"))
        assertEquals("app.own.audio", OwnAudioWeb.displayName("https://api.own.audio"))
    }
}

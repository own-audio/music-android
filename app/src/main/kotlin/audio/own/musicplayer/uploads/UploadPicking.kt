package audio.own.musicplayer.uploads

/**
 * Which of the files and folders picked in the system's file picker are songs to upload (music-ios
 * `UploadPicking`): every audio file, the folders walked all the way down, in album order. The
 * same extensions as the web app's upload, so both take the same files.
 */
object UploadPicking {
    val audioExtensions = setOf("mp3", "m4a", "m4b", "ogg", "opus", "flac", "wav", "aac", "wma", "webm", "aif", "aiff", "alac")

    fun extension(name: String): String = name.substringAfterLast('.', "").lowercase()

    fun isAudio(name: String): Boolean = extension(name) in audioExtensions

    /** The type the upload link is asked for; the storage gets exactly this. */
    fun contentType(name: String): String = when (extension(name)) {
        "mp3" -> "audio/mpeg"
        "m4a", "m4b", "alac" -> "audio/mp4"
        "aac" -> "audio/aac"
        "flac" -> "audio/flac"
        "wav" -> "audio/wav"
        "aif", "aiff" -> "audio/aiff"
        "ogg" -> "audio/ogg"
        "opus" -> "audio/opus"
        "wma" -> "audio/x-ms-wma"
        "webm" -> "audio/webm"
        else -> "application/octet-stream"
    }

    /** One entry of a picked folder, as the documents provider lists it. */
    data class Entry(val documentId: String, val name: String, val isFolder: Boolean, val sizeBytes: Long = -1)

    /** A picked folder: what is in each of its folders. */
    fun interface Tree {
        fun children(documentId: String): List<Entry>
    }

    /** One song found in a folder, and where below it. */
    data class Found(val documentId: String, val relativePath: String, val fileName: String, val sizeBytes: Long)

    /**
     * The songs below [rootId]: hidden files and folders are skipped, as are covers, notes and
     * anything else that is not audio. Album order: by folder, then by name, the way the files sit
     * on disk ("01 …" before "02 …", "2" before "10").
     */
    fun songs(tree: Tree, rootId: String): List<Found> {
        val found = mutableListOf<Found>()
        fun walk(id: String, path: String, depth: Int) {
            // A link back up the tree can't keep the walk going for ever.
            if (depth > MAX_DEPTH) return
            for (entry in tree.children(id)) {
                if (entry.name.startsWith(".")) continue
                val relative = if (path.isEmpty()) entry.name else "$path/${entry.name}"
                if (entry.isFolder) walk(entry.documentId, relative, depth + 1) else if (isAudio(entry.name)) found += Found(entry.documentId, relative, entry.name, entry.sizeBytes)
            }
        }
        walk(rootId, "", 0)
        return found.sortedWith { a, b ->
            val byFolder = naturalCompare(a.relativePath.substringBeforeLast('/', ""), b.relativePath.substringBeforeLast('/', ""))
            if (byFolder != 0) byFolder else naturalCompare(a.fileName, b.fileName)
        }
    }

    /** Names as a person reads them: case aside, and runs of digits by their value. */
    fun naturalCompare(a: String, b: String): Int {
        var i = 0
        var j = 0
        while (i < a.length && j < b.length) {
            val ca = a[i]
            val cb = b[j]
            if (ca.isDigit() && cb.isDigit()) {
                val si = i
                val sj = j
                while (i < a.length && a[i].isDigit()) i++
                while (j < b.length && b[j].isDigit()) j++
                val na = a.substring(si, i).trimStart('0')
                val nb = b.substring(sj, j).trimStart('0')
                if (na.length != nb.length) return na.length - nb.length
                val byValue = na.compareTo(nb)
                if (byValue != 0) return byValue
            } else {
                val byChar = ca.lowercaseChar().compareTo(cb.lowercaseChar())
                if (byChar != 0) return byChar
                i++
                j++
            }
        }
        return (a.length - i) - (b.length - j)
    }

    private const val MAX_DEPTH = 32
}

/**
 * Where an own.audio server's web app is, for adding music from a computer (music-ios
 * `ownAudioWebAddress`): the hosted service's API and web app are on different hosts; a server
 * someone runs serves its web app at its own address.
 */
object OwnAudioWeb {
    fun address(host: String): String {
        val trimmed = host.trim().trimEnd('/')
        val withScheme = if (trimmed.contains("://")) trimmed else "https://$trimmed"
        val name = withScheme.substringAfter("://").substringBefore('/').substringBefore(':').lowercase()
        return when (name) {
            "api.own.audio" -> "https://app.own.audio"
            else -> withScheme
        }
    }

    /** The web app's page for adding music. */
    fun uploadPage(host: String): String = "${address(host)}/music/upload"

    /** "app.own.audio", "192.168.1.20:8099": the address as the guide names it. */
    fun displayName(host: String): String = address(host).substringAfter("://").substringBefore('/')
}

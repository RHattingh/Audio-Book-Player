package com.bookplayer.app.data

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Walks the folder the user picked and turns what it finds into books:
 *  - a sub-folder with audio files is one book (files in natural order);
 *  - a sub-folder with several .m4b/.m4a files is split only if their album tags name
 *    different books (e.g. an author folder); parts of one book stay together;
 *  - audio files directly in the picked folder are grouped by album tag, untagged ones
 *    are books of their own.
 */
class LibraryScanner(private val context: Context, private val dao: BookDao) {

    private data class Doc(val id: String, val name: String, val mime: String, val uri: Uri) {
        val isDir get() = mime == DocumentsContract.Document.MIME_TYPE_DIR
        val ext get() = name.substringAfterLast('.', "").lowercase()
        val isAudio get() = !isDir && ext in AUDIO_EXTENSIONS
        val isImage get() = !isDir && ext in IMAGE_EXTENSIONS
    }

    private data class FoundBook(val id: String, val name: String, val files: List<Doc>, val folderImages: List<Doc>)

    suspend fun scan(treeUri: Uri, onProgress: (String) -> Unit = {}) = withContext(Dispatchers.IO) {
        val found = mutableListOf<FoundBook>()
        val rootId = DocumentsContract.getTreeDocumentId(treeUri)
        walk(treeUri, rootId, DocumentsContract.buildDocumentUriUsingTree(treeUri, rootId), "", 0, found)

        val existing = dao.getAllBooks().associateBy { it.id }
        found.forEachIndexed { i, fb ->
            onProgress("Reading ${fb.name} (${i + 1}/${found.size})")
            val old = existing[fb.id]
            val oldFiles = if (old != null) dao.getFiles(old.id) else emptyList()
            val unchanged = old != null && old.scanVersion >= CURRENT_SCAN_VERSION &&
                oldFiles.map { it.uri } == fb.files.map { it.uri.toString() }
            if (!unchanged) {
                try {
                    importBook(fb, old)
                } catch (e: Exception) {
                    Log.w(TAG, "Could not read ${fb.name}", e)
                }
            }
        }

        val foundIds = found.map { it.id }.toSet()
        existing.keys.filterNot { it in foundIds }.forEach { id ->
            dao.deleteFiles(id)
            dao.deleteChapters(id)
            dao.deleteBook(id)
        }
    }

    private fun walk(tree: Uri, dirId: String, dirUri: Uri, dirName: String, depth: Int, out: MutableList<FoundBook>) {
        val kids = children(tree, dirId)
        val audio = kids.filter { it.isAudio }.sortedWith(compareBy(NaturalOrder) { it.name })
        val groups: Collection<List<Doc>> = when {
            audio.isEmpty() -> emptyList()
            // Loose files in the picked folder: files tagged with the same album belong together,
            // untagged files are books of their own.
            depth == 0 -> audio.groupBy { albumKey(it) ?: it.uri.toString() }.values
            // A folder of several .m4b/.m4a files is either one book in parts, or several books
            // (e.g. an author folder). Group by album tag; untagged files stay together with the folder.
            audio.size > 1 && audio.all { it.ext == "m4b" || it.ext == "m4a" } ->
                audio.groupBy { albumKey(it) ?: "" }.values
            // A folder of MP3s (or a single file) is one book.
            else -> listOf(audio)
        }
        groups.forEach { files ->
            val wholeFolder = depth > 0 && files.size == audio.size
            out += FoundBook(
                id = if (wholeFolder) dirUri.toString() else files.first().uri.toString(),
                name = if (wholeFolder) dirName else files.first().name,
                files = files,
                folderImages = if (depth > 0) kids.filter { it.isImage } else emptyList(),
            )
        }
        if (depth < MAX_DEPTH) {
            kids.filter { it.isDir }.forEach { walk(tree, it.id, it.uri, it.name, depth + 1, out) }
        }
    }

    private fun children(tree: Uri, parentId: String): List<Doc> {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
        )
        val result = mutableListOf<Doc>()
        context.contentResolver.query(childrenUri, projection, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val id = c.getString(0) ?: continue
                val name = c.getString(1) ?: continue
                if (name.startsWith(".")) continue
                result += Doc(id, name, c.getString(2) ?: "", DocumentsContract.buildDocumentUriUsingTree(tree, id))
            }
        }
        return result
    }

    /**
     * The file's album tag, lower-cased and without a trailing part/disc number, so
     * "My Book (Part 1)" and "My Book (Part 2)" give the same key. Null when untagged.
     */
    private fun albumKey(doc: Doc): String? {
        val retriever = MediaMetadataRetriever()
        val album = try {
            retriever.setDataSource(context, doc.uri)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
        } catch (e: Exception) {
            null
        } finally {
            retriever.release()
        }
        return album?.lowercase()
            ?.replace(PART_SUFFIX, "")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
    }

    private suspend fun importBook(fb: FoundBook, old: Book?) {
        val retriever = MediaMetadataRetriever()
        var title: String? = null
        var author: String? = null
        var picture: ByteArray? = null
        val files = mutableListOf<BookFile>()
        val chapters = mutableListOf<Chapter>()
        try {
            fb.files.forEachIndexed { index, doc ->
                // Chapter markers inside the file; a file without markers in a multi-file book is one chapter.
                val markers = if (doc.ext == "m4b" || doc.ext == "m4a") Mp4ChapterReader.read(context, doc.uri) else emptyList()
                if (markers.isNotEmpty()) {
                    markers.forEach { chapters += Chapter(fb.id, chapters.size, index, it.startMs, it.title) }
                } else if (fb.files.size > 1) {
                    chapters += Chapter(fb.id, chapters.size, index, 0, doc.name.substringBeforeLast('.'))
                }
                var duration = 0L
                try {
                    retriever.setDataSource(context, doc.uri)
                    duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                    if (index == 0) {
                        val album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
                        val trackTitle = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                        title = if (fb.files.size > 1) album?.replace(PART_SUFFIX, "") ?: fb.name else trackTitle ?: album
                        author = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                            ?: retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST)
                            ?: retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_AUTHOR)
                    }
                    if (picture == null) picture = retriever.embeddedPicture
                } catch (e: Exception) {
                    Log.w(TAG, "No metadata for ${doc.name}", e)
                }
                files += BookFile(fb.id, index, doc.uri.toString(), doc.name.substringBeforeLast('.'), duration)
            }
        } finally {
            retriever.release()
        }

        val coverPath = saveCover(fb, picture)
        val book = Book(
            id = fb.id,
            title = title?.takeIf { it.isNotBlank() } ?: fb.name.substringBeforeLast('.'),
            author = author?.takeIf { it.isNotBlank() },
            coverPath = coverPath,
            durationMs = files.sumOf { it.durationMs },
            fileCount = files.size,
            // Keep listening progress when a book is re-imported, as long as it still fits.
            currentFileIndex = old?.currentFileIndex?.takeIf { it < files.size } ?: 0,
            positionMs = if (old != null && old.currentFileIndex < files.size) old.positionMs else 0,
            progressMs = if (old != null && old.currentFileIndex < files.size) old.progressMs else 0,
            lastPlayedAt = old?.lastPlayedAt ?: 0,
            finished = old?.finished ?: false,
            scanVersion = CURRENT_SCAN_VERSION,
        )
        dao.deleteFiles(fb.id)
        dao.insertFiles(files)
        dao.deleteChapters(fb.id)
        dao.insertChapters(chapters)
        dao.upsertBook(book)
    }

    /** Embedded artwork first, then an image in the book's folder (cover/folder/front preferred). */
    private fun saveCover(fb: FoundBook, embedded: ByteArray?): String? {
        val dir = File(context.filesDir, "covers").apply { mkdirs() }
        val target = File(dir, Integer.toHexString(fb.id.hashCode()) + ".img")
        if (embedded != null) {
            target.writeBytes(embedded)
            return target.absolutePath
        }
        val image = fb.folderImages.minByOrNull { img ->
            val base = img.name.substringBeforeLast('.').lowercase()
            when {
                base == "cover" -> 0
                base == "folder" -> 1
                base.contains("front") || base.contains("cover") -> 2
                else -> 3
            }
        } ?: return null
        return try {
            context.contentResolver.openInputStream(image.uri)?.use { input ->
                target.outputStream().use { input.copyTo(it) }
            }
            target.absolutePath
        } catch (e: Exception) {
            null
        }
    }

    /** Sorts "Chapter 2" before "Chapter 10". */
    private object NaturalOrder : Comparator<String> {
        private val chunk = Regex("\\d+|\\D+")
        override fun compare(a: String, b: String): Int {
            val ca = chunk.findAll(a.lowercase()).map { it.value }.toList()
            val cb = chunk.findAll(b.lowercase()).map { it.value }.toList()
            for (i in 0 until minOf(ca.size, cb.size)) {
                val x = ca[i]
                val y = cb[i]
                val cmp = if (x[0].isDigit() && y[0].isDigit()) {
                    x.trimStart('0').length.compareTo(y.trimStart('0').length)
                        .takeIf { it != 0 } ?: x.trimStart('0').compareTo(y.trimStart('0'))
                } else {
                    x.compareTo(y)
                }
                if (cmp != 0) return cmp
            }
            return ca.size.compareTo(cb.size)
        }
    }

    private companion object {
        const val TAG = "LibraryScanner"
        const val MAX_DEPTH = 4
        val AUDIO_EXTENSIONS = setOf("mp3", "m4b", "m4a")
        val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp")
        /**
         * e.g. " - Part 2", " (CD 1 of 3)", ", disc 4", " pt. 5" at the end of an album name.
         * A bare number is left alone so series volumes ("Book 1", "Book 2") stay separate books.
         */
        val PART_SUFFIX = Regex(
            """[\s,:\-–(\[]*(?:part|pt\.?|disc|disk|cd)\s*\d+(?:\s*of\s*\d+)?\s*[)\]]?\s*$""",
            RegexOption.IGNORE_CASE,
        )
    }
}

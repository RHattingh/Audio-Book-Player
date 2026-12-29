package com.bookplayer.app.data

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.Log
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.charset.Charset

/**
 * Reads chapter markers from .m4b / .m4a files. Two formats are in common use:
 *  - a QuickTime chapter track: a text track referenced from the audio track via `tref/chap`
 *    (iTunes, Audible conversions and most tools);
 *  - a Nero `chpl` box in `moov/udta` (older tools, ffmpeg).
 * Only the small boxes needed are read, so this stays quick even for very long books.
 */
object Mp4ChapterReader {

    data class RawChapter(val startMs: Long, val title: String)

    private data class Box(val type: String, val start: Long, val end: Long) {
        val size get() = end - start
    }

    private class Track(
        val id: Int,
        val handler: String,
        val timescale: Long,
        val chapterRefs: List<Int>,
        val stbl: Box?,
    )

    private const val TAG = "Mp4ChapterReader"
    private const val MAX_CHAPTERS = 5000

    fun read(context: Context, uri: Uri): List<RawChapter> = try {
        context.contentResolver.openFileDescriptor(uri, "r")?.let { pfd ->
            ParcelFileDescriptor.AutoCloseInputStream(pfd).use { stream -> parse(stream.channel) }
        } ?: emptyList()
    } catch (e: Exception) {
        Log.w(TAG, "Could not read chapters from $uri", e)
        emptyList()
    }

    private fun parse(ch: FileChannel): List<RawChapter> {
        val moov = children(ch, 0, ch.size()).firstOrNull { it.type == "moov" } ?: return emptyList()
        val moovKids = children(ch, moov.start, moov.end)

        val tracks = moovKids.filter { it.type == "trak" }.mapNotNull { readTrack(ch, it) }
        val chapterIds = tracks.flatMap { it.chapterRefs }.toSet()
        val chapterTrack = tracks.firstOrNull { it.id in chapterIds && it.stbl != null }
        if (chapterTrack != null) {
            val list = readTextTrack(ch, chapterTrack)
            if (list.isNotEmpty()) return clean(list)
        }

        val udta = moovKids.firstOrNull { it.type == "udta" } ?: return emptyList()
        val chpl = children(ch, udta.start, udta.end).firstOrNull { it.type == "chpl" } ?: return emptyList()
        return clean(readChpl(ch, chpl))
    }

    private fun clean(list: List<RawChapter>): List<RawChapter> =
        list.sortedBy { it.startMs }
            .distinctBy { it.startMs }
            .mapIndexed { i, c -> if (c.title.isBlank()) c.copy(title = "Chapter ${i + 1}") else c }

    private fun readTrack(ch: FileChannel, trak: Box): Track? {
        val kids = children(ch, trak.start, trak.end)
        val tkhd = kids.firstOrNull { it.type == "tkhd" } ?: return null
        val tkhdBuf = read(ch, tkhd.start, minOf(tkhd.size, 32).toInt())
        val id = tkhdBuf.getInt(if (tkhdBuf.get(0).toInt() == 1) 20 else 12)

        val chapterRefs = kids.firstOrNull { it.type == "tref" }?.let { tref ->
            children(ch, tref.start, tref.end).firstOrNull { it.type == "chap" }?.let { chap ->
                val buf = read(ch, chap.start, chap.size.toInt())
                List(buf.remaining() / 4) { buf.getInt() }
            }
        } ?: emptyList()

        var handler = ""
        var timescale = 1000L
        var stbl: Box? = null
        kids.firstOrNull { it.type == "mdia" }?.let { mdia ->
            val mdiaKids = children(ch, mdia.start, mdia.end)
            mdiaKids.firstOrNull { it.type == "mdhd" }?.let { mdhd ->
                val buf = read(ch, mdhd.start, minOf(mdhd.size, 32).toInt())
                timescale = buf.getInt(if (buf.get(0).toInt() == 1) 20 else 12).toLong() and 0xffffffffL
            }
            mdiaKids.firstOrNull { it.type == "hdlr" }?.let { hdlr ->
                handler = String(ByteArray(4).also { read(ch, hdlr.start + 8, 4).get(it) }, Charsets.US_ASCII)
            }
            mdiaKids.firstOrNull { it.type == "minf" }?.let { minf ->
                stbl = children(ch, minf.start, minf.end).firstOrNull { it.type == "stbl" }
            }
        }
        // Only text tracks are small enough (and useful enough) to keep the sample table for.
        if (handler != "text" && handler != "sbtl") stbl = null
        return Track(id, handler, if (timescale > 0) timescale else 1000L, chapterRefs, stbl)
    }

    private fun readTextTrack(ch: FileChannel, track: Track): List<RawChapter> {
        val stbl = track.stbl ?: return emptyList()
        val boxes = children(ch, stbl.start, stbl.end).associateBy { it.type }

        // Sample start times (stts).
        val times = mutableListOf<Long>()
        boxes["stts"]?.let { b ->
            val buf = read(ch, b.start, b.size.toInt())
            buf.position(4)
            var t = 0L
            repeat(buf.int) {
                val count = buf.int
                val delta = buf.int.toLong() and 0xffffffffL
                repeat(minOf(count, MAX_CHAPTERS - times.size).coerceAtLeast(0)) {
                    times += t
                    t += delta
                }
            }
        } ?: return emptyList()

        // Sample sizes (stsz).
        val stsz = boxes["stsz"] ?: return emptyList()
        val sizeBuf = read(ch, stsz.start, stsz.size.toInt())
        sizeBuf.position(4)
        val fixedSize = sizeBuf.int
        val sampleCount = minOf(sizeBuf.int, MAX_CHAPTERS)
        val sizes = List(sampleCount) { if (fixedSize != 0) fixedSize else sizeBuf.int }

        // Chunk offsets (stco or co64).
        val chunkOffsets: List<Long> = boxes["stco"]?.let { b ->
            val buf = read(ch, b.start, b.size.toInt())
            buf.position(4)
            List(buf.int) { buf.int.toLong() and 0xffffffffL }
        } ?: boxes["co64"]?.let { b ->
            val buf = read(ch, b.start, b.size.toInt())
            buf.position(4)
            List(buf.int) { buf.long }
        } ?: return emptyList()

        // Samples per chunk (stsc), expanded to one offset per sample.
        val stsc = boxes["stsc"] ?: return emptyList()
        val scBuf = read(ch, stsc.start, stsc.size.toInt())
        scBuf.position(4)
        val runs = List(scBuf.int) { Triple(scBuf.int, scBuf.int, scBuf.int) } // firstChunk, samplesPerChunk, descIndex
        val offsets = mutableListOf<Long>()
        var sample = 0
        for (chunk in chunkOffsets.indices) {
            val perChunk = runs.lastOrNull { it.first <= chunk + 1 }?.second ?: 1
            var offset = chunkOffsets[chunk]
            repeat(perChunk) {
                if (sample < sizes.size) {
                    offsets += offset
                    offset += sizes[sample]
                    sample++
                }
            }
        }

        val n = minOf(times.size, offsets.size, sizes.size)
        return List(n) { i ->
            val title = if (sizes[i] >= 2) {
                val len = read(ch, offsets[i], 2).short.toInt() and 0xffff
                decodeText(read(ch, offsets[i] + 2, minOf(len, sizes[i] - 2)))
            } else ""
            RawChapter(times[i] * 1000 / track.timescale, title)
        }
    }

    private fun readChpl(ch: FileChannel, chpl: Box): List<RawChapter> {
        val buf = read(ch, chpl.start, chpl.size.toInt())
        val version = buf.get().toInt()
        buf.position(4)
        if (version != 0) buf.position(8)
        val count = buf.get().toInt() and 0xff
        val out = mutableListOf<RawChapter>()
        repeat(count) {
            if (buf.remaining() < 9) return out
            val start = buf.long // 100-nanosecond units
            val len = buf.get().toInt() and 0xff
            if (buf.remaining() < len) return out
            val bytes = ByteArray(len).also { buf.get(it) }
            out += RawChapter(start / 10_000, String(bytes, Charsets.UTF_8))
        }
        return out
    }

    private fun decodeText(buf: ByteBuffer): String {
        val bytes = ByteArray(buf.remaining()).also { buf.get(it) }
        val utf16 = bytes.size >= 2 &&
            ((bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) || (bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()))
        return String(bytes, if (utf16) Charset.forName("UTF-16") else Charsets.UTF_8).trim()
    }

    /** Lists the boxes between [from] and [to]. */
    private fun children(ch: FileChannel, from: Long, to: Long): List<Box> {
        val out = mutableListOf<Box>()
        var pos = from
        while (pos + 8 <= to) {
            val header = read(ch, pos, 8)
            var size = header.int.toLong() and 0xffffffffL
            val type = String(ByteArray(4).also { header.get(it) }, Charsets.ISO_8859_1)
            var headerSize = 8
            if (size == 1L) {
                size = read(ch, pos + 8, 8).long
                headerSize = 16
            } else if (size == 0L) {
                size = to - pos
            }
            if (size < headerSize || pos + size > to) break
            out += Box(type, pos + headerSize, pos + size)
            pos += size
        }
        return out
    }

    private fun read(ch: FileChannel, position: Long, length: Int): ByteBuffer {
        val buf = ByteBuffer.allocate(length.coerceIn(0, 16 * 1024 * 1024))
        var pos = position
        while (buf.hasRemaining()) {
            val n = ch.read(buf, pos)
            if (n <= 0) break
            pos += n
        }
        buf.flip()
        return buf
    }
}

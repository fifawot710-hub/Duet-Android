package app.duet.mobile.downloads

import app.duet.mobile.appText
import app.duet.mobile.R

import app.duet.mobile.core.readBounded
import app.duet.mobile.core.requireCompleteBody
import java.io.IOException
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.concurrent.CancellationException
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Streaming AES-128 HLS downloader and MPEG-TS audio demuxer for VK Music.
 * Ported from Windows Duet's `downloads/hls.ts` and upgraded to stream directly to disk
 * so even 2-hour live sets or podcasts never cause OutOfMemoryError on Android.
 */
internal object VkHlsDownloader {
    const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36"
    const val REFERER = "https://vk.com/"

    private const val PACKET_SIZE = 188
    private const val SYNC_BYTE = 0x47
    private val EXT_KEY_METHOD_REGEX = Regex("""METHOD=([^,\s]+)""")
    private val EXT_KEY_URI_REGEX = Regex("""URI="([^"]+)"""")
    private val EXT_KEY_IV_REGEX = Regex("""IV=0[xX]([0-9a-fA-F]{1,32})""")

    data class HlsSegment(
        val url: String,
        val keyUrl: String?,
        val sequence: Long,
        val explicitIv: ByteArray? = null
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is HlsSegment) return false
            return url == other.url &&
                keyUrl == other.keyUrl &&
                sequence == other.sequence &&
                ((explicitIv == null && other.explicitIv == null) ||
                    (explicitIv != null && other.explicitIv != null && explicitIv.contentEquals(other.explicitIv)))
        }

        override fun hashCode(): Int {
            var r = url.hashCode()
            r = 31 * r + (keyUrl?.hashCode() ?: 0)
            r = 31 * r + sequence.hashCode()
            r = 31 * r + (explicitIv?.contentHashCode() ?: 0)
            return r
        }
    }

    data class HlsResult(
        val extension: String,
        val bytesWritten: Long
    )

    fun isHlsUrl(url: String): Boolean = url.contains(".m3u8", ignoreCase = true)

    fun parsePlaylist(text: String, baseUrl: String): List<HlsSegment> {
        val segments = ArrayList<HlsSegment>()
        val baseUri = URI(baseUrl)
        var keyUrl: String? = null
        var explicitIv: ByteArray? = null
        var sequence = 0L

        for (rawLine in text.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            when {
                line.startsWith("#EXT-X-MEDIA-SEQUENCE:") -> {
                    sequence = line.substringAfter(':').trim().toLongOrNull() ?: 0L
                }
                line.startsWith("#EXT-X-KEY:") -> {
                    val attrs = line.removePrefix("#EXT-X-KEY:")
                    val method = EXT_KEY_METHOD_REGEX.find(attrs)?.groupValues?.get(1)?.uppercase()
                    when (method) {
                        null, "NONE" -> {
                            keyUrl = null
                            explicitIv = null
                        }
                        "AES-128" -> {
                            val rawUri = EXT_KEY_URI_REGEX.find(attrs)?.groupValues?.get(1)
                                ?: throw IOException(appText(R.string.msg_missing_key_url_in_playlist))
                            keyUrl = resolveUrl(baseUri, rawUri)
                            explicitIv = EXT_KEY_IV_REGEX.find(attrs)?.groupValues?.get(1)?.let(::parseHexIv)
                        }
                        else -> throw IOException(appText(R.string.msg_unsupported_hls_encryption, method))
                    }
                }
                !line.startsWith("#") -> {
                    val segUrl = resolveUrl(baseUri, line)
                    if (segments.size >= 10000) throw IOException(appText(R.string.msg_playlist_too_long))
                    segments.add(HlsSegment(segUrl, keyUrl, sequence, explicitIv))
                    sequence++
                }
            }
        }
        return segments
    }

    internal fun parseHexIv(hex: String): ByteArray {
        val padded = hex.padStart(32, '0').takeLast(32)
        val out = ByteArray(16)
        for (i in 0 until 16) {
            out[i] = padded.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
        return out
    }

    internal fun sequenceIv(sequence: Long): ByteArray {
        val iv = ByteArray(16)
        iv[8] = ((sequence ushr 56) and 0xFF).toByte()
        iv[9] = ((sequence ushr 48) and 0xFF).toByte()
        iv[10] = ((sequence ushr 40) and 0xFF).toByte()
        iv[11] = ((sequence ushr 32) and 0xFF).toByte()
        iv[12] = ((sequence ushr 24) and 0xFF).toByte()
        iv[13] = ((sequence ushr 16) and 0xFF).toByte()
        iv[14] = ((sequence ushr 8) and 0xFF).toByte()
        iv[15] = (sequence and 0xFF).toByte()
        return iv
    }

    /**
     * Decrypts a single AES-128-CBC HLS segment. Uses manual PKCS#7 unpadding so segments whose
     * tail isn't cleanly padded never crash the download (mirrors Windows Duet's `decryptSegment`).
     */
    fun decryptSegment(
        data: ByteArray,
        key: ByteArray,
        sequence: Long,
        explicitIv: ByteArray? = null
    ): ByteArray {
        if (data.isEmpty()) return data
        val blockAlignedLen = data.size - (data.size % 16)
        if (blockAlignedLen == 0) return data
        val input = if (blockAlignedLen == data.size) data else data.copyOf(blockAlignedLen)
        val iv = explicitIv ?: sequenceIv(sequence)
        val cipher = Cipher.getInstance("AES/CBC/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
        val out = cipher.doFinal(input)
        if (out.isEmpty()) return out
        val pad = out[out.lastIndex].toInt() and 0xFF
        if (pad in 1..16 && pad <= out.size) {
            var validPad = true
            for (i in out.size - pad until out.size) {
                if ((out[i].toInt() and 0xFF) != pad) {
                    validPad = false
                    break
                }
            }
            if (validPad) return out.copyOf(out.size - pad)
        }
        return out
    }

    /**
     * Streaming MPEG-TS demuxer extracting elementary MP3 (`0x03`/`0x04`) or AAC (`0x0f`) frames
     * directly to [output] in O(1) memory. Handles ragged joins between HLS segments via 0x47 resync.
     */
    internal class StreamingTsDemuxer(private val output: OutputStream) {
        private var pmtPid = -1
        private var audioPid = -1
        var extension: String = "mp3"
            private set
        var bytesWritten: Long = 0L
            private set

        private var carry = ByteArray(0)

        fun feed(chunk: ByteArray) {
            if (chunk.isEmpty()) return
            val buf = if (carry.isEmpty()) {
                chunk
            } else {
                ByteArray(carry.size + chunk.size).also { combined ->
                    System.arraycopy(carry, 0, combined, 0, carry.size)
                    System.arraycopy(chunk, 0, combined, carry.size, chunk.size)
                }
            }

            var offset = findSyncByte(buf, 0)
            if (offset < 0) {
                carry = ByteArray(0)
                return
            }

            while (offset + PACKET_SIZE <= buf.size) {
                if ((buf[offset].toInt() and 0xFF) != SYNC_BYTE) {
                    val next = findSyncByte(buf, offset + 1)
                    if (next < 0) {
                        carry = ByteArray(0)
                        return
                    }
                    offset = next
                    continue
                }
                processPacket(buf, offset)
                offset += PACKET_SIZE
            }

            carry = if (offset < buf.size) buf.copyOfRange(offset, buf.size) else ByteArray(0)
        }

        fun finish(): HlsResult {
            carry = ByteArray(0)
            output.flush()
            if (bytesWritten <= 0L) throw IOException(appText(R.string.msg_no_audio_in_stream))
            return HlsResult(extension = extension, bytesWritten = bytesWritten)
        }

        private fun processPacket(ts: ByteArray, offset: Int) {
            val b1 = ts[offset + 1].toInt() and 0xFF
            val b2 = ts[offset + 2].toInt() and 0xFF
            val b3 = ts[offset + 3].toInt() and 0xFF

            val pid = ((b1 and 0x1F) shl 8) or b2
            val unitStart = (b1 and 0x40) != 0
            val control = (b3 and 0x30) ushr 4
            if (control == 0 || control == 2) return

            var payloadStart = offset + 4
            if (control == 3) {
                val adaptationLen = ts[payloadStart].toInt() and 0xFF
                payloadStart += 1 + adaptationLen
            }
            val packetEnd = offset + PACKET_SIZE
            if (payloadStart >= packetEnd) return

            if (pid == 0 && pmtPid < 0) {
                pmtPid = readPat(ts, payloadStart, packetEnd, unitStart)
            } else if (pid == pmtPid && audioPid < 0) {
                val found = readPmt(ts, payloadStart, packetEnd, unitStart)
                if (found != null) {
                    audioPid = found.first
                    extension = found.second
                }
            } else if (pid == audioPid) {
                val dataStart = if (unitStart) stripPesStart(ts, payloadStart, packetEnd) else payloadStart
                val len = packetEnd - dataStart
                if (len > 0) {
                    output.write(ts, dataStart, len)
                    bytesWritten += len
                }
            }
        }

        private fun findSyncByte(buf: ByteArray, from: Int): Int {
            for (i in from until buf.size) {
                if ((buf[i].toInt() and 0xFF) == SYNC_BYTE) return i
            }
            return -1
        }

        private fun sectionStart(ts: ByteArray, start: Int, end: Int, unitStart: Boolean): Int {
            if (!unitStart || start >= end) return -1
            val pointer = ts[start].toInt() and 0xFF
            val sec = start + 1 + pointer
            return if (sec < end) sec else -1
        }

        private fun readPat(ts: ByteArray, start: Int, end: Int, unitStart: Boolean): Int {
            val sec = sectionStart(ts, start, end, unitStart)
            if (sec < 0 || sec + 12 >= end) return -1
            val b10 = ts[sec + 10].toInt() and 0x1F
            val b11 = ts[sec + 11].toInt() and 0xFF
            return (b10 shl 8) or b11
        }

        private fun readPmt(ts: ByteArray, start: Int, end: Int, unitStart: Boolean): Pair<Int, String>? {
            val sec = sectionStart(ts, start, end, unitStart)
            if (sec < 0 || sec + 12 >= end) return null
            val secLen = ((ts[sec + 1].toInt() and 0x0F) shl 8) or (ts[sec + 2].toInt() and 0xFF)
            val infoLen = ((ts[sec + 10].toInt() and 0x0F) shl 8) or (ts[sec + 11].toInt() and 0xFF)
            val limit = minOf(sec + 3 + secLen - 4, end)
            var i = sec + 12 + infoLen
            while (i + 5 <= limit) {
                val streamType = ts[i].toInt() and 0xFF
                val pid = ((ts[i + 1].toInt() and 0x1F) shl 8) or (ts[i + 2].toInt() and 0xFF)
                val esInfo = ((ts[i + 3].toInt() and 0x0F) shl 8) or (ts[i + 4].toInt() and 0xFF)
                val ext = when (streamType) {
                    0x03, 0x04 -> "mp3"
                    0x0F -> "aac"
                    else -> null
                }
                if (ext != null) return pid to ext
                i += 5 + esInfo
            }
            return null
        }

        private fun stripPesStart(ts: ByteArray, start: Int, end: Int): Int {
            if (end - start < 9) return start
            if ((ts[start].toInt() and 0xFF) != 0x00 ||
                (ts[start + 1].toInt() and 0xFF) != 0x00 ||
                (ts[start + 2].toInt() and 0xFF) != 0x01
            ) {
                return start
            }
            val headerDataLen = ts[start + 8].toInt() and 0xFF
            return (start + 9 + headerDataLen).coerceAtMost(end)
        }
    }

    /** Downloads a full VK HLS playlist, decrypts segments, and streams demuxed audio into [output]. */
    fun downloadToStream(
        playlistUrl: String,
        output: OutputStream,
        isCancelled: () -> Boolean,
        onProgress: (fraction: Float, bytes: Long) -> Unit
    ): HlsResult {
        val segments = resolvePlaylist(playlistUrl) { url ->
            val (bytes, resolved) = fetchBytes(url, isCancelled, 1024 * 1024)
            bytes.toString(Charsets.UTF_8) to resolved
        }
        if (segments.isEmpty()) throw IOException(appText(R.string.msg_empty_hls_playlist))

        val keys = HashMap<String, ByteArray>()
        val demuxer = StreamingTsDemuxer(output)
        var rawBytes = 0L

        for ((index, seg) in segments.withIndex()) {
            if (isCancelled()) throw CancellationException(appText(R.string.msg_download_canceled))
            val (segBytes, _) = retrySegment(isCancelled) { fetchBytes(seg.url, isCancelled) }
            val plain = if (seg.keyUrl != null) {
                val key = keys.getOrPut(seg.keyUrl) {
                    val (k, _) = fetchBytes(seg.keyUrl, isCancelled, 16)
                    if (k.size != 16) throw IOException(appText(R.string.msg_invalid_aes_key_size, k.size))
                    k
                }
                decryptSegment(segBytes, key, seg.sequence, seg.explicitIv)
            } else {
                segBytes
            }
            demuxer.feed(plain)
            rawBytes += plain.size
            onProgress((index + 1).toFloat() / segments.size.toFloat(), rawBytes)
        }

        return demuxer.finish()
    }

    /** One audio rendition; neither recursive masters nor endless live playlists. */
    internal fun resolvePlaylist(start: String, read: (String) -> Pair<String, String>): List<HlsSegment> {
        var url = start
        val visited = hashSetOf<String>()
        repeat(3) {
            if (!visited.add(url)) throw IOException(appText(R.string.msg_circular_hls_playlist))
            val (text, resolved) = read(url)
            val lines = text.trimStart('\uFEFF').lineSequence().map { it.trim() }
            if (lines.firstOrNull { it.isNotBlank() } != "#EXTM3U") throw IOException(appText(R.string.msg_invalid_hls_playlist))
            val audio = lines.filter { it.startsWith("#EXT-X-MEDIA:") && "TYPE=AUDIO" in it }
                .mapNotNull { EXT_KEY_URI_REGEX.find(it)?.groupValues?.get(1) }.firstOrNull()
            val variant = lines.dropWhile { !it.startsWith("#EXT-X-STREAM-INF:") }
                .drop(1).firstOrNull { it.isNotBlank() && !it.startsWith("#") }
            val target = audio ?: variant ?: return parsePlaylist(text.trimStart('\uFEFF'), resolved)
            url = resolveUrl(URI(resolved), target)
        }
        throw IOException(appText(R.string.msg_too_many_nested_hls_playlists))
    }

    // Only retry transient transport failures before any bytes reach the output.
    internal fun <T> retrySegment(cancelled: () -> Boolean, fetch: () -> T): T {
        for (attempt in 1..3) {
            if (cancelled()) throw CancellationException()
            try {
                return fetch()
            } catch (e: IOException) {
                if (attempt == 3 || (e !is java.net.SocketTimeoutException &&
                    e !is java.net.SocketException && e !is java.io.EOFException)) throw e
                Thread.sleep(200L * attempt)
            }
        }
        error("Unreachable")
    }

    private fun resolveUrl(base: URI, target: String): String {
        val resolved = base.resolve(target).toASCIIString()
        if (!resolved.startsWith("https://", ignoreCase = true)) {
            throw IOException(appText(R.string.msg_invalid_hls_url_scheme))
        }
        return resolved
    }

    private fun fetchBytes(url: String, isCancelled: () -> Boolean, limit: Int = 8 * 1024 * 1024): Pair<ByteArray, String> {
        var currentUrl = url
        for (hop in 0..4) {
            if (isCancelled()) throw CancellationException(appText(R.string.msg_download_canceled))
            if (!currentUrl.startsWith("https://", true)) throw IOException(appText(R.string.msg_https_required))
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection)
            var nextUrl: String? = null
            try {
                conn.instanceFollowRedirects = false
                conn.connectTimeout = 15_000
                conn.readTimeout = 20_000
                conn.requestMethod = "GET"
                conn.setRequestProperty("Accept-Encoding", "identity")
                conn.setRequestProperty("User-Agent", USER_AGENT)
                conn.setRequestProperty("Referer", REFERER)
                val code = conn.responseCode
                if (code in setOf(301, 302, 303, 307, 308)) {
                    val loc = conn.getHeaderField("Location")
                        ?: throw IOException(appText(R.string.msg_empty_redirect, code))
                    nextUrl = URI(currentUrl).resolve(loc).toASCIIString()
                } else if (code == 200 && conn.getHeaderField("Content-Range") == null) {
                    val body = conn.inputStream.use { it.readBounded(limit, isCancelled) }
                    requireCompleteBody(conn.contentLengthLong, body.size.toLong())
                    return body to currentUrl
                } else {
                    throw IOException(appText(R.string.msg_server_response, code))
                }
            } finally {
                conn.disconnect()
            }
            currentUrl = nextUrl ?: throw IOException(appText(R.string.msg_redirect_failed))
        }
        throw IOException(appText(R.string.msg_too_many_redirects))
    }
}

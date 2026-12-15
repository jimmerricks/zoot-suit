package com.mickstarify.zooforzotero.ZoteroAPI

import java.io.File
import java.io.InputStream
import java.security.MessageDigest

data class DownloadProgress(
    val progress: Long,
    val total: Long,
    val mtime: Long = -1,
    val metadataHash: String = "",
    /**
     * On a finished download's last progress: the md5 of the file now in storage, when it
     * is the very file that was hashed while it was received (renamed into App storage);
     * null when it was copied, which settleDownload then checks by reading the copy.
     */
    val storedMd5: String? = null,
)

/**
 * Limits progress updates to a few a second. A download emitted one per buffer (every
 * 32-64 KB), each posted to the main thread: thousands for a large PDF.
 */
class ProgressThrottle(private val intervalMs: Long = 150) {
    private var last = 0L

    /** True on the first call and then at most once per interval. */
    fun due(): Boolean {
        val now = System.currentTimeMillis()
        if (last != 0L && now - last < intervalMs) return false
        last = now
        return true
    }
}

/** What [receive] wrote: [bytes], and their md5 (lower-case hex) unless it wasn't asked for. */
internal class Received(val bytes: Long, val md5: String?)

/**
 * Writes [input] (closed after) to [dest], the temporary file of a download of [what];
 * null if [cancelled] stopped it first (checked per buffer). Stops with
 * NotEnoughSpaceException past [limit] bytes. [onProgress] gets the bytes so far a few
 * times a second.
 *
 * Hashed on the way in: the file was read again afterwards only to be hashed, a whole
 * extra read of every downloaded PDF.
 */
internal fun receive(
    input: InputStream,
    dest: File,
    what: String,
    limit: Long = spaceLeftFor(dest),
    hash: Boolean = true,
    cancelled: () -> Boolean = { false },
    onProgress: (Long) -> Unit = {},
): Received? {
    val digest = if (hash) MessageDigest.getInstance("MD5") else null
    val reporter = ProgressThrottle()
    var total = 0L
    input.use {
        dest.outputStream().use { output ->
            val buffer = ByteArray(65536)
            while (true) {
                if (cancelled()) return null
                val read = input.read(buffer)
                if (read < 0) break
                total += read
                if (total > limit) throw NotEnoughSpaceException(what)
                output.write(buffer, 0, read)
                digest?.update(buffer, 0, read)
                if (reporter.due()) onProgress(total)
            }
        }
    }
    return Received(total, digest?.digest()?.joinToString("") { "%02x".format(it.toInt() and 0xff) })
}

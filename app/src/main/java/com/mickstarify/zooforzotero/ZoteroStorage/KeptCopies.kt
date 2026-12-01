package com.mickstarify.zooforzotero.ZoteroStorage

import java.io.File
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Copies of attachments edited on this device, kept when Zotero's newer version replaced
 * them: a download never throws away edits that couldn't be uploaded. They live in app
 * storage ([dir]/KEY/), whatever the attachment folder, named after the attachment with
 * the day they were kept ("paper (my edits, 2026-12-01).pdf"). Opened, shared or deleted
 * from the attachment's menu; signing out deletes them. Blocking: not on the main thread.
 */
class KeptCopies(private val dir: File) {

    /**
     * Keeps the copy of attachment [key] that [open] reads, whose md5 is [md5], under its
     * [filename]. A copy of the same content kept before is reused (a download retried
     * keeps nothing new). Returns the kept file.
     */
    fun keep(key: String, filename: String, md5: String, open: () -> InputStream, now: Date = Date()): File {
        of(key).firstOrNull { md5.isNotEmpty() && sameContent(it, md5) }?.let { return it }
        val folder = File(dir, key).apply { mkdirs() }
        val target = freeName(folder, keptName(filename, now))
        val partial = File(folder, ".${target.name}.partial")
        try {
            open().use { input -> partial.outputStream().use { input.copyTo(it) } }
            if (!partial.renameTo(target)) throw java.io.IOException("can't name ${target.name}")
        } finally {
            partial.delete()
        }
        return target
    }

    /** Attachment [key]'s kept copies, newest first. */
    fun of(key: String): List<File> =
        File(dir, key).listFiles { f -> f.isFile && !f.name.startsWith(".") }
            ?.sortedByDescending { it.lastModified() } ?: emptyList()

    /** How many copies are kept, of all attachments. */
    fun count(): Int = dir.listFiles()?.sumOf { of(it.name).size } ?: 0

    /** Deletes [file], one of [of]'s, and its folder once empty. */
    fun delete(file: File): Boolean {
        if (file.parentFile?.parentFile != dir) return false // not one of ours
        return file.delete().also { file.parentFile?.delete() }
    }

    private fun sameContent(file: File, md5: String): Boolean =
        runCatching { file.inputStream().use { md5Hex(it) }.equals(md5, ignoreCase = true) }.getOrDefault(false)

    companion object {
        /** Under the app's files folder; also in file_paths.xml, for opening and sharing. */
        const val FOLDER = "kept"

        /** "paper.pdf" kept on [now]: "paper (my edits, 2026-12-01).pdf". */
        fun keptName(filename: String, now: Date): String {
            val name = safeFileName(filename)
            val day = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(now)
            val dot = name.lastIndexOf('.')
            return if (dot > 0) "${name.substring(0, dot)} (my edits, $day)${name.substring(dot)}"
            else "$name (my edits, $day)"
        }

        /** [name] in [folder], or "name 2.ext", "name 3.ext"… if taken. */
        private fun freeName(folder: File, name: String): File {
            var candidate = File(folder, name)
            var n = 2
            val dot = name.lastIndexOf('.')
            while (candidate.exists()) {
                candidate = File(folder, if (dot > 0) "${name.substring(0, dot)} $n${name.substring(dot)}" else "$name $n")
                n++
            }
            return candidate
        }
    }
}

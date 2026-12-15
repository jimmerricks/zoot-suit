package com.mickstarify.zooforzotero.readerhost

/** The reader's three view types (`createView({ type })`). */
enum class DocumentType(val readerType: String) {
    PDF("pdf"),
    EPUB("epub"),
    SNAPSHOT("snapshot");

    companion object {
        /** EF BB BF read as ISO-8859-1 */
        private const val UTF8_BOM = "\u00EF\u00BB\u00BF"

        /**
         * The document's type from what the opener said (MIME type), else the file name,
         * else the first bytes. Null when none of them names a type the reader shows.
         */
        fun detect(mimeType: String?, name: String?, head: ByteArray): DocumentType? =
            fromMimeType(mimeType) ?: fromName(name) ?: fromBytes(head)

        fun fromMimeType(mimeType: String?): DocumentType? =
            when (mimeType?.substringBefore(';')?.trim()?.lowercase()) {
                "application/pdf" -> PDF
                "application/epub+zip" -> EPUB
                "text/html", "application/xhtml+xml" -> SNAPSHOT
                else -> null
            }

        fun fromName(name: String?): DocumentType? =
            when (name?.substringAfterLast('.', "")?.lowercase()) {
                "pdf" -> PDF
                "epub" -> EPUB
                "html", "htm", "xhtml" -> SNAPSHOT
                else -> null
            }

        /** %PDF; a zip whose first entry is EPUB's `mimetype`; markup (after a UTF-8 BOM). */
        fun fromBytes(head: ByteArray): DocumentType? {
            val text = String(head, Charsets.ISO_8859_1).removePrefix(UTF8_BOM)
            return when {
                text.startsWith("%PDF") -> PDF
                text.startsWith("PK") && text.contains("mimetypeapplication/epub+zip") -> EPUB
                text.trimStart(' ', '\n', '\r', '\t').startsWith("<") -> SNAPSHOT
                else -> null
            }
        }
    }
}

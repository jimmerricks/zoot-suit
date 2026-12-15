package com.mickstarify.zooforzotero.LibraryActivity

import androidx.annotation.DrawableRes
import com.mickstarify.zooforzotero.R
import com.mickstarify.zooforzotero.ZoteroStorage.Database.Item

/**
 * The kinds of attachment the library list shows an icon for at the end of a row, each
 * with its plain, on-device and edited-here icon.
 */
enum class ListAttachment(
    val stored: String,
    val label: String,
    @DrawableRes val icon: Int,
    @DrawableRes val onDeviceIcon: Int,
    @DrawableRes val editedIcon: Int,
) {
    PDF("pdf", "PDF", R.drawable.pdf_24dp, R.drawable.pdf_on_device, R.drawable.pdf_edited),
    HTML("html", "HTML snapshot", R.drawable.attachment_snapshot_24dp, R.drawable.snapshot_on_device, R.drawable.snapshot_edited),
    EPUB("epub", "EPUB", R.drawable.attachment_epub_24dp, R.drawable.epub_on_device, R.drawable.epub_edited);

    fun matches(attachment: Item): Boolean = when (this) {
        PDF -> attachment.getFileExtension() == "pdf"
        // a web link's content type can be text/html too; it has no file
        HTML -> attachment.data["contentType"] == "text/html" && attachment.data["linkMode"] != "linked_url"
        EPUB -> attachment.getFileExtension() == "epub"
    }

    companion object {
        val DEFAULT_ORDER = listOf(PDF, HTML, EPUB)

        /**
         * Settings → Appearance → Preferred attachment, stored as one kind ("epub"): that kind
         * first, the others in the default order. A list ("html,epub,pdf", as test builds
         * before it stored) still reads in its order.
         */
        fun orderFrom(stored: String?): List<ListAttachment> {
            val named = stored?.split(",")?.mapNotNull { s -> entries.firstOrNull { it.stored == s.trim() } }?.distinct() ?: emptyList()
            return named + DEFAULT_ORDER.filter { it !in named }
        }

        /** The attachment of [item] the row's icon stands for: the first kind in [order] it has. */
        fun pick(item: Item, order: List<ListAttachment>): Pair<ListAttachment, Item>? {
            for (kind in order) {
                item.attachments.firstOrNull { it.isDownloadable() && kind.matches(it) }?.let { return kind to it }
            }
            return null
        }
    }
}

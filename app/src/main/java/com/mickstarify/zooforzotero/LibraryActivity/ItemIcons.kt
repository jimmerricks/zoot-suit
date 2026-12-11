package com.mickstarify.zooforzotero.LibraryActivity

import androidx.annotation.DrawableRes
import com.mickstarify.zooforzotero.R

/**
 * Zotero's icons for items and attachments (Zotero 7's item-type set, as VectorDrawables
 * in drawable/ and drawable-night/), for the library list and the item view.
 */
object ItemIcons {
    private val types = mapOf(
        "note" to R.drawable.note_24dp,
        "book" to R.drawable.book_24dp,
        "bookSection" to R.drawable.book_section_24dp,
        "journalArticle" to R.drawable.journal_article_24dp,
        "magazineArticle" to R.drawable.magazine_article_24dp,
        "newspaperArticle" to R.drawable.newspaper_article_24dp,
        "thesis" to R.drawable.thesis_24dp,
        "letter" to R.drawable.letter_24dp,
        "manuscript" to R.drawable.manuscript_24dp,
        "interview" to R.drawable.interview_24dp,
        "film" to R.drawable.film_24dp,
        "artwork" to R.drawable.artwork_24dp,
        "webpage" to R.drawable.web_page_24dp,
        "attachment" to R.drawable.attachment_web_link_24dp,
        "report" to R.drawable.report_24dp,
        "bill" to R.drawable.bill_24dp,
        "case" to R.drawable.case_24dp,
        "hearing" to R.drawable.hearing_24dp,
        "patent" to R.drawable.patent_24dp,
        "statute" to R.drawable.statute_24dp,
        "email" to R.drawable.email_24dp,
        "map" to R.drawable.map_24dp,
        "blogPost" to R.drawable.blog_post_24dp,
        "instantMessage" to R.drawable.instant_message_24dp,
        "forumPost" to R.drawable.forum_post_24dp,
        "audioRecording" to R.drawable.audio_recording_24dp,
        "presentation" to R.drawable.presentation_24dp,
        "videoRecording" to R.drawable.video_recording_24dp,
        "tvBroadcast" to R.drawable.tv_broadcast_24dp,
        "radioBroadcast" to R.drawable.radio_broadcast_24dp,
        "podcast" to R.drawable.podcast_24dp,
        "computerProgram" to R.drawable.computer_program_24dp,
        "conferencePaper" to R.drawable.conference_paper_24dp,
        "document" to R.drawable.document_24dp,
        "encyclopediaArticle" to R.drawable.encyclopedia_article_24dp,
        "dictionaryEntry" to R.drawable.dictionary_entry_24dp,
        "dataset" to R.drawable.dataset_24dp,
        "preprint" to R.drawable.preprint_24dp,
        "standard" to R.drawable.standard_24dp,
    )

    /** The icon for an item of Zotero's [itemType] ("journalArticle"); a plain document for one not known. */
    @DrawableRes
    fun forType(itemType: String?): Int = types[itemType] ?: R.drawable.document_24dp

    /** Zotero's icon for an attachment of [linkMode] and [contentType] (or [extension]). */
    @DrawableRes
    fun forAttachment(linkMode: String?, contentType: String, extension: String): Int {
        val pdf = contentType == "application/pdf"
        val epub = contentType == "application/epub+zip" || extension.equals("epub", true)
        return when {
            linkMode == "linked_url" -> R.drawable.attachment_web_link_24dp
            linkMode == "linked_file" -> when {
                pdf -> R.drawable.attachment_pdf_link_24dp
                epub -> R.drawable.attachment_epub_link_24dp
                else -> R.drawable.attachment_link_24dp
            }
            pdf -> R.drawable.pdf_24dp
            epub -> R.drawable.attachment_epub_24dp
            contentType == "text/html" -> R.drawable.attachment_snapshot_24dp
            contentType == "image/vnd.djvu" -> R.drawable.djvu_icon
            else -> R.drawable.document_24dp
        }
    }
}

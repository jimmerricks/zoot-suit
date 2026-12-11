package com.mickstarify.zooforzotero.LibraryActivity

/**
 * The button on a message (LibraryUi.notify): Undo, or the next step it offers
 * ("Download"). [run] is called on the main thread if the button is tapped.
 */
class NoticeAction(val label: String, val run: () -> Unit)

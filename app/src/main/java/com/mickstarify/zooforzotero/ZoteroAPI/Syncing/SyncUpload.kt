package com.mickstarify.zooforzotero.ZoteroAPI.Syncing

/**
 * This device's changes that go up before a sync's download: My Library's item edits,
 * annotations and edited attachment files. Given to SyncManager.startCompleteSync, which
 * sends them as the sync's first stage (SyncStage.EDITS), so a sync asked for while
 * another sends waits behind it like any other. What goes wrong is the sender's to say
 * (alerts, toasts); changes that couldn't go up stay on the device for the next sync, and
 * the download runs either way.
 */
interface SyncUpload {
    /** Whether anything waits to go up, as last worked out: the edits stage is listed only then. */
    fun hasChanges(): Boolean

    /** Sends what waits, on the main thread (its blocking work elsewhere); returns when done. */
    suspend fun send()
}

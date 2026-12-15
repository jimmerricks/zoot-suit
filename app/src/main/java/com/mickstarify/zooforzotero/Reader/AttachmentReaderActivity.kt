package com.mickstarify.zooforzotero.Reader

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import com.mickstarify.zooforzotero.AppTheme
import com.mickstarify.zooforzotero.PreferenceManager
import com.mickstarify.zooforzotero.SyncSetup.domain.AuthenticationStorageImpl
import com.mickstarify.zooforzotero.ZoteroAPI.ZoteroAPI
import com.mickstarify.zooforzotero.ZoteroStorage.Annotations.AnnotationStore
import com.mickstarify.zooforzotero.ZoteroStorage.Database.GroupInfo
import com.mickstarify.zooforzotero.di.SingletonComponentsEntryPoint
import com.mickstarify.zooforzotero.readerhost.DocumentType
import com.mickstarify.zooforzotero.readerhost.KeptAnnotationStore
import com.mickstarify.zooforzotero.readerhost.PositionStore
import com.mickstarify.zooforzotero.readerhost.ReaderActivity
import dagger.hilt.android.EntryPointAccessors

/**
 * The built-in reader (module readerhost) on one of the library's attachments: its Zotero
 * annotations are read from and written to the database (ReaderAnnotations), uploaded at
 * the next sync, and it opens where it was last read, here or elsewhere (ReadingPositions,
 * ReadingPositionSync). Not exported: only the library opens it ([intent]), so its extras can be
 * trusted as they are.
 */
class AttachmentReaderActivity : ReaderActivity() {
    private val group get() = intent.getIntExtra(EXTRA_GROUP, GroupInfo.NO_GROUP_ID)
    private val attachmentKey get() = intent.getStringExtra(EXTRA_KEY)

    override val keepsAnnotations get() = attachmentKey != null

    private val database get() = EntryPointAccessors.fromApplication(applicationContext, SingletonComponentsEntryPoint::class.java)
        .getZoteroDatabase()

    override fun openStore(): KeptAnnotationStore? {
        val key = attachmentKey ?: return null
        return ReaderAnnotations.open(AnnotationStore(database), group, key, intent.getBooleanExtra(EXTRA_READ_ONLY, true))
    }

    /**
     * Where the attachment was read, kept by key and shared with Zotero (ReadingPositionSync):
     * in a group library too, a place isn't an edit.
     */
    override fun openPositions(type: DocumentType): PositionStore? {
        val key = attachmentKey ?: return null
        val hilt = EntryPointAccessors.fromApplication(applicationContext, SingletonComponentsEntryPoint::class.java)
        val positions = ReadingPositions(hilt.getZoteroDatabase().db.readingPositionDao())
        val auth = AuthenticationStorageImpl(applicationContext)
        val sync = if (auth.hasCredentials()) {
            val api by lazy {
                ZoteroAPI(auth.getUserKey(), auth.getUserID(), auth.getUsername(), hilt.getAttachmentStorageManager(), hilt.getPreferences())
            }
            ReadingPositionSync({ api }, positions, hilt.getPreferences())
        } else null
        return AttachmentPositions(positions, group, key, type, sync)
    }

    /** The attachment, wherever its file is: a look of its own survives a new download. */
    override val documentId get() = attachmentKey?.let { "$group:$it" } ?: super.documentId

    override val appearanceCarriesOver get() = PreferenceManager(this).readerAppearanceCarriesOver()

    /** Its questions laid out like the library's dialogs. */
    override val dialogs get() = AppReaderDialogs

    /** The reader's "As the app" follows Settings → Theme (its window isn't AppCompat's). */
    override fun followedNight(config: Configuration) = AppTheme.isNight(this, config)

    companion object {
        private const val EXTRA_GROUP = "group"
        private const val EXTRA_KEY = "attachmentKey"
        private const val EXTRA_READ_ONLY = "readOnly"

        /**
         * Opens [uri] (content://, of [type]), the file of attachment [attachmentKey] in
         * library [group]. [readOnly]: its annotations are shown, not changeable (a group's,
         * whose edits aren't uploaded).
         */
        fun intent(context: Context, uri: Uri, type: String?, group: Int, attachmentKey: String, readOnly: Boolean): Intent =
            Intent(context, AttachmentReaderActivity::class.java)
                .setDataAndType(uri, type)
                .putExtra(EXTRA_GROUP, group)
                .putExtra(EXTRA_KEY, attachmentKey)
                .putExtra(EXTRA_READ_ONLY, readOnly)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}

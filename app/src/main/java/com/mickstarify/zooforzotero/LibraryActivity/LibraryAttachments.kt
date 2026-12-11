package com.mickstarify.zooforzotero.LibraryActivity

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Uri
import android.util.Log
import androidx.core.content.FileProvider
import com.mickstarify.zooforzotero.PreferenceManager
import com.mickstarify.zooforzotero.Reader.AttachmentReaderActivity
import com.mickstarify.zooforzotero.ZoteroAPI.AttachmentUploadBatch
import com.mickstarify.zooforzotero.ZoteroAPI.AttachmentUploader
import com.mickstarify.zooforzotero.ZoteroAPI.DownloadProgress
import com.mickstarify.zooforzotero.ZoteroAPI.ZoteroAPI
import com.mickstarify.zooforzotero.ZoteroAPI.DamagedDownloadException
import com.mickstarify.zooforzotero.ZoteroAPI.NotEnoughSpaceException
import com.mickstarify.zooforzotero.ZoteroAPI.ZoteroNotFoundException
import com.mickstarify.zooforzotero.ZoteroStorage.AttachmentLocalState
import com.mickstarify.zooforzotero.ZoteroStorage.AttachmentOpenCheck
import com.mickstarify.zooforzotero.ZoteroStorage.Annotations.AnnotationStore
import com.mickstarify.zooforzotero.ZoteroStorage.Annotations.AnnotationSync
import com.mickstarify.zooforzotero.ZoteroStorage.Annotations.AnnotationUploader
import com.mickstarify.zooforzotero.ZoteroAPI.NetworkErrors
import com.mickstarify.zooforzotero.ZoteroStorage.AttachmentStorageManager
import com.mickstarify.zooforzotero.ZoteroStorage.Database.Item
import com.mickstarify.zooforzotero.ZoteroStorage.Database.ZoteroDatabase
import com.mickstarify.zooforzotero.ZoteroStorage.Downloads.AttachmentCounts
import com.mickstarify.zooforzotero.ZoteroStorage.Downloads.AttachmentDownloadQueue
import com.mickstarify.zooforzotero.ZoteroStorage.Downloads.AttachmentDownloads
import com.mickstarify.zooforzotero.ZoteroStorage.Downloads.AttachmentKind
import com.mickstarify.zooforzotero.ZoteroStorage.Downloads.downloadSource
import com.mickstarify.zooforzotero.ZoteroStorage.Downloads.settleDownload
import com.mickstarify.zooforzotero.ZoteroStorage.EditedAttachments
import com.mickstarify.zooforzotero.ZoteroStorage.KeptCopies
import com.mickstarify.zooforzotero.ZoteroStorage.linkedFileSegments
import com.mickstarify.zooforzotero.riot.DocumentType
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import io.reactivex.rxjava3.core.Completable
import io.reactivex.rxjava3.core.Observable
import io.reactivex.rxjava3.core.Observer
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.disposables.Disposable
import io.reactivex.rxjava3.schedulers.Schedulers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.rx3.await
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException
import java.util.Optional
import java.util.concurrent.TimeUnit

/**
 * The library screen's attachment actions: opening a file (fetching Zotero's newer
 * version first when online), downloading, uploading edited files one by one or in a
 * batch, and deleting a copy from the device. Acts on the open library ([library]).
 *
 * @param api the API client, built on first use (see LibraryComponents)
 * @param onDevice keys of the open library's attachments whose file is on this device, as
 *   last worked out (LibraryDeviceState)
 * @param scope where uploads and an attachment's sync run (the sync's, LibraryComponents)
 * @param onFilesChanged called when files on the device may have changed (downloaded,
 *   uploaded, deleted), so the screen's attachment states are worked out again
 */
class LibraryAttachments(
    private val context: Context,
    private val ui: LibraryUi,
    private val library: OpenLibrary,
    private val api: () -> ZoteroAPI,
    private val attachmentStorageManager: AttachmentStorageManager,
    private val preferences: PreferenceManager,
    private val editedAttachments: EditedAttachments,
    private val uploader: AttachmentUploader,
    private val zoteroDatabase: ZoteroDatabase,
    private val onDevice: () -> Set<String>,
    private val onFilesChanged: () -> Unit,
    private val scope: CoroutineScope,
) {
    private val state get() = library.state
    private val zoteroDB get() = library.db

    fun openPDF(attachment: Item) {
        val intent = try {
            attachmentStorageManager.openAttachment(attachment)
        } catch (e: IllegalArgumentException) {
            ui.createErrorAlert("Couldn't open the file",
                "Android refused access to the file. This is a known problem on Huawei " +
                        "devices: in Settings, set Attachment folder to A folder you choose.",
                {})
            return
        } catch (e: FileNotFoundException) {
            ui.createErrorAlert("File not found",
                "The file is missing from this device. Download it again.",
                {})
            return
        }
        // Group edits aren't uploaded: the reader shows a group's annotations without editing them
        val readOnly = state.isUsingGroup()
        val type = DocumentType.fromMimeType(intent.type) ?: DocumentType.fromName(attachment.data["filename"])
        if (type != null && preferences.opensInReader(type)) {
            ui.startActivity(AttachmentReaderActivity.intent(context, intent.data!!, intent.type,
                zoteroDB.groupID, attachment.itemKey, readOnly))
            return
        }
        ui.startActivity(intent) { offerViewer(attachment.getFileExtension()) }
    }

    /** No app opens .[extension] files ("": this file): offers a PDF reader from the store. */
    private fun offerViewer(extension: String) {
        val what = if (extension.isEmpty()) "this file" else ".$extension files"
        ui.createYesNoPrompt("No app opens this file",
            "Nothing on this device opens $what. Install a PDF reader such as Xodo?",
            "Get Xodo", "Cancel", onYesClick = {
                ui.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=com.xodo.pdf.reader"))) {
                    // no store app either: the store's web page
                    ui.startActivity(Intent(Intent.ACTION_VIEW,
                        Uri.parse("https://play.google.com/store/apps/details?id=com.xodo.pdf.reader")))
                }
            }, onNoClick = {})
    }

    fun openAttachment(item: Item) {
        /* This is the point of entry when a user clicks an attachment on the UI.
        *  We must decide whether we want to intitiate a download or just open a local copy. */

        // first check to see if we are opening a linked attachment
        if (item.data["linkMode"] == "linked_file") {
            // the path is Zotero's, from another computer: it may name anything
            val intent = try {
                attachmentStorageManager.openLinkedAttachment(item)
            } catch (e: Exception) {
                Log.e("zotero", "looking up linked file ${item.data["path"]} failed: $e")
                null
            }
            if (intent != null) {
                val name = linkedFileSegments(item.data["path"]).lastOrNull() ?: ""
                ui.startActivity(intent) { offerViewer(name.substringAfterLast('.', "")) }
            } else {
                ui.notify("Linked file not found: ${item.data["path"]}")
            }
            return
        }
        // off the main thread: in a folder the user chose, it asks that folder's provider
        Single.fromCallable { attachmentStorageManager.checkIfAttachmentExists(item, checkMd5 = false) }
            .subscribeOn(Schedulers.io())
            .observeOn(AndroidSchedulers.mainThread())
            .subscribe({ exists ->
                if (exists) {
                    // the copy here opens at once; Zotero is asked about it afterwards
                    openPDF(item)
                    checkAfterOpening(item)
                } else {
                    ui.updateAttachmentDownloadProgress(0, -1)
                    downloadAttachment(item)
                }
            }, { e ->
                Log.e("zotero", "looking for ${item.itemKey} on this device failed: $e")
                ui.notify("File not found on this device.")
            })
    }

    /**
     * The attachment's md5 on Zotero's server now ("" if it has no file), or null if the
     * server can't be asked: no network, a group library (the request is for My Library),
     * or no answer within a few seconds. One API request.
     */
    private fun latestZoteroMd5(item: Item): Single<Optional<String>> =
        if (state.isUsingGroup() || !hasNetwork()) {
            Single.just(Optional.empty())
        } else {
            api().getAttachmentFileState(item.itemKey)
                .map { (_, md5) -> Optional.of(md5 ?: "") }
                .timeout(5, TimeUnit.SECONDS)
                .onErrorReturn { e ->
                    Log.d("zotero", "no latest md5 for ${item.itemKey}: $e")
                    Optional.empty()
                }
                .subscribeOn(Schedulers.io())
        }

    /**
     * Whether Android reports a connected network. Checked before asking the server so
     * that offline opens are instant: a request on a dropped connection otherwise waits
     * for the timeout.
     */
    @Suppress("DEPRECATION") // activeNetworkInfo is the API 24 way
    private fun hasNetwork(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return true
        return cm.activeNetworkInfo?.isConnected == true
    }

    /** The local copy's md5 ("" if unreadable) and its base; hashes the file, so not on main. */
    private data class LocalCopyState(val md5: String, val base: String?)

    private fun localCopyState(item: Item) = LocalCopyState(
        runCatching { attachmentStorageManager.calculateMd5(item) }.getOrDefault(""),
        attachmentBase(item)
    )

    /**
     * After [item]'s copy here was opened: asks Zotero for its version of the file and, if
     * that moved on, says so with a button to download it, rather than holding the open
     * for the answer (up to 5 s; offline, nothing is said). The message shows on the
     * library, so after the reader or the other app is left. See AttachmentOpenCheck.
     */
    private fun checkAfterOpening(item: Item) {
        latestZoteroMd5(item)
            .observeOn(Schedulers.io())
            .map { latest -> Pair(latest, if (latest.isPresent) localCopyState(item) else null) }
            .observeOn(AndroidSchedulers.mainThread())
            .subscribe({ (latest, local) ->
                if (latest.isPresent && local != null) judgeOpenedCopy(item, latest.get(), local)
            }, { e -> Log.e("zotero", "checking ${item.itemKey} for a newer version failed: $e") })
    }

    /** What Zotero's [latestMd5] means for the [local] copy of [item] just opened. */
    private fun judgeOpenedCopy(item: Item, latestMd5: String, local: LocalCopyState) {
        val name = item.data["filename"] ?: item.getTitle()
        val localMd5 = local.md5
        val base = local.base
        when (AttachmentOpenCheck.decide(base, latestMd5, localMd5)) {
            // unedited here: Zotero's replaces it (not while it's open, so on request)
            AttachmentOpenCheck.Action.REDOWNLOAD -> ui.notify(
                "Zotero has a newer version of \u201c$name\u201d.",
                NoticeAction("Download") { queueDownload(item, replace = true) },
            )
            AttachmentOpenCheck.Action.ASK_EDITED_STALE -> ui.notify(
                "\u201c$name\u201d changed in Zotero, and your copy has edits of its own.",
                NoticeAction("Options") { askEditedStale(item) },
            )
            AttachmentOpenCheck.Action.RECORD_BASE_AND_OPEN -> recordBase(item, localMd5)
            AttachmentOpenCheck.Action.OPEN -> {
                // A copy without a base can't be judged by AttachmentOpenCheck; offer Zotero's
                // version if it differs. With a base, a difference left here is this device's own
                // edit waiting to be uploaded, which a download would throw away.
                if (base == null && latestMd5.isNotEmpty() && preferences.shouldCheckMd5SumBeforeOpening() &&
                    !localMd5.equals(latestMd5, ignoreCase = true)
                ) ui.notify(
                    "\u201c$name\u201d differs from Zotero's copy.",
                    NoticeAction("Download") { keepThenDownload(item) },
                )
            }
        }
    }

    /** Edited here and changed in Zotero: Zotero's version (keeping this one), or this one as it is. */
    private fun askEditedStale(item: Item) {
        ui.createYesNoPrompt(
            "Newer version in Zotero",
            "This file changed in Zotero after you downloaded it, and your copy has " +
                    "edits of its own. Your copy can't be uploaded without overwriting the " +
                    "newer version.\n\nDownload the newer version (your copy is kept: " +
                    "long-press the attachment to find it), or keep working on your copy.",
            "Download newer", "Keep my copy", {
                keepThenDownload(item)
            }, {}
        )
    }

    private var downloadDisposable: Disposable? = null

    /**
     * Brings [item] (My Library) and Zotero level, without a whole sync: its annotation
     * changes go up, Zotero's annotations of it come down (those deleted there go), then
     * its file: an edited one is uploaded, one here is checked for a newer version. A file
     * not on this device isn't downloaded.
     */
    fun syncAttachment(item: Item) {
        scope.launch {
            val result = try {
                withContext(Dispatchers.IO) { syncAnnotationsOf(item) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("zotero", "syncing ${item.itemKey} failed: $e")
                return@launch
            }
            onFilesChanged() // the attachment's edited mark and the edit count
            if (result.offline) {
                ui.notify("Offline: nothing synced.")
                return@launch
            }
            result.problems()?.let { ui.createErrorAlert("Some annotations weren't synced", it) {} }
            val said = when (result.uploaded) {
                0 -> ""
                1 -> "1 annotation sent. "
                else -> "${result.uploaded} annotations sent. "
            }
            // then the file; [said] leads what it reports
            when (localState(item) ?: return@launch) {
                AttachmentLocalState.NOT_DOWNLOADED -> ui.notify("${said}Synced; the file isn't on this device.")
                // uploadChanges reports the upload; a conflict is refused there, with why
                AttachmentLocalState.EDITED, AttachmentLocalState.CONFLICT -> {
                    if (said.isNotEmpty()) ui.notify(said.trim())
                    uploadChanges(item)
                }
                AttachmentLocalState.ON_DEVICE, AttachmentLocalState.OUTDATED ->
                    downloadAttachmentOnly(item, upToDate = "${said}Synced; the file is up to date.")
            }
        }
    }

    // syncAttachment's annotations step: [item]'s changes up, Zotero's down; blocking
    private fun syncAnnotationsOf(item: Item): AnnotationUploader.Result {
        val annotations = AnnotationStore(zoteroDatabase)
        val pending = annotations.pending(zoteroDB.groupID).any { it.parentKey == item.itemKey }
        val sent = if (pending) AnnotationUploader(api(), annotations).uploadAll(item.itemKey) else AnnotationUploader.Result()
        if (!sent.offline && AnnotationSync(context, api, annotations).wanted()) {
            try {
                annotations.replaceForAttachment(zoteroDB.groupID, item.itemKey, api().getAnnotationsOf(item.itemKey))
            } catch (e: Exception) {
                Log.e("zotero", "fetching the annotations of ${item.itemKey} failed: $e")
                return sent + if (NetworkErrors.isOffline(e)) AnnotationUploader.Result(offline = true)
                else AnnotationUploader.Result(failures = listOf(e))
            }
        }
        return sent
    }

    /**
     * Puts [item]'s file on the device without opening it. A copy that's already there is
     * checked against Zotero's current version (when online) and kept, unless it's an
     * unedited copy of an older version (replaced) or an edited copy of one (asks, as
     * opening does). [upToDate]: what to say when the copy here is Zotero's latest.
     */
    fun downloadAttachmentOnly(item: Item, upToDate: String = "Already on this device.") {
        if (item.data["linkMode"] == "linked_file" || item.data["linkMode"] == "linked_url") {
            ui.notify("Linked attachments aren't stored in Zotero.")
            return
        }
        // off the main thread, like openAttachment's; a copy that can't be looked at counts as none
        Single.fromCallable { runCatching { attachmentStorageManager.checkIfAttachmentExists(item, checkMd5 = false) }.getOrDefault(false) }
            .subscribeOn(Schedulers.io())
            .observeOn(AndroidSchedulers.mainThread())
            .subscribe({ exists ->
                if (exists) checkCopyHere(item, upToDate) else queueDownload(item, replace = false)
            }, { e -> Log.e("zotero", "looking for ${item.itemKey} on this device failed: $e") })
    }

    /** downloadAttachmentOnly for a copy that is here: Zotero's version if it moved on. */
    private fun checkCopyHere(item: Item, upToDate: String) {
        latestZoteroMd5(item)
            .observeOn(Schedulers.io())
            .map { latest -> Pair(latest, if (latest.isPresent) localCopyState(item) else null) }
            .observeOn(AndroidSchedulers.mainThread())
            .subscribe({ (latest, local) ->
                if (latest.isPresent && local != null) {
                    downloadIfOutdated(item, latest.get(), local, upToDate)
                } else {
                    ui.notify("Offline: keeping the copy on this device.")
                }
            }, { e -> Log.e("zotero", "checking for a newer version failed: $e") })
    }

    private fun downloadIfOutdated(item: Item, latestMd5: String, local: LocalCopyState, upToDate: String) {
        val localMd5 = local.md5
        when (AttachmentOpenCheck.decide(local.base, latestMd5, localMd5)) {
            AttachmentOpenCheck.Action.REDOWNLOAD -> queueDownload(item, replace = true)
            AttachmentOpenCheck.Action.ASK_EDITED_STALE -> askEditedStale(item)
            AttachmentOpenCheck.Action.RECORD_BASE_AND_OPEN -> {
                recordBase(item, localMd5)
                ui.notify(upToDate)
            }
            AttachmentOpenCheck.Action.OPEN -> ui.notify(upToDate)
        }
    }

    /**
     * Downloads [item]'s file in the background (the bulk downloads' queue and worker): the
     * sync icon turns meanwhile, and the end is said once the round is done. [replace]: over
     * a copy that is here (Zotero's newer version; the copy is unedited, or kept first),
     * else a file already here is left as it is.
     */
    fun queueDownload(item: Item, replace: Boolean) {
        val entry = AttachmentDownloadQueue.Entry(state.currentGroup.id, item.itemKey, replace)
        val name = item.data["filename"] ?: item.getTitle()
        Single.fromCallable { AttachmentDownloads.enqueue(context, listOf(entry)) }
            .subscribeOn(Schedulers.io())
            .observeOn(AndroidSchedulers.mainThread())
            .subscribe({ added ->
                ui.notify(if (added == 0) "\u201c$name\u201d is being downloaded already."
                else "Downloading \u201c$name\u201d in the background.")
            }, { e ->
                Log.e("zotero", "queueing the download of ${item.itemKey} failed: $e")
                ui.createErrorAlert("Couldn't start the download", "Details: ${e.message ?: e}") {}
            })
    }

    private val keptCopies = KeptCopies(File(context.filesDir, KeptCopies.FOLDER))

    /**
     * Downloads Zotero's version of [item] over a copy that differs from it (edited here, or
     * of unknown origin), keeping that copy first (KeptCopies): replacing it lost the edits
     * for good. Nothing is downloaded if the copy can't be kept.
     */
    private fun keepThenDownload(item: Item) {
        Single.fromCallable {
            keptCopies.keep(
                item.itemKey, attachmentStorageManager.getFilenameForItem(item),
                attachmentStorageManager.calculateMd5(item),
                { attachmentStorageManager.getItemInputStream(item) },
            )
        }
            .subscribeOn(Schedulers.io())
            .observeOn(AndroidSchedulers.mainThread())
            .subscribe({ kept ->
                ui.notify("Your copy is kept as \u201c${kept.name}\u201d. Downloading Zotero's version.")
                queueDownload(item, replace = true)
            }, { e ->
                Log.e("zotero", "keeping ${item.itemKey}'s copy failed: $e")
                ui.createErrorAlert("Your copy couldn't be kept",
                    "Nothing was downloaded: the file on this device is as it was.\n\nDetails: ${e.message}") {}
            })
    }

    /**
     * Downloads [item]'s file to open it, the user waiting (BusyDialog, with Cancel); then
     * checks it ([verifyDownload]) and opens it. Downloads not to open go to the queue
     * ([queueDownload]). Online, Zotero's current md5 is asked for first: the one from the
     * last sync is stale for a file that changed in Zotero since (edited on another device,
     * or uploaded from this one), and checking against it threw the new file away as
     * damaged until the next sync.
     */
    fun downloadAttachment(item: Item) {
        if (isDownloading) {
            Log.d("zotero", "not downloading ${item.getTitle()} because i am already downloading.")
            return
        }
        isDownloading = true

        // "" (no file in Zotero) tells nothing about the file the download brings
        latestZoteroMd5(item)
            .observeOn(AndroidSchedulers.mainThread())
            .doOnSubscribe { downloadDisposable = it } // cancellable while it asks
            .subscribe({ latest ->
                startDownload(item, latest.orElse("").ifEmpty { null })
            }, { e ->
                Log.e("zotero", "asking for the latest md5 failed: $e") // not expected: it falls back
                startDownload(item, null)
            })
    }

    /** [latestMd5]: Zotero's md5 for the file now, or null if it couldn't be asked. */
    private fun startDownload(item: Item, latestMd5: String?) {
        val expected = latestMd5 ?: zoteroDB.getMd5Key(item)
        api().downloadItemRx(item, state.currentGroup.id, expected)
            .subscribeOn(Schedulers.io())
            .observeOn(AndroidSchedulers.mainThread())
            .subscribe(object : Observer<DownloadProgress> {
                var mtime = 0L

                override fun onComplete() {
                    isDownloading = false
                    ui.finishDownloadingAttachment()
                    verifyDownload(item, expected, mtime)
                }

                override fun onSubscribe(d: Disposable) {
                    downloadDisposable = d

                }

                override fun onNext(t: DownloadProgress) {
                    ui.updateAttachmentDownloadProgress(t.progress, t.total)
                    mtime = t.mtime
                }

                override fun onError(e: Throwable) {
                    Log.e("zotero", "got error ${e}")
                    if (e is ZoteroNotFoundException) {
                        ui.attachmentDownloadError(
                            "The file isn't in Zotero's storage (or on your WebDAV server)."
                        )
                    } else if (e is NotEnoughSpaceException) {
                        ui.attachmentDownloadError(
                            "Not enough free space on this device for this file. The " +
                                    "download stops while it would leave less than 100 MB free."
                        )
                    } else if (e is DamagedDownloadException) {
                        ui.attachmentDownloadError(
                            "The downloaded file doesn't match Zotero's checksum, so it " +
                                    "wasn't saved. Try again."
                        )
                    } else {
                        ui.attachmentDownloadError(
                            "Check your connection and try again.\n\nDetails: ${e.message}"
                        )
                    }
                    isDownloading = false
                }

            })
    }


    /**
     * Checks a finished download against Zotero's md5 and records it (settleDownload, as a
     * bulk download does; then its md5 and [mtime]), off the main thread; then opens it.
     * A damaged download is deleted and recorded nowhere.
     */
    private fun verifyDownload(item: Item, expected: String, mtime: Long) {
        val group = state.currentGroup.id
        // the md5 if the file is intact, else "" (the copy is then deleted)
        Single.fromCallable {
            val md5 = settleDownload(item, group, expected, attachmentStorageManager, zoteroDatabase)
            // a bulk download stopped while on this file would delete it as partial
            if (md5 != null) AttachmentDownloads.queue(context).settled(AttachmentDownloadQueue.Entry(group, item.itemKey))
            md5 ?: ""
        }
            .subscribeOn(Schedulers.io())
            .observeOn(AndroidSchedulers.mainThread())
            .subscribe({ md5 ->
                val intact = md5.isNotEmpty()
                if (intact) {
                    // on the main thread: it also updates the open library's records in memory
                    val source = downloadSource(group, preferences.isWebDAVEnabled())
                    zoteroDB.updateAttachmentMetadata(item.itemKey, md5, mtime, source)
                        .subscribeOn(Schedulers.io()).subscribe({}, { Log.e("zotero", "recording ${item.itemKey}'s download failed: $it") })
                }
                if (!intact) {
                    Log.d("zotero", "md5 error on attachment $expected")
                    ui.createErrorAlert(
                        "Download damaged",
                        "The downloaded file doesn't match Zotero's checksum, so it was " +
                                "deleted. Try again.",
                        {})
                    return@subscribe
                }
                onFilesChanged()
                openPDF(item)
            }, { e ->
                Log.e("zotero", "checking the download of ${item.itemKey} failed: $e")
                ui.attachmentDownloadError("The downloaded file can't be read.\n\nDetails: ${e.message}")
            })
    }

    fun cancelAttachmentDownload() {
        Log.d("zotero", "cancelling download")
        this.isDownloading = false
        downloadDisposable?.dispose()
    }

    private var isDownloading: Boolean = false

    fun uploadAttachment(attachment: Item) {
        uploadAttachments(listOf(attachment))
    }

    /** "Upload my changes" for one attachment: uploads it only if it differs from its base. */
    fun uploadChanges(item: Item) {
        scope.launch {
            when (localState(item) ?: return@launch) {
                AttachmentLocalState.NOT_DOWNLOADED ->
                    ui.notify("This file isn't on this device.")
                AttachmentLocalState.ON_DEVICE, AttachmentLocalState.OUTDATED ->
                    if (attachmentBase(item) != null) {
                        ui.notify("No changes to upload.")
                    } else {
                        uploadAttachments(listOf(item)) // can't tell; upload as asked
                    }
                // CONFLICT goes through too: the preflight refuses it and says why
                AttachmentLocalState.EDITED, AttachmentLocalState.CONFLICT ->
                    uploadAttachments(listOf(item))
            }
        }
    }

    // where [item]'s file stands (hashed off the main thread); null if that failed (logged)
    private suspend fun localState(item: Item): AttachmentLocalState? = try {
        withContext(Dispatchers.IO) {
            AttachmentLocalState.of(editedAttachments.currentMd5(item.itemKey), attachmentBase(item), zoteroDB.getMd5Key(item))
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.e("zotero", "checking ${item.itemKey} for changes failed: $e")
        null
    }

    // the upload at work (from the menu, or a sync's first stage), if any
    private var uploadJob: Job? = null

    fun isUploading() = uploadJob?.isActive == true

    /**
     * Uploads [attachments] one after another and reports once at the end. A file that is
     * refused (changed elsewhere, damaged) or fails doesn't stop the others; it stays in
     * RecentlyOpenedAttachment, so it is offered again. One upload at a time.
     */
    fun uploadAttachments(attachments: List<Item>) {
        if (attachments.isEmpty()) return
        if (isUploading()) {
            ui.notify("Already uploading attachments.")
            return
        }
        uploadJob = scope.launch { upload(attachments) }
    }

    // uploadAttachments' work: returns once all are sent or failed, and said
    private suspend fun upload(attachments: List<Item>) {
        val outcomes = try {
            attachments.mapIndexed { index, attachment ->
                val name = attachment.data["filename"] ?: attachment.itemKey
                ui.startUploadingAttachmentProgress(attachment, index + 1, attachments.size)
                try {
                    withContext(Dispatchers.IO) { uploader.upload(attachment).await() }
                    AttachmentUploadBatch.Outcome(name)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e("zotero", "upload of ${attachment.itemKey} failed: $e")
                    AttachmentUploadBatch.outcome(name, e)
                }
            }
        } finally {
            ui.stopUploadingAttachmentProgress()
            onFilesChanged()
        }
        val summary = AttachmentUploadBatch.summary(outcomes)
        if (summary.quiet) {
            ui.notify(summary.message)
        } else {
            ui.createErrorAlert(summary.title, summary.message, {})
        }
    }

    /**
     * Uploads My Library's edited attachment files: part of a sync's first stage
     * (LibrarySync's SyncUpload). An upload already at work (from the attachment menu) is
     * left to go on beside the sync; the sync after it sends what it leaves. Returns once the
     * files are sent, or failed (the upload reports how it went). Counts as the upload at
     * work meanwhile, so the menu's waits its turn.
     */
    suspend fun sendEditedAttachments() {
        if (isUploading()) return
        val edited = try {
            withContext(Dispatchers.IO) { findEditedAttachments() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("zotero", "looking for edited attachments failed: $e")
            return
        }
        if (edited.isEmpty() || isUploading()) return
        scope.launch { upload(edited) }.also { uploadJob = it }.join()
    }

    /**
     * Attachments in My Library edited on this device and not uploaded yet; see
     * EditedAttachments. Hashes files whose size or mtime changed, so call it off the main
     * thread.
     */
    fun findEditedAttachments(): List<Item> {
        if (state.isUsingGroup() || !preferences.isAttachmentUploadingEnabled() || !library.isLoaded()) return emptyList()
        return editedAttachments.edited()
    }

    /** Where [item]'s file stands on this device; worked out off the main thread. */
    fun describeAttachment(item: Item, onState: (AttachmentLocalState) -> Unit) {
        Single.fromCallable {
            AttachmentLocalState.of(
                editedAttachments.currentMd5(item.itemKey), attachmentBase(item), zoteroDB.getMd5Key(item)
            )
        }
            .subscribeOn(Schedulers.io())
            .observeOn(AndroidSchedulers.mainThread())
            .subscribe({ onState(it) }, { e -> Log.e("zotero", "describing ${item.itemKey} failed: $e") })
    }

    /** [item]'s kept copies (KeptCopies), newest first; [onResult] on the main thread. */
    fun keptCopies(item: Item, onResult: (List<File>) -> Unit) {
        Single.fromCallable { keptCopies.of(item.itemKey) }
            .subscribeOn(Schedulers.io())
            .observeOn(AndroidSchedulers.mainThread())
            .subscribe({ onResult(it) }, { e -> Log.e("zotero", "listing ${item.itemKey}'s kept copies failed: $e") })
    }

    private fun keptCopyUri(file: File): Uri =
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider.app", file)

    /** Opens [file], a kept copy of [item], read-only: it is no longer the attachment's file. */
    fun openKeptCopy(item: Item, file: File) {
        val intent = attachmentStorageManager.openAttachment(keptCopyUri(file), item.data["contentType"] ?: "")
            .setFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        ui.startActivity(intent) { offerViewer(file.extension) }
    }

    /** Hands [file], a kept copy of [item], to another app: to save it elsewhere, or mail it. */
    fun shareKeptCopy(item: Item, file: File) {
        val send = Intent(Intent.ACTION_SEND)
            .setType(item.data["contentType"]?.ifBlank { null } ?: "application/octet-stream")
            .putExtra(Intent.EXTRA_STREAM, keptCopyUri(file))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        ui.startActivity(Intent.createChooser(send, file.name)) { ui.notify("No app can take this file.") }
    }

    fun deleteKeptCopy(file: File) {
        Single.fromCallable { keptCopies.delete(file) }
            .subscribeOn(Schedulers.io())
            .observeOn(AndroidSchedulers.mainThread())
            .subscribe({ deleted ->
                ui.notify(if (deleted) "Deleted \"${file.name}\"." else "\"${file.name}\" couldn't be deleted.")
            }, { e -> Log.e("zotero", "deleting kept copy ${file.name} failed: $e") })
    }

    /** md5 of the file this device last downloaded/uploaded for [item]; see AttachmentBase. */
    private fun attachmentBase(item: Item): String? = editedAttachments.base(item)

    private fun recordBase(item: Item, md5: String) = editedAttachments.recordBase(item, md5)

    /**
     * The attachments of the items [keys] (and any of them that are attachments), by kind,
     * split into those on this device and those not; [onResult] on the main thread.
     */
    fun countAttachments(keys: List<String>, onResult: (Map<AttachmentKind, AttachmentCounts>) -> Unit) {
        ui.showLoadingAlertDialog("Looking at the attachments…")
        val here = onDevice()
        Single.fromCallable {
            val start = System.nanoTime()
            AttachmentCounts.of(zoteroDatabase.loadAttachmentsOf(keys)) { it.itemKey in here }.also {
                Log.d("zotero", "counted the attachments of ${keys.size} items in ${(System.nanoTime() - start) / 1_000_000} ms")
            }
        }
            .subscribeOn(Schedulers.io())
            .observeOn(AndroidSchedulers.mainThread())
            .subscribe({ counts ->
                ui.hideLoadingAlertDialog()
                onResult(counts)
            }, { e ->
                ui.hideLoadingAlertDialog()
                Log.e("zotero", "reading the attachments of ${keys.size} items failed: $e")
                ui.createErrorAlert("Couldn't read the attachments", "Details: ${e.message ?: e}") {}
            })
    }

    /**
     * Downloads [attachments] in the background (AttachmentDownloads), one after another;
     * the app can be left meanwhile. Progress shows in the toolbar.
     */
    fun downloadAttachments(attachments: List<Item>) {
        val group = state.currentGroup.id
        val entries = attachments.map { AttachmentDownloadQueue.Entry(group, it.itemKey) }
        // the queue is a file, rewritten whole: off the main thread for a whole library's
        Single.fromCallable { AttachmentDownloads.enqueue(context, entries) }
            .subscribeOn(Schedulers.io())
            .observeOn(AndroidSchedulers.mainThread())
            .subscribe({ added ->
                ui.notify(
                    when (added) {
                        0 -> "They're being downloaded already."
                        1 -> "Downloading 1 file in the background."
                        else -> "Downloading %,d files in the background.".format(added)
                    }
                )
            }, { e ->
                Log.e("zotero", "queueing ${entries.size} downloads failed: $e")
                ui.createErrorAlert("Couldn't start the downloads", "Details: ${e.message ?: e}") {}
            })
    }

    /** Those of [files] (on this device) with edits not uploaded yet; [onResult] on the main thread. */
    fun findEdited(files: List<Item>, onResult: (List<Item>) -> Unit) {
        ui.showLoadingAlertDialog("Checking for edits…")
        Single.fromCallable { files.filter { editedAttachments.isEdited(it) } }
            .subscribeOn(Schedulers.io())
            .observeOn(AndroidSchedulers.mainThread())
            .subscribe({ edited ->
                ui.hideLoadingAlertDialog()
                onResult(edited)
            }, { e ->
                ui.hideLoadingAlertDialog()
                Log.e("zotero", "checking ${files.size} files for edits failed: $e")
                ui.createErrorAlert("Couldn't check the files for edits", "Nothing was deleted.\n\nDetails: ${e.message ?: e}") {}
            })
    }

    /** Deletes the copies of [files] on this device; Zotero keeps them. */
    fun deleteLocalAttachments(files: List<Item>) {
        // thousands, from a whole library, take a while in a folder the user chose
        ui.showLoadingAlertDialog(if (files.size == 1) "Removing 1 file…" else "Removing %,d files…".format(files.size))
        Single.fromCallable { files.count { runCatching { attachmentStorageManager.deleteAttachment(it) }.getOrDefault(false) } }
            .subscribeOn(Schedulers.io())
            .observeOn(AndroidSchedulers.mainThread())
            .subscribe({ deleted ->
                ui.hideLoadingAlertDialog()
                onFilesChanged()
                ui.notify(if (deleted == 1) "Removed 1 file from this device." else "Removed %,d files from this device.".format(deleted))
            }, { e ->
                ui.hideLoadingAlertDialog()
                onFilesChanged()
                Log.e("zotero", "deleting ${files.size} files failed: $e")
                ui.createErrorAlert("Couldn't remove the files", "Details: ${e.message ?: e}") {}
            })
    }

    fun deleteLocalAttachment(attachment: Item) {
        val delete = {
            // off the main thread: in a folder the user chose it goes through its provider
            Single.fromCallable { attachmentStorageManager.deleteAttachment(attachment) }
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe({
                    onFilesChanged()
                    ui.notify("Removed from this device: ${attachment.getTitle()}",
                        NoticeAction("Download again") { downloadAttachmentOnly(attachment) })
                }, { e ->
                    onFilesChanged()
                    Log.e("zotero", "deleting ${attachment.itemKey} failed: $e")
                    ui.createErrorAlert("Couldn't remove the file", "Details: ${e.message ?: e}") {}
                })
            Unit
        }
        // in a folder the user chose the file is theirs: always ask, naming the folder
        Single.fromCallable {
            Pair(editedAttachments.isEdited(attachment), Optional.ofNullable(attachmentStorageManager.chosenFolderName()))
        }
            .subscribeOn(Schedulers.io())
            .observeOn(AndroidSchedulers.mainThread())
            .subscribe({ (edited, folder) ->
                val inFolder = folder.orElse(null)
                    ?.let { SelectionDialogs.deletedFromFolder(it, 1) }
                when {
                    edited -> ui.createYesNoPrompt(
                        "Remove your edits?",
                        "This copy has edits that haven't been uploaded. Removing it loses them." +
                                (inFolder?.let { "\n\n$it" } ?: ""),
                        "Remove", "Cancel", delete, {}
                    )
                    inFolder != null -> ui.createYesNoPrompt(
                        "Remove from this device?",
                        "$inFolder\n\nIt stays in Zotero and can be downloaded again.",
                        "Remove", "Cancel", delete, {}
                    )
                    else -> delete()
                }
            }, { e -> Log.e("zotero", "checking ${attachment.itemKey} for edits failed: $e") })
    }
}

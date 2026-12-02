package com.mickstarify.zooforzotero.ZoteroStorage.Annotations

import android.content.Context
import com.mickstarify.zooforzotero.PreferenceManager
import com.mickstarify.zooforzotero.ZoteroAPI.ZoteroAPI
import com.mickstarify.zooforzotero.ZoteroAPI.ZoteroRateLimitPolicy
import com.mickstarify.zooforzotero.ZoteroStorage.ZoteroDB.ZoteroDB
import io.reactivex.rxjava3.core.Observable
import io.reactivex.rxjava3.schedulers.Schedulers

/**
 * Fetches a library's annotations changed since the last time into AnnotationStore: its
 * own pass after the items (which leave annotations out), only while something shows
 * them: the built-in reader (Settings → Reader opens a type in it) or Riot. Otherwise the
 * library's annotations version goes back to 0, so the first sync after either starts
 * fetches them all; deletions meanwhile were applied by the item sync's deletions pass,
 * which drops annotation rows too.
 */
class AnnotationSync(
    private val context: Context,
    private val api: () -> ZoteroAPI,
    private val store: AnnotationStore,
) {
    fun wanted(): Boolean = PreferenceManager(context).usesReader() || Riot.isInstalled(context)

    /**
     * Fetches [db]'s changed annotations, reporting received of total to [onProgress] (on
     * the calling thread or the network's). Returns how many came; -1 if nothing changed
     * or nothing shows annotations. The version is stored only once all pages are in, the
     * first page's (as for items): what changed while it paged comes next time. Blocking.
     */
    fun download(db: ZoteroDB, onProgress: (Int, Int) -> Unit = { _, _ -> }): Int {
        if (!wanted()) {
            db.setAnnotationsVersion(0)
            return -1
        }
        val since = db.getAnnotationsVersion()
        val first = api().getAnnotations(db.groupID, since, 0) ?: return -1
        store.applyFromZotero(db.groupID, first.items)
        var received = first.items.size
        onProgress(received, first.total)
        val step = first.items.size
        if (step > 0 && first.total > step) {
            Observable.fromIterable((step until first.total step step).toList())
                .concatMapEager({ start ->
                    Observable.fromCallable { api().getAnnotations(db.groupID, since, start)?.items ?: emptyList() }
                        .subscribeOn(Schedulers.io())
                }, ZoteroRateLimitPolicy.MAX_CONCURRENT, 1)
                .takeWhile { it.isNotEmpty() }
                .blockingForEach { items ->
                    store.applyFromZotero(db.groupID, items)
                    received += items.size
                    onProgress(received, first.total)
                }
        }
        // without Zotero's version (no header), ask for everything again next time: a
        // stored -1 would be sent back as If-Modified-Since-Version and refused
        db.setAnnotationsVersion(first.libraryVersion.coerceAtLeast(0))
        return received
    }
}

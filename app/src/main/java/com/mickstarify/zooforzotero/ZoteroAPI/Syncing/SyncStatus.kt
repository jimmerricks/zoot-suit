package com.mickstarify.zooforzotero.ZoteroAPI.Syncing

/** The parts of a sync, in the order they're listed (they run partly at once). */
enum class SyncStage {
    /** This device's edits going up, before the download (LibrarySync). */
    EDITS,
    /** Top-level items in a first sync, changed items in later ones. */
    ITEMS,
    /** A first sync's attachments and notes, after the top-level items. */
    CHILDREN,
    COLLECTIONS,
    TRASH,
    /** Annotations, for the reader (AnnotationSync); only while it is installed. */
    ANNOTATIONS,
    DELETIONS,
}

/** Where a stage is; [done] of [total] counts what it received (0 of 0: not known). */
data class StageState(
    val phase: Phase = Phase.WAITING,
    val done: Int = 0,
    val total: Int = 0,
    val error: String? = null,
) {
    enum class Phase { WAITING, RUNNING, DONE, UP_TO_DATE, FAILED }

    /** Items received, as far as [total] goes: all of them once done (a resumed pass received fewer now). */
    fun received(): Int = if (phase == Phase.DONE) total else minOf(done, total)
}

/**
 * What a sync of library [groupID] is doing, stage by stage: the toolbar's "Syncing n/m"
 * and the details behind it. Only the stages this sync has are in [stages]. Kept after
 * the sync ends ([running] false) so its details can still be read.
 *
 * @param queued the library a sync waits behind this one for, if any
 * @param counted a first sync's item totals were counted at its start (SyncManager)
 * @param fetchedBefore when the library's items were last fetched as this sync began, in
 *   ms (0: never; null: not known). The stored time changes once the item pass ends, before
 *   the rest of the sync; the details say this one until the sync ends.
 */
data class SyncStatus(
    val groupID: Int,
    val firstSync: Boolean,
    val stages: Map<SyncStage, StageState>,
    val running: Boolean = true,
    val queued: Int? = null,
    val counted: Boolean = false,
    val fetchedBefore: Long? = null,
) {
    /** When the items were last fetched, for the details: as the sync began while it runs, else [stored]. */
    fun lastFetched(stored: Long): Long = fetchedBefore?.takeIf { running } ?: stored

    fun with(stage: SyncStage, change: (StageState) -> StageState): SyncStatus =
        copy(stages = stages + (stage to change(stages[stage] ?: StageState())))

    /** The item count of the item pass running now, for the toolbar: done to total. */
    fun itemProgress(): Pair<Int, Int>? = listOf(SyncStage.ITEMS, SyncStage.CHILDREN)
        .mapNotNull { stages[it] }
        .firstOrNull { it.phase == StageState.Phase.RUNNING && it.total > 0 }
        ?.let { minOf(it.done, it.total) to it.total }

    /**
     * How far the item download is, in percent: the toolbar's label, the counts being in
     * the details. A first sync's two passes count together, each by its share of the
     * items: SyncManager asks Zotero for both totals as the sync starts ([counted]), so
     * the scale is known before the second pass begins and the percentage never runs
     * backwards. Until those counts are in (or if they can't be had) the passes take half
     * each, all the way: switching scales midway could move it back. Rounded down, so 100
     * only once the download is complete.
     */
    fun percent(): Int? {
        val (done, total) = itemProgress() ?: return null
        val children = stages[SyncStage.CHILDREN] ?: return (done.toLong() * 100 / total).toInt()
        val top = stages[SyncStage.ITEMS] ?: StageState()
        if (counted && top.total > 0 && children.total > 0) {
            val received = top.received() + children.received()
            return (received.toLong() * 100 / (top.total + children.total)).toInt()
        }
        val pass = (done.toLong() * 100 / total).toInt()
        return if (children.phase == StageState.Phase.RUNNING) 50 + pass / 2 else pass / 2
    }

    /** Stages in the order they're listed. */
    fun ordered(): List<Pair<SyncStage, StageState>> =
        SyncStage.entries.mapNotNull { stage -> stages[stage]?.let { stage to it } }
}

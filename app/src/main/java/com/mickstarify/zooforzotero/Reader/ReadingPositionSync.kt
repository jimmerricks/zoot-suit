package com.mickstarify.zooforzotero.Reader

import com.mickstarify.zooforzotero.PreferenceManager
import com.mickstarify.zooforzotero.ZoteroAPI.READING_POSITION_PREFIX
import com.mickstarify.zooforzotero.ZoteroAPI.ZoteroAPI
import com.mickstarify.zooforzotero.ZoteroStorage.Database.GroupInfo
import com.mickstarify.zooforzotero.ZoteroStorage.Database.ReadingPosition

/**
 * Shares reading positions with Zotero, as its own apps do: Zotero keeps each
 * attachment's last place (a PDF's page index, an EPUB's CFI, a snapshot's scroll
 * percentage) as a synced setting of the user's, `lastPageIndex_u_KEY` for My Library
 * and `lastPageIndex_g<group>_KEY` for a group's (also the user's own: a place isn't an
 * edit of the group). Zotero desktop opens a document there and sets it as it reads.
 *
 * Each write names the version of the setting it replaces (If-Unmodified-Since-Version),
 * so it can't overwrite a place set elsewhere that this device hasn't seen: then Zotero's
 * is taken instead, as Zotero desktop does when a download meets a change not yet sent.
 * Positions are sent when the reader is left and at each sync; Zotero's come with each
 * sync (only those changed since the last) and as a document opens ([refresh]).
 *
 * Only while Settings → Reader shares them and a type opens in the reader. Settings
 * deleted in Zotero (an attachment deleted there) are not fetched: the attachment's own
 * deletion removes its row. Blocking; call off the main thread.
 */
class ReadingPositionSync(
    private val api: () -> ZoteroAPI,
    private val positions: ReadingPositions,
    private val preferences: PreferenceManager,
) {
    fun enabled(): Boolean = preferences.usesReader() && preferences.sharesReadingPositions()

    /** Sends the positions moved here, then fetches those changed in Zotero since the last time. */
    fun sync() {
        if (!enabled()) return
        for (row in positions.pending()) send(row)
        val (changed, version) = api().getReadingPositions(preferences.getReadingPositionsVersion())
        for ((setting, value) in changed) {
            val (group, key) = attachmentOf(setting) ?: continue
            positions.fromZotero(group, key, value.first, value.second)
        }
        preferences.setReadingPositionsVersion(version)
    }

    /** Sends [attachmentKey]'s position, if it moved here since Zotero's. */
    fun send(group: Int, attachmentKey: String) {
        if (!enabled()) return
        positions.pending(group, attachmentKey)?.let(::send)
    }

    /**
     * Asks Zotero for [attachmentKey]'s position now, giving up after [timeoutMs]: its JSON
     * text if it is newer than the one known here (kept, as learned at [seenAt]), else null.
     */
    fun refresh(group: Int, attachmentKey: String, seenAt: Long, timeoutMs: Long): String? {
        if (!enabled()) return null
        val (json, version) = api().getReadingPosition(settingOf(group, attachmentKey), timeoutMs) ?: return null
        return if (positions.fromZotero(group, attachmentKey, json, version, seenAt)) json else null
    }

    private fun send(row: ReadingPosition) {
        val setting = settingOf(row.group, row.attachmentKey)
        var version = row.zoteroVersion
        // twice at most: once more if the setting turned out to be gone from Zotero
        repeat(2) {
            api().putReadingPosition(setting, row.position ?: return, version)?.let { sent ->
                positions.sent(row, sent)
                return
            }
            // changed in Zotero since: Zotero's is the newer one (learned now)
            val current = api().getReadingPosition(setting)
            if (current != null) {
                positions.fromZotero(row.group, row.attachmentKey, current.first, current.second)
                return
            }
            positions.noneInZotero(row.group, row.attachmentKey)
            version = 0
        }
    }

    companion object {
        private val SETTING = Regex("^${READING_POSITION_PREFIX}(u|g([0-9]+))_([A-Z0-9]{8})$")

        /** The setting Zotero keeps [attachmentKey]'s position under, in library [group]. */
        fun settingOf(group: Int, attachmentKey: String): String =
            READING_POSITION_PREFIX + (if (group == GroupInfo.NO_GROUP_ID) "u" else "g$group") + "_" + attachmentKey

        /** The library and attachment of a reading-position setting, or null if [setting] isn't one. */
        fun attachmentOf(setting: String): Pair<Int, String>? {
            val match = SETTING.matchEntire(setting) ?: return null
            val group = match.groupValues[2].ifEmpty { null }?.toIntOrNull() ?: GroupInfo.NO_GROUP_ID
            return group to match.groupValues[3]
        }
    }
}

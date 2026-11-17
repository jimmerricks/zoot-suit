package com.mickstarify.zooforzotero.ZoteroStorage.Annotations

import android.content.Context
import android.content.Intent
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom

/**
 * Which attachment an open document is, for AnnotationProvider. Opening an attachment
 * hands the viewer a random token (extra [EXTRA_TOKEN]); Riot passes it back with each
 * call, and the provider answers for that attachment only. The token, not the attachment
 * key, is what Riot sends: an app that starts Riot with a key of its choosing can't make
 * it read or write another attachment's annotations, and the token is useless to other
 * viewers, which can't call the provider (signature permission). The last [KEEP] are kept
 * in preferences, so a document stays connected when Zoot Suit's process is gone.
 */
object AnnotationSessions {
    /** Riot reads it under this name. Part of the contract with Riot: don't rename. */
    const val EXTRA_TOKEN = "se.jmwhite.zootsuit.extra.ANNOTATIONS_TOKEN"

    private const val PREFS = "annotation-sessions"
    private const val SESSIONS = "sessions"
    private const val KEEP = 30

    data class Session(val group: Int, val attachmentKey: String, val readOnly: Boolean)

    /**
     * Adds a token for the attachment [attachmentKey] of library [group] to [intent], the
     * one opening it, if Riot is installed. [readOnly]: edits there can't be uploaded.
     */
    fun attach(context: Context, intent: Intent, group: Int, attachmentKey: String, readOnly: Boolean) {
        if (!Riot.isInstalled(context)) return
        intent.putExtra(EXTRA_TOKEN, start(context, Session(group, attachmentKey, readOnly)))
    }

    @Synchronized
    fun start(context: Context, session: Session): String {
        val token = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        val kept = load(context).filter { it.first != token }.takeLast(KEEP - 1) + (token to session)
        save(context, kept)
        return token
    }

    @Synchronized
    fun find(context: Context, token: String?): Session? =
        token?.let { t -> load(context).firstOrNull { it.first == t }?.second }

    private fun load(context: Context): List<Pair<String, Session>> {
        val stored = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(SESSIONS, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(stored)
            (0 until array.length()).map { i ->
                val o = array.getJSONObject(i)
                o.getString("token") to Session(o.getInt("group"), o.getString("key"), o.getBoolean("readOnly"))
            }
        }.getOrDefault(emptyList())
    }

    private fun save(context: Context, sessions: List<Pair<String, Session>>) {
        val array = JSONArray()
        for ((token, s) in sessions) {
            array.put(JSONObject().put("token", token).put("group", s.group).put("key", s.attachmentKey).put("readOnly", s.readOnly))
        }
        // commit: Riot may call before an apply() would have reached the file, from another process start
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(SESSIONS, array.toString()).commit()
    }
}

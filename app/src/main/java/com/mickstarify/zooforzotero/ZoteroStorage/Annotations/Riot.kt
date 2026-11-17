package com.mickstarify.zooforzotero.ZoteroStorage.Annotations

import android.content.Context
import android.content.pm.PackageManager
import com.mickstarify.zooforzotero.BuildConfig

/**
 * Zoot Suit Riot, the reader app that shows and makes annotations through
 * AnnotationProvider. A debug build of this app pairs with Riot's debug build (both
 * signed with the build machine's debug key), a release build with Riot's release.
 */
object Riot {
    val PACKAGE = if (BuildConfig.DEBUG) "se.jmwhite.zootsuitriot.debug" else "se.jmwhite.zootsuitriot"

    /** Annotations are synced only while Riot is installed: nothing else here shows them. */
    fun isInstalled(context: Context): Boolean = try {
        context.packageManager.getPackageInfo(PACKAGE, 0)
        true
    } catch (e: PackageManager.NameNotFoundException) {
        false
    }
}

package com.ai.playtv.service.homecontent

import android.app.Service
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Message
import android.os.Messenger
import android.os.RemoteException
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** Public navigation actions understood by the source-entry screen; any other value is ignored there. */
object HomeContentActions {
    const val EXTRA = "com.gentv.tv.home.ACTION_ID"
    const val SHARE_CODE = "share-code"
    const val HISTORY = "history"
    const val SEARCH = "search"
    /** Library row (debug): resolved again when chosen, so no source or item id travels in the action. */
    const val CONTINUE_WATCHING = "continue-watching"
    const val RECENT_CHANNEL = "recent-channel"
    const val RECENT_SOURCE = "recent-source"
    /** Every id the desktop may send; anything else is dropped by [HomeContentActionActivity]. */
    val ALL = setOf(SHARE_CODE, HISTORY, SEARCH, CONTINUE_WATCHING, RECENT_CHANNEL, RECENT_SOURCE)
    const val SOURCE_ENTRY = "com.ai.playtv.ui.test.sourceentry.SourceEntryActivity"
    const val HOST_PACKAGE = "com.gentv.tv"
}

/** One shortcut of the public summary, in display order. */
data class HomeShortcut(val id: String, val title: String, val subtitle: String)

/** What the host asked for, already checked to come from [HomeContentActions.HOST_PACKAGE]. */
data class HomeContentRequest(
    /** Calling UID of the request; personal content additionally needs its signing certificate trusted. */
    val hostUid: Int,
    val chinese: Boolean,
    /** Flattened [HomeContentActionActivity] that every actionable item opens. */
    val activity: String,
    /**
     * The host declared the optional capability `itemIcon`: items may carry an `icon` (white glyph on
     * transparent) that it draws as a text card with a large glyph (docs/feature/gentv-desktop-display.md).
     */
    val itemIcon: Boolean,
    val shortcuts: List<HomeShortcut>,
    /** The app's own name, the title of the public snapshot (no host or partner names on the desktop). */
    val appName: String,
)

/**
 * Variant content for the desktop, implemented by the Application. Runs on the service worker thread;
 * returns the complete snapshot, or null to send the public shortcuts. It must answer well within the
 * host's request timeout (about one second).
 */
interface HomeContentSource {
    fun snapshot(request: HomeContentRequest): JSONObject?
}

/**
 * Bound GHCP provider. Without a [HomeContentSource] it exposes only the public shortcuts, never
 * saved sources or viewing history; the debug variant adds the library row for a trusted host.
 */
class HomeContentService : Service() {
    private lateinit var worker: HandlerThread
    private lateinit var endpoint: Messenger

    override fun onCreate() {
        super.onCreate()
        worker = HandlerThread("playtv-home-content").also { it.start() }
        endpoint = Messenger(Handler(worker.looper, ::handleRequest))
    }

    override fun onBind(intent: Intent): IBinder = endpoint.binder

    override fun onDestroy() {
        worker.quitSafely()
        super.onDestroy()
    }

    private fun handleRequest(request: Message): Boolean {
        if (request.what != 1 || request.replyTo == null) return true
        if (packageManager.getPackagesForUid(request.sendingUid)?.contains(HomeContentActions.HOST_PACKAGE) != true) return true
        if (request.data.getInt("protocolMajor", 0) != 1) return true

        val locale = request.data.getString("locale").orEmpty()
        val chinese = if (locale.isEmpty()) Locale.getDefault().language == "zh"
            else Locale.forLanguageTag(locale).language == "zh"
        val launch = packageManager.getLeanbackLaunchIntentForPackage(packageName)
            ?: packageManager.getLaunchIntentForPackage(packageName)
        val component = launch?.component
        val appName = applicationInfo.loadLabel(packageManager).toString()
        val snapshot = if (component != null && component.className == HomeContentActions.SOURCE_ENTRY) {
            // Cards open the action page, which reaches the entry page even when PlayTV is already open.
            val activity = ComponentName(this, HomeContentActionActivity::class.java).flattenToShortString()
            val shortcuts = shortcuts(chinese)
            val personal = try {
                (application as? HomeContentSource)?.snapshot(HomeContentRequest(request.sendingUid, chinese, activity,
                    request.data.getBoolean("itemIcon", false), shortcuts, appName))
            } catch (_: RuntimeException) {
                null // The public shortcuts stay available when the library cannot be read.
            }
            personal ?: summary(appName, JSONArray().apply {
                shortcuts.forEach { put(shortcutItem(it, activity)) }
            })
        } else {
            // Other build variants do not yet have the source-entry navigation.
            summary(appName, JSONArray().apply {
                component?.let {
                    put(JSONObject().put("id", "open-playtv")
                        .put("title", if (chinese) "打开 $appName" else "Open $appName")
                        .put("activity", it.flattenToShortString()))
                }
            })
        }
        val response = Message.obtain(null, 2).apply {
            arg1 = request.arg1
            data = Bundle().apply { putString("snapshot", snapshot.toString()) }
        }
        try {
            request.replyTo.send(response)
        } catch (_: RemoteException) {
            // The host may have left the home screen while the reply was being prepared.
        }
        return true
    }

    companion object {
        /** The public shortcuts, in display order. */
        fun shortcuts(chinese: Boolean): List<HomeShortcut> = listOf(
            HomeShortcut(HomeContentActions.SHARE_CODE, if (chinese) "输入分享码" else "Enter share code",
                if (chinese) "通过分享码解析播放源" else "Open a shared playback source"),
            HomeShortcut(HomeContentActions.HISTORY, if (chinese) "播放记录" else "History",
                if (chinese) "查看历史播放源" else "View source history"),
            HomeShortcut(HomeContentActions.SEARCH, if (chinese) "搜索" else "Search",
                if (chinese) "搜索已保存的频道和影片" else "Search saved channels and videos"),
        )

        fun shortcutItem(shortcut: HomeShortcut, activity: String): JSONObject = JSONObject()
            .put("id", shortcut.id).put("title", shortcut.title).put("subtitle", shortcut.subtitle)
            .put("activity", activity).put("actionId", shortcut.id)

        /**
         * The public snapshot: `summary`, titled with the app's name. The host shows no app label above a
         * summary, so the title is what names the source; it carries no host or partner name.
         */
        fun summary(title: String, items: JSONArray): JSONObject = JSONObject()
            .put("protocolMajor", 1).put("snapshotId", "playtv-shortcuts-2")
            .put("template", "summary").put("privacy", "public").put("ttlSeconds", 300)
            .put("title", title).put("items", items)
    }
}

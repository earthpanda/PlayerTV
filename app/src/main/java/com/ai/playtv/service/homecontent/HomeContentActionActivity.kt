package com.ai.playtv.service.homecontent

import android.app.Activity
import android.content.Intent
import android.os.Bundle

/**
 * Target of every actionable GenTV desktop card. GenTV starts it with FLAG_ACTIVITY_NEW_TASK; were the
 * cards to start the entry page directly, a second card chosen while PlayTV is still open would match
 * the task's first launch (extras are not compared) and Android would only bring that task forward,
 * dropping the action. This page runs in its own, empty task and hands a known [HomeContentActions]
 * id to the entry page, clearing the pages above it so the entry page receives it in onNewIntent.
 * Unknown ids open the entry page without an action. Normal launches from the app icon are unaffected.
 */
class HomeContentActionActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            val entry = (packageManager.getLeanbackLaunchIntentForPackage(packageName)
                ?: packageManager.getLaunchIntentForPackage(packageName))?.component
            val actionId = intent?.getStringExtra(HomeContentActions.EXTRA)?.takeIf { it in HomeContentActions.ALL }
            if (entry != null) {
                try {
                    startActivity(Intent(Intent.ACTION_VIEW).setComponent(entry)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        .apply { actionId?.let { putExtra(HomeContentActions.EXTRA, it) } })
                } catch (_: RuntimeException) {
                    // The entry page is unavailable (for example disabled); nothing else to open.
                }
            }
        }
        finish()
    }
}

package com.ai.playtv.service.homecontent

import android.content.Context

/** Checks the package assigned by Android to the Binder caller. */
internal object GenTvHostTrust {
    fun isHost(context: Context, uid: Int): Boolean =
        context.packageManager.getPackagesForUid(uid)?.contains(HomeContentActions.HOST_PACKAGE) == true
}

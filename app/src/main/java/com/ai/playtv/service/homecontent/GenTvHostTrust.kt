package com.ai.playtv.service.homecontent

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import java.security.MessageDigest

/**
 * Who may read the library row (GHCP §10: personal data needs the caller's UID, package and a trusted
 * signing certificate, not the package name alone). Public shortcut icons need only the package.
 */
internal object GenTvHostTrust {
    /**
     * The official GenTV release certificate and its fixed project debug certificate. Both PlayTV
     * variants use this list; other signing identities receive only the public shortcuts.
     */
    private val TRUSTED = setOf(
        "8d5b5378f9056880f3036d44bc2f4a48322141fbb8d8bc91951d61a4652d997f",
        "88b8409533707c53011bb80b869869e6d58c400046cc814a09c5f7e07cc8a521",
    )

    /** The UID belongs to the GenTV package. */
    fun isHost(context: Context, uid: Int): Boolean =
        context.packageManager.getPackagesForUid(uid)?.contains(HomeContentActions.HOST_PACKAGE) == true

    /** [isHost], and the package is signed by exactly one trusted certificate. */
    fun isTrusted(context: Context, uid: Int): Boolean {
        if (!isHost(context, uid)) return false
        return try {
            val manager = context.packageManager
            val signers = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val info = manager.getPackageInfo(HomeContentActions.HOST_PACKAGE, PackageManager.GET_SIGNING_CERTIFICATES)
                if (info.applicationInfo?.uid != uid) return false
                info.signingInfo?.takeUnless { it.hasMultipleSigners() }?.signingCertificateHistory?.lastOrNull()
                    ?.let { arrayOf(it) }
            } else {
                @Suppress("DEPRECATION")
                val info = manager.getPackageInfo(HomeContentActions.HOST_PACKAGE, PackageManager.GET_SIGNATURES)
                if (info.applicationInfo?.uid != uid) return false
                @Suppress("DEPRECATION")
                info.signatures
            }
            val only = signers?.singleOrNull() ?: return false
            MessageDigest.getInstance("SHA-256").digest(only.toByteArray())
                .joinToString("") { "%02x".format(it) } in TRUSTED
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
    }
}

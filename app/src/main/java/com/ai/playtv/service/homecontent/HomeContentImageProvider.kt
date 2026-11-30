package com.ai.playtv.service.homecontent

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.ParcelFileDescriptor
import com.ai.playtv.SourcePreviewApplication
import java.io.FileNotFoundException

/**
 * Read-only images of the GenTV desktop cards (GHCP §6). Not exported: GenTV reads only the exact
 * URIs granted with each snapshot, and every read checks the caller again ([LibraryHomeContent.image]).
 */
class HomeContentImageProvider : ContentProvider() {
    override fun onCreate() = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw SecurityException("Read only")
        val app = context?.applicationContext as? SourcePreviewApplication ?: throw FileNotFoundException()
        val file = app.homeContent.image(uri.pathSegments, Binder.getCallingUid()) ?: throw FileNotFoundException()
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun getType(uri: Uri): String? = when (uri.pathSegments.firstOrNull()) {
        "icon" -> "image/png"
        "card" -> "image/jpeg"
        else -> null
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?,
        sortOrder: String?): Cursor? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
}

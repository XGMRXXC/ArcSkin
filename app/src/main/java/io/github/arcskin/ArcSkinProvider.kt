package io.github.arcskin

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import java.io.FileNotFoundException

/**
 * Read-only ContentProvider enabling 100% rootless config, preset list, and custom theme
 * pack synchronization between the ArcSkin app and Arcaea (works under both LSPatch and LSPosed).
 */
class ArcSkinProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val ctx = context ?: return null
        if (method != Prefs.METHOD_GET_STATE) return null
        return SharedConfig.buildProviderStateBundle(ctx)
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") {
            throw SecurityException("ArcSkinProvider is read-only")
        }
        val ctx = context ?: throw FileNotFoundException("Provider context unavailable")
        val path = uri.path.orEmpty()
        if (path != "/themes_bundle.zip") {
            throw FileNotFoundException("Unsupported URI: $uri")
        }
        val bundleFile = SharedConfig.ensureThemesBundleFile(ctx)
        if (!bundleFile.exists()) {
            throw FileNotFoundException("Themes bundle unavailable")
        }
        return ParcelFileDescriptor.open(bundleFile, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun getType(uri: Uri): String? =
        if (uri.path == "/themes_bundle.zip") "application/zip" else null

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? {
        throw UnsupportedOperationException("ArcSkinProvider is read-only")
    }

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
        throw UnsupportedOperationException("ArcSkinProvider is read-only")
    }

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int {
        throw UnsupportedOperationException("ArcSkinProvider is read-only")
    }
}

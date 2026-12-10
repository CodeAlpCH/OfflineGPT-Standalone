package com.offlinegpt.app.standalone.utils

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.Settings
import androidx.core.content.ContextCompat
import java.io.File

/**
 * All-files access for user model folders (own folder / SD card).
 *
 * The native engines open models by file path (fopen/mmap), so a SAF `content://` grant is not
 * enough. With MANAGE_EXTERNAL_STORAGE (API 30+) or legacy storage (API ≤ 29) the real
 * `/storage/...` path is readable by llama.cpp, LiteRT-LM, MNN and the SD backend.
 * The permission is only requested when the user chooses an external location.
 */
object ExternalStorageAccess {

    const val EXTERNAL_STORAGE_AUTHORITY = "com.android.externalstorage.documents"
    private const val DOWNLOADS_AUTHORITY = "com.android.providers.downloads.documents"

    fun hasAllFilesAccess(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
                PackageManager.PERMISSION_GRANTED
        }

    /** API 30+: settings page for this app. Below R use runtime [legacyPermissions]. */
    fun allFilesAccessIntent(context: Context): Intent =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Intent(
                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.parse("package:${context.packageName}"),
            )
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
        }

    /** Fallback when a ROM lacks the per-app page. */
    fun allFilesAccessFallbackIntent(): Intent? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
        } else {
            null
        }

    val legacyPermissions: Array<String> = arrayOf(
        Manifest.permission.READ_EXTERNAL_STORAGE,
        Manifest.permission.WRITE_EXTERNAL_STORAGE,
    )

    fun needsSettingsPage(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R

    /** Folder picked via OpenDocumentTree → real filesystem directory, or null if not a local volume. */
    fun treeUriToDirectory(context: Context, treeUri: Uri): File? {
        if (treeUri.authority != EXTERNAL_STORAGE_AUTHORITY) return null
        val docId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull() ?: return null
        return externalDocIdToFile(docId, primaryRoot(), volumeRoots(context))
    }

    /**
     * Picked file (GetContent / OpenDocument) → real file when it is readable by path.
     * Returns null when the provider is not backed by local storage or access is missing.
     */
    fun documentUriToFile(context: Context, uri: Uri): File? {
        if (!hasAllFilesAccess(context)) return null
        val candidate: File? = when {
            uri.scheme == "file" -> uri.path?.let { File(it) }
            uri.authority == EXTERNAL_STORAGE_AUTHORITY -> runCatching {
                DocumentsContract.getDocumentId(uri)
            }.getOrNull()?.let { externalDocIdToFile(it, primaryRoot(), volumeRoots(context)) }
            uri.authority == DOWNLOADS_AUTHORITY -> runCatching {
                DocumentsContract.getDocumentId(uri)
            }.getOrNull()?.let { id ->
                when {
                    id.startsWith("raw:") -> File(id.removePrefix("raw:"))
                    else -> queryDataColumn(context, uri)
                }
            }
            uri.authority == MediaStore.AUTHORITY -> queryDataColumn(context, uri)
            else -> null
        }
        return candidate?.takeIf { it.isFile && it.canRead() }
    }

    /**
     * `primary:Models/x` → `<primaryRoot>/Models/x`; `1234-ABCD:Models` → that volume's root.
     * Pure mapping so it can be unit-tested.
     */
    fun externalDocIdToFile(docId: String, primaryRoot: File, volumeRoots: Map<String, File>): File? {
        val sep = docId.indexOf(':')
        if (sep <= 0) return null
        val volume = docId.substring(0, sep)
        val rel = docId.substring(sep + 1).trim('/')
        if (rel.split('/').any { it == ".." }) return null
        val root = when {
            volume.equals("primary", ignoreCase = true) -> primaryRoot
            volume.equals("home", ignoreCase = true) -> File(primaryRoot, "Documents")
            else -> volumeRoots[volume.uppercase()] ?: File("/storage/$volume")
        }
        return if (rel.isEmpty()) root else File(root, rel)
    }

    @Suppress("DEPRECATION")
    private fun primaryRoot(): File = Environment.getExternalStorageDirectory()

    private fun volumeRoots(context: Context): Map<String, File> {
        val sm = context.getSystemService(StorageManager::class.java) ?: return emptyMap()
        val out = mutableMapOf<String, File>()
        for (v in sm.storageVolumes) {
            val uuid = v.uuid ?: continue
            val dir = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) v.directory else File("/storage/$uuid")
            if (dir != null) out[uuid.uppercase()] = dir
        }
        return out
    }

    @Suppress("DEPRECATION")
    private fun queryDataColumn(context: Context, uri: Uri): File? = runCatching {
        context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.DATA), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0)?.takeIf { it.isNotBlank() }?.let { File(it) } else null
        }
    }.getOrNull()
}

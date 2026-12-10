package com.offlinegpt.app.standalone.utils

import android.content.Context
import android.util.Log
import androidx.core.content.edit
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.offlinegpt.app.standalone.chat.getModelFileName
import com.offlinegpt.app.standalone.chat.getVisionModelByName
import java.io.File

/**
 * Where a local model lives.
 * - [INTERNAL]: app storage (`filesDir`), always available.
 * - [DEVICE]: legacy app-specific external dir; still resolved for older installs.
 * - [CUSTOM]: a user folder (own folder or SD card). Needs all-files access so the
 *   native engines (llama.cpp, LiteRT-LM, MNN, SD) can open the real file path.
 */
enum class StorageLocation {
    INTERNAL,
    DEVICE,
    CUSTOM
}

object ModelStorageManager {
    private const val TAG = "ModelStorageManager"
    private const val PREFS_NAME = "model_storage"
    private const val KEY_MODEL_LOCATIONS = "model_locations"
    private const val KEY_CUSTOM_PATH = "custom_storage_path"
    private const val KEY_MODEL_DIRS = "model_custom_dirs"
    private const val KEY_LINKED = "model_linked_in_place"
    private const val KEY_PREFERRED = "preferred_location"

    /** Location-map key for an MNN vision model directory. */
    fun mnnKey(modelId: String) = "mnn:$modelId"

    /** Location-map key for a Stable Diffusion model directory. */
    fun sdKey(modelId: String) = "sd:$modelId"

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getStorageDir(context: Context, location: StorageLocation): File {
        return when (location) {
            StorageLocation.INTERNAL -> context.filesDir
            StorageLocation.DEVICE -> {
                val ext = context.getExternalFilesDir("models")
                if (ext != null && (ext.exists() || ext.mkdirs())) ext else context.filesDir
            }
            StorageLocation.CUSTOM -> {
                val customPath = getCustomStoragePath(context)
                if (customPath != null) {
                    val dir = File(customPath)
                    if (dir.exists() || (ExternalStorageAccess.hasAllFilesAccess(context) && dir.mkdirs())) {
                        dir
                    } else {
                        getStorageDir(context, StorageLocation.DEVICE)
                    }
                } else {
                    getStorageDir(context, StorageLocation.DEVICE)
                }
            }
        }
    }

    // Custom storage path

    fun getCustomStoragePath(context: Context): String? =
        prefs(context).getString(KEY_CUSTOM_PATH, null)

    fun setCustomStoragePath(context: Context, path: String?) {
        prefs(context).edit {
            if (path.isNullOrBlank()) remove(KEY_CUSTOM_PATH) else putString(KEY_CUSTOM_PATH, path)
        }
    }

    /** True when downloads can go to the custom folder right now (folder set, permission, writable). */
    fun isCustomLocationUsable(context: Context): Boolean {
        val path = getCustomStoragePath(context) ?: return false
        if (!ExternalStorageAccess.hasAllFilesAccess(context)) return false
        val dir = File(path)
        return (dir.isDirectory || dir.mkdirs()) && dir.canWrite()
    }

    // Preferred location (last choice in the storage dialog)

    fun getPreferredLocation(context: Context): StorageLocation {
        val raw = prefs(context).getString(KEY_PREFERRED, null)
        val loc = runCatching { raw?.let { StorageLocation.valueOf(it) } }.getOrNull()
            ?: StorageLocation.INTERNAL
        return if (loc == StorageLocation.CUSTOM && !isCustomLocationUsable(context)) {
            StorageLocation.INTERNAL
        } else {
            loc
        }
    }

    fun setPreferredLocation(context: Context, location: StorageLocation) {
        prefs(context).edit { putString(KEY_PREFERRED, location.name) }
    }

    // Per-model location maps

    private fun loadMap(context: Context, key: String): MutableMap<String, String> {
        val json = prefs(context).getString(key, "{}") ?: "{}"
        return try {
            val type = object : TypeToken<MutableMap<String, String>>() {}.type
            Gson().fromJson(json, type) ?: mutableMapOf()
        } catch (_: Exception) {
            mutableMapOf()
        }
    }

    private fun saveMap(context: Context, key: String, map: Map<String, String>) {
        prefs(context).edit {
            putString(key, Gson().toJson(map))
        }
    }

    fun getModelStorageLocation(context: Context, modelName: String): StorageLocation {
        val map = loadMap(context, KEY_MODEL_LOCATIONS)
        val str = map[modelName]
        return try {
            if (str != null) StorageLocation.valueOf(str) else StorageLocation.INTERNAL
        } catch (_: Exception) {
            StorageLocation.INTERNAL
        }
    }

    /**
     * Records [location] for [modelName]. CUSTOM also pins the current custom folder for this
     * model, so changing the folder later never orphans models already stored elsewhere.
     */
    fun setModelStorageLocation(context: Context, modelName: String, location: StorageLocation) {
        val map = loadMap(context, KEY_MODEL_LOCATIONS)
        map[modelName] = location.name
        saveMap(context, KEY_MODEL_LOCATIONS, map)
        val dirs = loadMap(context, KEY_MODEL_DIRS)
        val custom = getCustomStoragePath(context)
        if (location == StorageLocation.CUSTOM && custom != null) dirs[modelName] = custom else dirs.remove(modelName)
        saveMap(context, KEY_MODEL_DIRS, dirs)
        Log.d(TAG, "Set storage for '$modelName' -> $location")
    }

    /** Registers a model file that stays where it is (no copy). It is never deleted by the app. */
    fun linkModelInPlace(context: Context, modelName: String, file: File) {
        val map = loadMap(context, KEY_MODEL_LOCATIONS)
        map[modelName] = StorageLocation.CUSTOM.name
        saveMap(context, KEY_MODEL_LOCATIONS, map)
        val dirs = loadMap(context, KEY_MODEL_DIRS)
        dirs[modelName] = file.parentFile?.absolutePath ?: return
        saveMap(context, KEY_MODEL_DIRS, dirs)
        val linked = loadMap(context, KEY_LINKED)
        linked[modelName] = file.absolutePath
        saveMap(context, KEY_LINKED, linked)
    }

    /** True for files the user linked in place: removing the model must not delete them. */
    fun isLinkedInPlace(context: Context, modelName: String): Boolean =
        loadMap(context, KEY_LINKED).containsKey(modelName)

    fun removeModelStorageLocation(context: Context, modelName: String) {
        for (key in listOf(KEY_MODEL_LOCATIONS, KEY_MODEL_DIRS, KEY_LINKED)) {
            val map = loadMap(context, key)
            if (map.remove(modelName) != null) saveMap(context, key, map)
        }
    }

    /** Base directory recorded for [modelName] (pinned custom folder or the location's dir). */
    fun getModelDir(context: Context, modelName: String): File {
        val location = getModelStorageLocation(context, modelName)
        if (location == StorageLocation.CUSTOM) {
            loadMap(context, KEY_MODEL_DIRS)[modelName]?.let { return File(it) }
        }
        return getStorageDir(context, location)
    }

    fun getModelFile(context: Context, modelName: String): File? {
        val fileName = getModelFileName(context, modelName) ?: return null
        val savedLocation = getModelStorageLocation(context, modelName)
        val primaryFile = File(getModelDir(context, modelName), fileName)
        if (primaryFile.exists()) return primaryFile
        if (isLinkedInPlace(context, modelName)) return primaryFile

        val fallbackLocations = StorageLocation.entries.filter { it != savedLocation }
        for (loc in fallbackLocations) {
            val fallbackFile = File(getStorageDir(context, loc), fileName)
            if (fallbackFile.exists()) {
                Log.d(TAG, "Model '$modelName' found at fallback $loc, updating record")
                setModelStorageLocation(context, modelName, loc)
                return fallbackFile
            }
        }

        return primaryFile
    }

    /**
     * Directory-based models (MNN vision, Stable Diffusion): `<base>/<subPath>`.
     * Falls back to app storage when an older install still lives there.
     */
    fun resolveModelSubDir(context: Context, key: String, subPath: String): File {
        val primary = File(getModelDir(context, key), subPath)
        if (primary.exists()) return primary
        val internal = File(context.filesDir, subPath)
        if (getModelStorageLocation(context, key) != StorageLocation.INTERNAL && internal.exists()) return internal
        return primary
    }

    fun getTargetDir(context: Context, modelName: String, location: StorageLocation): File {
        setModelStorageLocation(context, modelName, location)
        return getModelDir(context, modelName)
    }

    @Suppress("UsableSpace")
    fun getAvailableStorageInfo(context: Context): Pair<Long, Long> {
        val internalFree = context.filesDir.usableSpace
        val customPath = getCustomStoragePath(context)
        val customFree = if (customPath != null) File(customPath).usableSpace else {
            context.getExternalFilesDir("models")?.usableSpace ?: 0L
        }
        return Pair(internalFree, customFree)
    }

    fun isExternalStorageAvailable(context: Context): Boolean {
        val ext = context.getExternalFilesDir("models")
        return ext != null && (ext.exists() || ext.mkdirs())
    }

    // Vision model companion file (mmproj)

    fun getMmprojFile(context: Context, modelName: String): File? {
        val visionModel = getVisionModelByName(modelName) ?: return null
        val mainFile = getModelFile(context, modelName) ?: return null
        return File(mainFile.parentFile, visionModel.mmprojFileName)
    }

    fun isVisionModelFullyInstalled(context: Context, modelName: String): Boolean {
        val visionModel = getVisionModelByName(modelName) ?: return false
        val mainFile = getModelFile(context, modelName)
        val mmprojFile = getMmprojFile(context, modelName)
        if (mainFile == null || !mainFile.exists() || mmprojFile == null || !mmprojFile.exists()) return false
        val minMmprojSize = (visionModel.mmprojSize * 0.9).toLong()
        if (mmprojFile.length() < minMmprojSize) {
            Log.w(TAG, "mmproj truncated: ${mmprojFile.length()} < expected ~${visionModel.mmprojSize}, deleting")
            mmprojFile.delete()
            return false
        }
        return true
    }

    fun deleteVisionModelFiles(context: Context, modelName: String) {
        val mainFile = getModelFile(context, modelName)
        val mmprojFile = getMmprojFile(context, modelName)
        mainFile?.let { if (it.exists()) it.delete() }
        mmprojFile?.let { if (it.exists()) it.delete() }
        removeModelStorageLocation(context, modelName)
        Log.d(TAG, "Deleted vision model files for '$modelName'")
    }
}

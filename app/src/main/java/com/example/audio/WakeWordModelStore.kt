package com.example.audio

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

data class WakeWordModelInventory(
    val hasMelModel: Boolean = false,
    val hasEmbeddingModel: Boolean = false,
    val hasHeyBixbyModel: Boolean = false,
    val sourceLabel: String = "Not Installed"
) {
    val isComplete: Boolean
        get() = hasMelModel && hasEmbeddingModel && hasHeyBixbyModel
}

/**
 * Resolves and manages the three required openWakeWord LiteRT (.tflite) model files:
 *  1. melspectrogram.tflite
 *  2. embedding_model.tflite
 *  3. hey_bixby.tflite
 *
 * Models may be bundled in `app/src/main/assets/wakeword/` OR imported at runtime
 * into internal app storage (`filesDir/wakeword/`) using Android's SAF document picker.
 */
object WakeWordModelStore {
    private const val TAG = "WakeWordModelStore"
    const val ASSET_DIR = "wakeword"
    const val MEL_MODEL_NAME = "melspectrogram.tflite"
    const val EMBEDDING_MODEL_NAME = "embedding_model.tflite"
    const val WAKE_WORD_MODEL_NAME = "hey_bixby.tflite"

    private fun internalDir(context: Context): File =
        File(context.filesDir, ASSET_DIR).apply { if (!exists()) mkdirs() }

    private fun assetExists(context: Context, fileName: String): Boolean {
        return runCatching {
            context.assets.list(ASSET_DIR)?.contains(fileName) == true
        }.getOrDefault(false)
    }

    private fun internalFile(context: Context, fileName: String): File =
        File(internalDir(context), fileName)

    fun inspectInventory(context: Context): WakeWordModelInventory {
        val melInternal = internalFile(context, MEL_MODEL_NAME).let { it.exists() && it.length() > 1024 }
        val embInternal = internalFile(context, EMBEDDING_MODEL_NAME).let { it.exists() && it.length() > 1024 }
        val bixbyInternal = internalFile(context, WAKE_WORD_MODEL_NAME).let { it.exists() && it.length() > 1024 }

        val melAsset = assetExists(context, MEL_MODEL_NAME)
        val embAsset = assetExists(context, EMBEDDING_MODEL_NAME)
        val bixbyAsset = assetExists(context, WAKE_WORD_MODEL_NAME)

        val hasMel = melInternal || melAsset
        val hasEmb = embInternal || embAsset
        val hasBixby = bixbyInternal || bixbyAsset

        val source = when {
            melInternal || embInternal || bixbyInternal -> "Imported Storage"
            melAsset || embAsset || bixbyAsset -> "Bundled Assets"
            else -> "Not Installed"
        }

        return WakeWordModelInventory(
            hasMelModel = hasMel,
            hasEmbeddingModel = hasEmb,
            hasHeyBixbyModel = hasBixby,
            sourceLabel = source
        )
    }

    fun loadModelBuffer(context: Context, fileName: String): ByteBuffer? {
        val local = internalFile(context, fileName)
        if (local.exists() && local.length() > 1024) {
            return runCatching {
                FileInputStream(local).use { fis ->
                    val channel = fis.channel
                    channel.map(FileChannel.MapMode.READ_ONLY, 0, channel.size())
                }
            }.onFailure { Log.e(TAG, "Failed to mmap $fileName from filesDir", it) }.getOrNull()
        }

        if (assetExists(context, fileName)) {
            return runCatching {
                context.assets.open("$ASSET_DIR/$fileName").use { stream ->
                    val bytes = stream.readBytes()
                    ByteBuffer.allocateDirect(bytes.size).apply {
                        order(ByteOrder.nativeOrder())
                        put(bytes)
                        rewind()
                    }
                }
            }.onFailure { Log.e(TAG, "Failed to load $fileName from assets", it) }.getOrNull()
        }

        return null
    }

    /**
     * Imports user-selected `.tflite` model files into `filesDir/wakeword/`.
     * Recognizes `melspectrogram.tflite`, `embedding_model.tflite`, and `hey_bixby.tflite`
     * (or any custom `*.tflite` containing `bixby` as `hey_bixby.tflite`).
     */
    fun importModels(context: Context, uris: List<Uri>): Pair<Int, String?> {
        if (uris.isEmpty()) return 0 to null
        var importedCount = 0
        val unmatchedNames = mutableListOf<String>()
        val targetDir = internalDir(context)

        for (uri in uris) {
            val displayName = resolveDisplayName(context, uri)?.lowercase()?.trim().orEmpty()
            val mappedTargetName = when {
                displayName == MEL_MODEL_NAME || displayName.contains("melspectrogram") -> MEL_MODEL_NAME
                displayName == EMBEDDING_MODEL_NAME || displayName.contains("embedding") -> EMBEDDING_MODEL_NAME
                displayName == WAKE_WORD_MODEL_NAME ||
                    displayName.contains("bixby") -> WAKE_WORD_MODEL_NAME
                else -> null
            }

            if (mappedTargetName == null) {
                unmatchedNames.add(displayName.ifBlank { uri.lastPathSegment ?: "unknown" })
                continue
            }

            val dest = File(targetDir, mappedTargetName)
            val copied = runCatching {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    dest.outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
                dest.exists() && dest.length() > 1024
            }.onFailure {
                Log.e(TAG, "Failed to import $displayName", it)
                dest.delete()
            }.getOrDefault(false)

            if (copied) {
                importedCount++
            }
        }

        val warning = if (unmatchedNames.isNotEmpty()) {
            "Skipped unrecognized file(s): ${unmatchedNames.joinToString(", ")}. Expected melspectrogram.tflite, embedding_model.tflite, hey_bixby.tflite."
        } else {
            null
        }
        return importedCount to warning
    }

    fun clearImportedModels(context: Context) {
        val dir = internalDir(context)
        dir.listFiles()?.forEach { it.delete() }
    }

    private fun resolveDisplayName(context: Context, uri: Uri): String? {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) return cursor.getString(idx)
                }
            }
        return uri.lastPathSegment?.substringAfterLast('/')
    }
}

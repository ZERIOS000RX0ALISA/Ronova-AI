package com.example.ui.screens.chat

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import com.example.domain.export.ExportedConversationFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

internal suspend fun writeExportedConversationToUri(
    context: Context,
    uri: Uri,
    exportedFile: ExportedConversationFile
): Result<Unit> = withContext(Dispatchers.IO) {
    runCatching {
        val output = context.contentResolver.openOutputStream(uri)
            ?: throw IllegalStateException("Unable to open destination file.")
        output.use { stream ->
            stream.write(exportedFile.content.toByteArray(Charsets.UTF_8))
            stream.flush()
        }
    }
}

internal suspend fun prepareShareExportIntent(
    context: Context,
    exportedFile: ExportedConversationFile
): Result<Intent> = withContext(Dispatchers.IO) {
    runCatching {
        val exportDir = File(context.cacheDir, "exported_chats").apply { mkdirs() }
        val targetFile = File(exportDir, exportedFile.fileName)
        targetFile.writeText(exportedFile.content, Charsets.UTF_8)

        val authority = "${context.packageName}.fileprovider"
        val contentUri = FileProvider.getUriForFile(context, authority, targetFile)

        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = exportedFile.format.mimeType
            putExtra(Intent.EXTRA_STREAM, contentUri)
            putExtra(Intent.EXTRA_SUBJECT, exportedFile.fileName)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        Intent.createChooser(sendIntent, "Share ${exportedFile.fileName}").apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (context !is Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
    }
}

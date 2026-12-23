package com.meatproxy.quickdocuments.ui.browser

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.documentfile.provider.DocumentFile
import com.meatproxy.quickdocuments.core.engine.BoundedDirectoryScanner
import com.meatproxy.quickdocuments.core.engine.DeviceScanResult
import com.meatproxy.quickdocuments.core.model.DeviceDocumentItem
import com.meatproxy.quickdocuments.core.model.DeviceFileSortOrder
import com.meatproxy.quickdocuments.core.model.DocumentFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.util.PriorityQueue

object DeviceDocumentScanner {
    fun hasAllFilesAccess(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    fun buildAllFilesSettingsIntent(context: Context): Intent {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Intent(
                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.parse("package:${context.packageName}")
            ).let { specific ->
                if (specific.resolveActivity(context.packageManager) != null) {
                    specific
                } else {
                    Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
                }
            }
        } else {
            Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:${context.packageName}")
            )
        }
    }

    suspend fun scanAllFiles(
        maxFiles: Int,
        sortOrder: DeviceFileSortOrder
    ): DeviceScanResult {
        val extRoot = Environment.getExternalStorageDirectory()
        val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val documents = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
        // Prioritize Downloads and Documents first so recent files are indexed immediately
        val orderedRoots = listOfNotNull(downloads, documents, extRoot)
        return BoundedDirectoryScanner.scanDirectories(
            roots = orderedRoots,
            baseDisplayRoot = extRoot,
            maxFiles = maxFiles,
            sortOrder = sortOrder
        )
    }

    suspend fun scanSafFolder(
        context: Context,
        treeUriString: String,
        maxFiles: Int,
        sortOrder: DeviceFileSortOrder,
        maxDepth: Int = 5,
        maxEntriesVisited: Int = 15_000
    ): DeviceScanResult = withContext(Dispatchers.IO) {
        val treeUri = runCatching { Uri.parse(treeUriString) }.getOrNull()
            ?: return@withContext DeviceScanResult(emptyList(), 0, false)
        val rootDoc = DocumentFile.fromTreeUri(context, treeUri)
            ?: return@withContext DeviceScanResult(emptyList(), 0, false)

        val cap = maxFiles.coerceIn(1, 1000)
        val comparator = BoundedDirectoryScanner.comparatorFor(sortOrder)
        val heap = PriorityQueue<DeviceDocumentItem>(cap + 1, comparator.reversed())
        val queue = ArrayDeque<Triple<DocumentFile, String, Int>>()
        val rootLabel = rootDoc.name ?: formatFolderLabel(treeUriString)
        queue.addLast(Triple(rootDoc, rootLabel, 0))

        var totalMatched = 0
        var entriesVisited = 0
        val ctx = currentCoroutineContext()

        while (queue.isNotEmpty() && entriesVisited < maxEntriesVisited) {
            ctx.ensureActive()
            val (dir, folderPath, depth) = queue.removeFirst()
            val children = runCatching { dir.listFiles() }.getOrDefault(emptyArray())

            for (child in children) {
                if (entriesVisited >= maxEntriesVisited) break
                entriesVisited++
                val name = child.name ?: continue
                if (name.startsWith(".")) continue

                if (child.isDirectory) {
                    if (depth < maxDepth) {
                        queue.addLast(Triple(child, "$folderPath/$name", depth + 1))
                    }
                    continue
                }

                if (!child.isFile) continue
                val format = DocumentFormat.fromFileName(name)
                    ?: DocumentFormat.fromMimeType(child.type)
                    ?: continue

                totalMatched++
                val item = DeviceDocumentItem(
                    id = child.uri.toString(),
                    uriString = child.uri.toString(),
                    filePath = null,
                    displayName = name,
                    relativeFolder = folderPath,
                    format = format,
                    sizeBytes = child.length().coerceAtLeast(0L),
                    dateAddedOrModifiedMs = child.lastModified()
                )

                if (heap.size < cap) {
                    heap.offer(item)
                } else {
                    val worst = heap.peek()
                    if (worst != null && comparator.compare(item, worst) < 0) {
                        heap.poll()
                        heap.offer(item)
                    }
                }
            }
        }

        DeviceScanResult(
            items = heap.toList().sortedWith(comparator),
            totalMatched = totalMatched,
            wasCapped = totalMatched > cap
        )
    }

    fun formatFolderLabel(uriString: String?): String {
        if (uriString.isNullOrBlank()) return "Not selected"
        val decoded = Uri.decode(uriString)
        val afterTree = decoded.substringAfterLast("tree/", decoded)
        return afterTree.substringAfter(':', afterTree).ifBlank { "Selected Folder" }
    }
}

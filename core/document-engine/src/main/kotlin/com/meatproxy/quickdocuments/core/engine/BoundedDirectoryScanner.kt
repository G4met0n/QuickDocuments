package com.meatproxy.quickdocuments.core.engine

import com.meatproxy.quickdocuments.core.model.DeviceDocumentItem
import com.meatproxy.quickdocuments.core.model.DeviceFileSortOrder
import com.meatproxy.quickdocuments.core.model.DocumentFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.util.PriorityQueue

data class DeviceScanResult(
    val items: List<DeviceDocumentItem>,
    val totalMatched: Int,
    val wasCapped: Boolean
)

object BoundedDirectoryScanner {
    private val SKIPPED_DIR_NAMES = setOf(
        "android", "lost.dir", "node_modules", ".git", ".gradle",
        ".thumbnails", ".cache", "cache", "thumbnails", "dcim", "pictures",
        "movies", "music", "alarms", "notifications", "ringtones", "podcasts"
    )

    suspend fun scanDirectories(
        roots: List<File>,
        baseDisplayRoot: File?,
        maxFiles: Int,
        sortOrder: DeviceFileSortOrder,
        maxDepth: Int = 6,
        maxEntriesVisited: Int = 35_000
    ): DeviceScanResult = withContext(Dispatchers.IO) {
        val cap = maxFiles.coerceIn(1, 1000)
        val comparator = comparatorFor(sortOrder)
        // Min-heap keeping the best `cap` items according to `comparator` (reversed so worst sits at head)
        val heap = PriorityQueue<DeviceDocumentItem>(cap + 1, comparator.reversed())
        val visitedDirs = HashSet<String>(256)
        val seenFiles = HashSet<String>(512)
        var totalMatched = 0
        var entriesVisited = 0

        val queue = ArrayDeque<Pair<File, Int>>()
        for (root in roots) {
            if (root.exists() && root.isDirectory) {
                queue.addLast(root to 0)
            }
        }

        val ctx = currentCoroutineContext()
        while (queue.isNotEmpty() && entriesVisited < maxEntriesVisited) {
            ctx.ensureActive()
            val (dir, depth) = queue.removeFirst()
            val canonical = runCatching { dir.canonicalPath }.getOrDefault(dir.absolutePath)
            if (!visitedDirs.add(canonical)) continue

            val children = dir.listFiles() ?: continue
            for (child in children) {
                if (entriesVisited >= maxEntriesVisited) break
                entriesVisited++
                val name = child.name
                if (name.startsWith(".")) continue

                if (child.isDirectory) {
                    if (depth < maxDepth && name.lowercase() !in SKIPPED_DIR_NAMES) {
                        queue.addLast(child to (depth + 1))
                    }
                    continue
                }

                if (!child.isFile || child.length() <= 0L) continue
                val format = DocumentFormat.fromFileName(name) ?: continue
                val fileKey = runCatching { child.canonicalPath }.getOrDefault(child.absolutePath)
                if (!seenFiles.add(fileKey)) continue

                totalMatched++
                val relFolder = computeRelativeFolder(child.parentFile, baseDisplayRoot)
                val item = DeviceDocumentItem(
                    id = fileKey,
                    uriString = "file://${child.absolutePath}",
                    filePath = child.absolutePath,
                    displayName = name,
                    relativeFolder = relFolder,
                    format = format,
                    sizeBytes = child.length(),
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

        val sorted = heap.toList().sortedWith(comparator)
        DeviceScanResult(
            items = sorted,
            totalMatched = totalMatched,
            wasCapped = totalMatched > cap
        )
    }

    fun comparatorFor(sortOrder: DeviceFileSortOrder): Comparator<DeviceDocumentItem> = when (sortOrder) {
        DeviceFileSortOrder.NAME -> compareBy<DeviceDocumentItem> { it.displayName.lowercase() }
            .thenByDescending { it.dateAddedOrModifiedMs }
        DeviceFileSortOrder.TYPE -> compareBy<DeviceDocumentItem> { it.format.shortBadge.lowercase() }
            .thenBy { it.displayName.lowercase() }
        DeviceFileSortOrder.TIME -> compareByDescending<DeviceDocumentItem> { it.dateAddedOrModifiedMs }
            .thenBy { it.displayName.lowercase() }
        DeviceFileSortOrder.SIZE -> compareByDescending<DeviceDocumentItem> { it.sizeBytes }
            .thenBy { it.displayName.lowercase() }
    }

    private fun computeRelativeFolder(parent: File?, baseRoot: File?): String {
        if (parent == null) return ""
        val parentPath = parent.absolutePath
        val basePath = baseRoot?.absolutePath?.trimEnd('/') ?: return parent.name
        return if (parentPath.startsWith(basePath)) {
            parentPath.removePrefix(basePath).trimStart('/').ifEmpty { "Internal Storage" }
        } else {
            parent.name
        }
    }
}

package com.meatproxy.quickdocuments.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.meatproxy.quickdocuments.core.engine.DocumentPreview
import com.meatproxy.quickdocuments.core.model.DeviceFileSortOrder
import com.meatproxy.quickdocuments.core.model.DocumentFormat
import java.util.Calendar

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DocumentSortBar(
    activeSort: DeviceFileSortOrder,
    reversed: Boolean = false,
    onSelectSort: (DeviceFileSortOrder) -> Unit,
    modifier: Modifier = Modifier
) {
    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        DeviceFileSortOrder.entries.forEach { order ->
            val isSelected = activeSort == order
            val arrow = if (isSelected) (if (reversed) " ↑" else " ↓") else ""
            FilterChip(
                selected = isSelected,
                onClick = { onSelectSort(order) },
                label = {
                    Text(
                        text = "${order.label}$arrow",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1
                    )
                }
            )
        }
    }
}

@Composable
fun DocumentPreviewTile(
    displayName: String,
    format: DocumentFormat,
    preview: DocumentPreview?,
    modifier: Modifier = Modifier
) {
    val badgeColor = Color(format.badgeColorHex)
    Surface(
        modifier = modifier
            .width(56.dp)
            .height(72.dp),
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        when (preview) {
            is DocumentPreview.Thumbnail -> {
                if (!preview.bitmap.isRecycled) {
                    Image(
                        bitmap = preview.bitmap.asImageBitmap(),
                        contentDescription = "Preview of $displayName",
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(8.dp)),
                        contentScale = ContentScale.Crop
                    )
                }
            }
            is DocumentPreview.TextSnippet -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.surface)
                        .padding(5.dp),
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = preview.text,
                        fontSize = 6.5.sp,
                        lineHeight = 8.5.sp,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.82f),
                        maxLines = 6,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = format.shortBadge,
                        fontSize = 8.sp,
                        fontWeight = FontWeight.Bold,
                        color = badgeColor
                    )
                }
            }
            DocumentPreview.Unavailable -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(badgeColor.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = format.shortBadge,
                        color = badgeColor,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
            null -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                }
            }
        }
    }
}

fun formatCompactDate(timestampMs: Long): String {
    if (timestampMs <= 0L) return ""
    val now = Calendar.getInstance()
    val then = Calendar.getInstance().apply { timeInMillis = timestampMs }

    val sameYear = now.get(Calendar.YEAR) == then.get(Calendar.YEAR)
    val nowDay = now.get(Calendar.DAY_OF_YEAR)
    val thenDay = then.get(Calendar.DAY_OF_YEAR)

    if (sameYear && nowDay == thenDay) return "Today"
    if (sameYear && nowDay - thenDay == 1) return "Yesterday"

    val day = then.get(Calendar.DAY_OF_MONTH)
    val month = then.get(Calendar.MONTH) + 1
    return if (sameYear) {
        "$day.$month."
    } else {
        "$day.$month.${then.get(Calendar.YEAR) % 100}"
    }
}

package com.upmera.camera.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.upmera.camera.AppState
import com.upmera.camera.remote.DebugEntry
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val timeFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

/**
 * Raw button inputs (newest at the bottom) and what the app did with each.
 * Tap to clear.
 */
@Composable
fun DebugLog(state: AppState, modifier: Modifier = Modifier, maxWidth: Dp = 280.dp, lines: Int = 8) {
    Column(
        modifier
            .widthIn(max = maxWidth)
            .background(Color.Black.copy(alpha = 0.72f), RoundedCornerShape(8.dp))
            .clickable { state.debugLog.clear() }
            .padding(8.dp),
    ) {
        Text(
            "DEBUG · ${state.currentDevice ?: "블루투스 없음"}",
            color = Accent,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace,
        )
        if (state.debugLog.isEmpty()) {
            Text(
                "버튼을 눌러보세요 (탭하면 지우기)",
                color = Color.White.copy(alpha = 0.6f),
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
            )
        }
        state.debugLog.takeLast(lines).forEach { DebugLine(it) }
    }
}

@Composable
private fun DebugLine(entry: DebugEntry) {
    Column(Modifier.padding(top = 4.dp)) {
        Row {
            Text(
                timeFormat.format(Date(entry.timeMillis)),
                color = Color.White.copy(alpha = 0.5f),
                fontSize = 9.sp,
                fontFamily = FontFamily.Monospace,
            )
            Spacer(Modifier.width(4.dp))
            Text(
                "[${entry.route.label}]",
                color = routeColor(entry.route),
                fontSize = 9.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
            )
        }
        Text(entry.raw, color = Color.White, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
        Text(
            entry.result,
            color = if (entry.result.startsWith("→")) Color(0xFF8BE28B) else Color.White.copy(alpha = 0.6f),
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace,
        )
    }
}

private fun routeColor(route: DebugEntry.Route) = when (route) {
    DebugEntry.Route.KEY -> Color(0xFF7FC8FF)
    DebugEntry.Route.SESSION -> Color(0xFFFFB86B)
    DebugEntry.Route.TRANSPORT -> Color(0xFFFF8BD1)
    DebugEntry.Route.VOLUME -> Color(0xFFB9A6FF)
    DebugEntry.Route.DEVICE -> Color(0xFF8BE28B)
}

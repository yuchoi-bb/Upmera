package com.upmera.camera.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.upmera.camera.edit.Look
import com.upmera.camera.edit.Looks
import com.upmera.camera.edit.PhotoOps
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** Filters by season and mood in one long row; the names above jump to their part. */
@Composable
internal fun LookTool(photo: Bitmap, onClose: () -> Unit, onDone: (Bitmap) -> Unit) {
    val scope = rememberCoroutineScope()
    var look by remember { mutableStateOf<Look?>(null) }
    var strength by remember { mutableFloatStateOf(1f) }
    val big = remember(photo) { PhotoOps.small(photo, 1280) }
    val small = remember(photo) { PhotoOps.small(photo, 180) }
    var preview by remember { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(big, look, strength) {
        val l = look
        if (l == null) { preview = null; return@LaunchedEffect }
        delay(30)
        preview = withContext(Dispatchers.Default) { Looks.apply(big, l, strength) }
    }
    val row = rememberLazyListState()
    val tabs = rememberLazyListState()
    val starts = remember { Looks.groups.runningFold(0) { at, g -> at + g.looks.size } }
    val part by remember {
        derivedStateOf {
            // At the far right the last part can't reach the left edge, but it is the one seen.
            val at = if (!row.canScrollForward && row.canScrollBackward) Looks.all.lastIndex else row.firstVisibleItemIndex
            starts.indexOfLast { it <= at }.coerceIn(0, Looks.groups.lastIndex)
        }
    }
    LaunchedEffect(part) { tabs.animateScrollToItem((part - 1).coerceAtLeast(0)) }

    ToolFrame(
        "필터", look != null && strength > 0f, edit = { Looks.apply(photo, look!!, strength) }, onClose, onDone,
        picture = { Image((preview ?: big).asImageBitmap(), null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize()) },
        compare = { CompareView(big, preview ?: big) },
        controls = {
            val chosen = look
            if (chosen == null) Text("필터를 고르세요. 한 번 더 누르면 원본으로 돌아가요", color = Faint, fontSize = 13.sp)
            else LabeledSlider("세기", strength, 0f..1f, { "${(it * 100).roundToInt()}" }) { strength = it }
            LazyRow(Modifier.fillMaxWidth(), state = tabs, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                itemsIndexed(Looks.groups) { i, g ->
                    FilterChip(selected = i == part, onClick = { scope.launch { row.scrollToItem(starts[i]) } }, label = { Text(g.name) })
                }
            }
            LazyRow(Modifier.fillMaxWidth(), state = row, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(Looks.all, key = { it.name }) { l ->
                    LookThumb(small, l, chosen === l) {
                        if (chosen === l) look = null else { look = l; strength = 1f }
                    }
                }
            }
        },
    )
}

@Composable
private fun LookThumb(photo: Bitmap, look: Look, chosen: Boolean, onClick: () -> Unit) {
    val image by produceState<Bitmap?>(null, photo, look) { value = withContext(Dispatchers.Default) { Looks.apply(photo, look, 1f) } }
    Column(Modifier.width(74.dp).clickable(onClick = onClick), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(70.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFF1C1F26))
                .then(if (chosen) Modifier.border(3.dp, Accent, RoundedCornerShape(10.dp)) else Modifier),
        ) {
            image?.let { Image(it.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().padding(if (chosen) 3.dp else 0.dp)) }
        }
        Text(look.name, color = if (chosen) Accent else Color.White, fontSize = 11.sp, maxLines = 1)
    }
}

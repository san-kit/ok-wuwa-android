package com.okww.android.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.ZoomOutMap
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.okww.android.App
import com.okww.android.engine.ConnectionStatus
import com.okww.android.engine.EngineClient
import com.okww.android.engine.EngineException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/** A decoded screenshot and the full image size reported by the engine. */
private class LoadedImage(val key: String, val bitmap: ImageBitmap, val width: Int, val height: Int)

/** `diagnosis.image`: a JPEG scaled to [maxWidth], decoded off the main thread. */
private suspend fun loadDiagnosisImage(client: EngineClient, file: String, maxWidth: Int, quality: Int): LoadedImage? {
    val d = client.request("diagnosis.image", buildJsonObject {
        put("file", file); put("maxWidth", maxWidth); put("quality", quality)
    }, 30_000).jsonObject
    val b64 = (d["jpeg"] as? JsonPrimitive)?.contentOrNull ?: return null
    val bmp: Bitmap = withContext(Dispatchers.Default) {
        val bytes = Base64.decode(b64, Base64.DEFAULT)
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    } ?: return null
    fun int(k: String) = (d[k] as? JsonPrimitive)?.intOrNull ?: 0
    return LoadedImage(file, bmp.asImageBitmap(), int("imageWidth").takeIf { it > 0 } ?: bmp.width, int("imageHeight").takeIf { it > 0 } ?: bmp.height)
}

/**
 * Port of ok-script's Diagnosis page: Capture Screenshot, OCR on the current frame, Dump Threads, and a viewer of the
 * recent screenshots (captures, OCR results and task screenshots) with their boxed variant.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DiagnosisScreen(app: App) {
    val client = app.client
    val status by client.status.collectAsStateWithLifecycle()
    val state by client.state.collectAsStateWithLifecycle()
    if (status != ConnectionStatus.Connected || state == null) {
        NotConnected(status)
        return
    }
    val scope = rememberCoroutineScope()
    val messenger = LocalMessenger.current
    val actionMessenger = LocalActionMessenger.current

    var shots by remember { mutableStateOf<List<DiagShot>>(emptyList()) }
    var signature by remember { mutableStateOf<List<Any>?>(null) }
    var loaded by remember { mutableStateOf(false) }
    var listError by remember { mutableStateOf<String?>(null) }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var showBoxes by rememberSaveable { mutableStateOf(true) }
    var capturing by remember { mutableStateOf(false) }
    var ocrRunning by remember { mutableStateOf(false) }
    var dumping by remember { mutableStateOf(false) }
    var dump by remember { mutableStateOf<Pair<String, String>?>(null) } // path, text
    var showDump by remember { mutableStateOf(false) }
    var zoom by remember { mutableStateOf(false) }

    suspend fun refresh(select: String? = null) {
        try {
            val list = DiagnosisLogic.parseShots(client.request("diagnosis.shots", buildJsonObject { put("limit", DiagnosisLogic.MAX_SHOTS) }))
            listError = null
            loaded = true
            val sig = DiagnosisLogic.signature(list)
            if (select != null && list.any { it.stem == select }) {
                selected = select
            } else if (sig != signature) {
                selected = DiagnosisLogic.nextSelection(selected, shots, list)
            }
            signature = sig
            shots = list
        } catch (e: EngineException) {
            listError = DiagnosisLogic.friendlyError("Listing screenshots", e.message)
        }
    }

    // ok-script refreshes every 2 s while the page is visible
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (isActive) {
                refresh()
                delay(DiagnosisLogic.REFRESH_MS)
            }
        }
    }

    fun capture() {
        scope.launch {
            capturing = true
            try {
                val file = (client.request("diagnosis.capture", null, 20_000).jsonObject["file"] as? JsonPrimitive)?.contentOrNull
                if (file != null) {
                    refresh(DiagnosisLogic.stemOf(file))
                    messenger("Screenshot saved: $file")
                }
            } catch (e: EngineException) {
                messenger(DiagnosisLogic.friendlyError("Capture", e.message))
            }
            capturing = false
        }
    }

    fun runOcr() {
        scope.launch {
            ocrRunning = true
            try {
                val d = client.request("diagnosis.ocr", null, 90_000).jsonObject
                val texts = d["texts"]?.jsonArray?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
                (d["file"] as? JsonPrimitive)?.contentOrNull?.let {
                    showBoxes = true
                    refresh(DiagnosisLogic.stemOf(it))
                }
                messenger("OCR: " + DiagnosisLogic.ocrToast(texts))
            } catch (e: EngineException) {
                messenger(DiagnosisLogic.friendlyError("OCR", e.message))
            }
            ocrRunning = false
        }
    }

    fun dumpThreads() {
        scope.launch {
            dumping = true
            try {
                val d = client.request("diagnosis.dumpThreads", null, 20_000).jsonObject
                val path = (d["path"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                dump = path to (d["text"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                actionMessenger("Saved to $path", "View") { showDump = true }
            } catch (e: EngineException) {
                messenger(DiagnosisLogic.friendlyError("Dump Threads", e.message))
            }
            dumping = false
        }
    }

    val current = shots.firstOrNull { it.stem == selected }

    BoxWithConstraints(Modifier.fillMaxSize()) {
    // phones in portrait: buttons wrap, the viewer sits above the list
    val narrow = maxWidth < 600.dp
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // ------------------------------------------------------------------ header
        val description = @Composable { modifier: Modifier ->
            Text(
                "Captures, OCR results and task screenshots",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = modifier,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        val buttons = @Composable {
            if (dump != null) TextButton(onClick = { showDump = true }) { Text("Last dump") }
            OutlinedButton(onClick = { dumpThreads() }, enabled = !dumping) {
                ButtonIcon(Icons.Filled.Layers, dumping); Spacer(Modifier.width(6.dp)); Text("Dump Threads", maxLines = 1)
            }
            FilledTonalButton(onClick = { runOcr() }, enabled = !ocrRunning) {
                ButtonIcon(Icons.Filled.DocumentScanner, ocrRunning); Spacer(Modifier.width(6.dp)); Text("OCR", maxLines = 1)
            }
            Button(onClick = { capture() }, enabled = !capturing) {
                ButtonIcon(Icons.Filled.PhotoCamera, capturing); Spacer(Modifier.width(6.dp)); Text("Capture Screenshot", maxLines = 1)
            }
        }
        if (narrow) {
            description(Modifier)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) { buttons() }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                description(Modifier.weight(1f))
                buttons()
            }
        }

        // ------------------------------------------------------------------ body
        if (!loaded) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                if (listError != null) ErrorText(listError!!) else CircularProgressIndicator()
            }
        } else if (shots.isEmpty()) {
            EmptyState(listError, capturing) { capture() }
        } else if (narrow) {
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Viewer(
                    client, current, showBoxes,
                    onShowBoxes = { showBoxes = it },
                    onZoom = { zoom = true },
                    modifier = Modifier.fillMaxWidth().weight(0.45f),
                )
                ShotList(
                    shots, selected, listError,
                    onSelect = { selected = it },
                    modifier = Modifier.fillMaxWidth().weight(0.55f),
                )
            }
        } else {
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                ShotList(
                    shots, selected, listError,
                    onSelect = { selected = it },
                    modifier = Modifier.width(320.dp).fillMaxHeight(),
                )
                Viewer(
                    client, current, showBoxes,
                    onShowBoxes = { showBoxes = it },
                    onZoom = { zoom = true },
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )
            }
        }
    }
    }

    if (zoom && current != null) {
        ZoomDialog(client, current, showBoxes, onShowBoxes = { showBoxes = it }) { zoom = false }
    }
    val d = dump
    if (showDump && d != null) DumpDialog(d.first, d.second) { showDump = false }
}

@Composable
private fun ButtonIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, busy: Boolean) {
    if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
    else Icon(icon, null, Modifier.size(18.dp))
}

@Composable
private fun ErrorText(text: String) {
    Text(text, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
}

@Composable
private fun EmptyState(error: String?, capturing: Boolean, onCapture: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(Icons.Outlined.Image, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.size(12.dp))
        Text("No screenshot yet", style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.size(6.dp))
        Text(
            "Capture one to see it here. OCR results and the screenshots tasks save on errors appear here too.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (error != null) {
            Spacer(Modifier.size(8.dp)); ErrorText(error)
        }
        Spacer(Modifier.size(16.dp))
        Button(onClick = onCapture, enabled = !capturing) {
            ButtonIcon(Icons.Filled.PhotoCamera, capturing); Spacer(Modifier.width(6.dp)); Text("Capture Screenshot")
        }
    }
}

@Composable
private fun ShotList(shots: List<DiagShot>, selected: String?, error: String?, onSelect: (String) -> Unit, modifier: Modifier) {
    val listState = rememberLazyListState()
    // keep the newest visible when it is followed
    LaunchedEffect(shots.firstOrNull()?.stem) {
        if (selected == shots.firstOrNull()?.stem) listState.animateScrollToItem(0)
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Recent", style = MaterialTheme.typography.titleMedium)
            Text("${shots.size}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (error != null) Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            items(shots, key = { it.stem }) { shot ->
                val isSelected = shot.stem == selected
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (isSelected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { onSelect(shot.stem) },
                ) {
                    Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                        Text(shot.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                DiagnosisLogic.timeText(shot.time),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (shot.folder.isNotEmpty()) SmallChip(shot.folder, MaterialTheme.colorScheme.tertiary)
                            if (shot.hasBoxes) SmallChip("boxes", MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SmallChip(text: String, color: Color) {
    Surface(shape = RoundedCornerShape(50), color = color.copy(alpha = 0.14f)) {
        Text(text, color = color, fontSize = 11.sp, maxLines = 1, modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp))
    }
}

@Composable
private fun KindTabs(showBoxes: Boolean, onShowBoxes: (Boolean) -> Unit) {
    SingleChoiceSegmentedButtonRow {
        SegmentedButton(
            selected = showBoxes, onClick = { onShowBoxes(true) },
            shape = SegmentedButtonDefaults.itemShape(0, 2),
        ) { Text("Boxes") }
        SegmentedButton(
            selected = !showBoxes, onClick = { onShowBoxes(false) },
            shape = SegmentedButtonDefaults.itemShape(1, 2),
        ) { Text("Original") }
    }
}

/** Loads [file] whenever it (or the screenshot's time, i.e. a rewrite) changes. */
@Composable
private fun rememberShotImage(client: EngineClient, file: String?, time: Long, maxWidth: Int, quality: Int): Pair<LoadedImage?, String?> {
    var image by remember { mutableStateOf<LoadedImage?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(file, time) {
        error = null
        if (file == null) {
            image = null; return@LaunchedEffect
        }
        try {
            val img = loadDiagnosisImage(client, file, maxWidth, quality)
            if (img == null) error = "Could not decode the image" else image = img
        } catch (e: EngineException) {
            error = DiagnosisLogic.friendlyError("Loading the image", e.message)
        }
    }
    return image to error
}

@Composable
private fun Viewer(
    client: EngineClient,
    shot: DiagShot?,
    showBoxes: Boolean,
    onShowBoxes: (Boolean) -> Unit,
    onZoom: () -> Unit,
    modifier: Modifier,
) {
    val file = shot?.path(showBoxes)
    val (image, error) = rememberShotImage(client, file, shot?.time ?: 0L, 1600, 85)
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        shape = MaterialTheme.shapes.large,
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(
                        shot?.title ?: "Screenshots",
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val meta = when {
                        shot == null -> "Captures, OCR results and task screenshots appear here."
                        image != null && image.key == file -> "${DiagnosisLogic.timeText(shot.time)}  ·  ${image.width}×${image.height}"
                        else -> DiagnosisLogic.timeText(shot.time)
                    }
                    Text(
                        (if (shot != null && shot.folder.isNotEmpty()) "${shot.folder}  ·  " else "") + meta,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (shot?.hasBoxes == true) KindTabs(showBoxes, onShowBoxes)
                IconButton(onClick = onZoom, enabled = image != null) { Icon(Icons.Filled.ZoomOutMap, "Full screen") }
            }
            Box(
                Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                    .clickable(enabled = image != null, onClick = onZoom),
                contentAlignment = Alignment.Center,
            ) {
                when {
                    image != null -> Image(image.bitmap, shot?.title, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                    error != null -> ErrorText(error)
                    file != null -> CircularProgressIndicator()
                }
                if (image != null && image.key != file && error == null) CircularProgressIndicator(Modifier.size(28.dp))
                if (image != null && error != null) {
                    Surface(color = MaterialTheme.colorScheme.errorContainer, shape = RoundedCornerShape(8.dp), modifier = Modifier.align(Alignment.BottomCenter).padding(8.dp)) {
                        Text(error, color = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.padding(8.dp))
                    }
                }
            }
        }
    }
}

/** Full-screen pinch-zoom view of the selected screenshot (double tap toggles 1× / 3×). */
@Composable
private fun ZoomDialog(client: EngineClient, shot: DiagShot, showBoxes: Boolean, onShowBoxes: (Boolean) -> Unit, onDismiss: () -> Unit) {
    val file = shot.path(showBoxes)
    // full resolution (frames are 2376 px wide); JPEG keeps the IPC message small
    val (image, error) = rememberShotImage(client, file, shot.time, 4096, 92)
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    fun clamp(o: Offset, s: Float): Offset {
        val maxX = (size.width * (s - 1f) / 2f).coerceAtLeast(0f)
        val maxY = (size.height * (s - 1f) / 2f).coerceAtLeast(0f)
        return Offset(o.x.coerceIn(-maxX, maxX), o.y.coerceIn(-maxY, maxY))
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            Box(
                Modifier.fillMaxSize().onSizeChanged { size = it }
                    .pointerInput(Unit) {
                        detectTransformGestures { centroid, pan, gestureZoom, _ ->
                            val newScale = (scale * gestureZoom).coerceIn(1f, 8f)
                            // zoom around the fingers' centroid
                            val center = Offset(size.width / 2f, size.height / 2f)
                            val focus = centroid - center
                            val o = (offset - focus) * (newScale / scale) + focus + pan
                            scale = newScale
                            offset = clamp(o, newScale)
                        }
                    }
                    .pointerInput(Unit) {
                        detectTapGestures(onDoubleTap = { tap ->
                            if (scale > 1.01f) {
                                scale = 1f; offset = Offset.Zero
                            } else {
                                val center = Offset(size.width / 2f, size.height / 2f)
                                scale = 3f
                                offset = clamp((center - tap) * 2f, 3f)
                            }
                        })
                    },
                contentAlignment = Alignment.Center,
            ) {
                when {
                    image != null -> Image(
                        image.bitmap, shot.title,
                        Modifier.fillMaxSize().graphicsLayer {
                            scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y
                        },
                        contentScale = ContentScale.Fit,
                    )
                    error != null -> Text(error, color = Color.White)
                    else -> CircularProgressIndicator(color = Color.White)
                }
                if (image != null && image.key != file && error == null) CircularProgressIndicator(color = Color.White)
            }
            Row(
                Modifier.fillMaxWidth().safeDrawingPadding().background(Color.Black.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 4.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                IconButton(onClick = onDismiss, colors = IconButtonDefaults.iconButtonColors(contentColor = Color.White)) {
                    Icon(Icons.Filled.Close, "Close")
                }
                Column(Modifier.weight(1f)) {
                    Text(shot.title, color = Color.White, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        DiagnosisLogic.timeText(shot.time) + (image?.let { "  ·  ${it.width}×${it.height}" } ?: "") +
                            "  ·  ${"%.1f".format(scale)}×",
                        color = Color.White.copy(alpha = 0.75f),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (shot.hasBoxes) Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.surface) {
                    KindTabs(showBoxes, onShowBoxes)
                }
            }
        }
    }
}

/** The thread dump: the file lives under the engine's root-owned folder, so it is shown here (copy / share). */
@Composable
private fun DumpDialog(path: String, text: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val messenger = LocalMessenger.current
    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier.fillMaxWidth(0.92f).fillMaxHeight(0.9f),
        title = {
            Column {
                Text("Thread dump")
                Text(path, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        text = {
            Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surfaceContainerLowest, modifier = Modifier.fillMaxSize()) {
                SelectionContainer {
                    Text(
                        text,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        softWrap = false,
                        modifier = Modifier.verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState()).padding(10.dp),
                    )
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = {
                    copyText(context, "Thread dump", text)
                    messenger("Thread dump copied")
                }) { Icon(Icons.Filled.ContentCopy, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Copy") }
                TextButton(onClick = { shareText(context, "Thread dump", text) }) {
                    Icon(Icons.Filled.Share, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Share")
                }
                TextButton(onClick = onDismiss) { Text("Close") }
            }
        },
    )
}

/** Binder transactions are limited to ~1 MB; keep shared/copied text well below. */
private const val MAX_SHARE_CHARS = 400_000

private fun copyText(context: Context, label: String, text: String) {
    val cm = context.getSystemService(ClipboardManager::class.java) ?: return
    cm.setPrimaryClip(ClipData.newPlainText(label, text.take(MAX_SHARE_CHARS)))
}

private fun shareText(context: Context, subject: String, text: String) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, subject)
        putExtra(Intent.EXTRA_TEXT, text.take(MAX_SHARE_CHARS))
    }
    context.startActivity(Intent.createChooser(send, subject).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

package com.okww.android.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CropFree
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FitScreen
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.okww.android.engine.EngineClient
import com.okww.android.engine.EngineException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlin.math.roundToInt

private fun boxColor(id: Int) = Color(MarkupLogic.boxColorArgb(id))

/** Draft of the Modify / new-box dialog. */
private data class BoxDraft(val id: Int?, val original: String, val name: String, val x: String, val y: String, val w: String, val h: String)

private enum class Pending { Prev, Next, Close }

/**
 * Port of ok-script's MarkUpWindow: full-screen editor for the feature boxes of the template screenshots.
 * Pinch zooms / two fingers pan (one finger pans too outside Draw mode), Draw mode drags a box in image pixels,
 * a tap selects the smallest box under it, a double tap opens Modify. Changes are saved explicitly (Save, or the
 * unsaved-changes prompt when switching image / closing) through `templates.setAnnotations`.
 */
@Composable
internal fun MarkupEditor(
    client: EngineClient,
    files: List<String>,
    startFile: String,
    onCurrentChange: (String) -> Unit,
    onClose: (changed: Boolean) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    fun toast(msg: String) {
        scope.launch { snackbar.currentSnackbarData?.dismiss(); snackbar.showSnackbar(msg) }
    }

    var index by remember { mutableStateOf(files.indexOf(startFile).coerceAtLeast(0)) }
    val file = files.getOrElse(index) { startFile }
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    var image by remember { mutableStateOf<ImageBitmap?>(null) }
    var imgW by remember { mutableStateOf(0) }
    var imgH by remember { mutableStateOf(0) }
    val boxes = remember { mutableStateListOf<EditBox>() }
    var savedBoxes by remember { mutableStateOf<List<EditBox>>(emptyList()) }
    var owners by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var loading by remember { mutableStateOf(true) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var changed by remember { mutableStateOf(false) }

    var selectedId by remember { mutableStateOf<Int?>(null) }
    var drawMode by remember { mutableStateOf(false) }
    var dragRect by remember { mutableStateOf<Pair<Offset, Offset>?>(null) }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    var view by remember { mutableStateOf(Viewport(1f, 0f, 0f)) }
    var fitted by remember { mutableStateOf(false) }
    var probe by remember { mutableStateOf<Triple<Int, Int, Int?>?>(null) } // image x, y, ARGB (null = outside)

    var draft by remember { mutableStateOf<BoxDraft?>(null) }
    var confirmDelete by remember { mutableStateOf<EditBox?>(null) }
    var pending by remember { mutableStateOf<Pending?>(null) }

    val dirty = !loading && loadError == null && !MarkupLogic.sameBoxes(boxes, savedBoxes)
    val selected = boxes.firstOrNull { it.id == selectedId }

    fun applyAnnotations(d: JsonObject) {
        val list = d["annotations"]?.jsonArray?.mapIndexed { i, e ->
            val o = e.jsonObject
            fun n(k: String) = (o[k] as? JsonPrimitive)?.doubleOrNull ?: 0.0
            EditBox(i + 1, o.tplStr("name").orEmpty(), n("x"), n("y"), n("width"), n("height"))
        }.orEmpty()
        boxes.clear(); boxes.addAll(list)
        savedBoxes = list
        owners = (d["owners"] as? JsonObject)?.mapValues { (_, v) -> (v as? JsonPrimitive)?.contentOrNull.orEmpty() }.orEmpty()
        if (imgW <= 0) imgW = d.tplInt("width")
        if (imgH <= 0) imgH = d.tplInt("height")
    }

    LaunchedEffect(file) {
        onCurrentChange(file)
        loading = true; loadError = null; selectedId = null; dragRect = null; probe = null; fitted = false
        boxes.clear(); savedBoxes = emptyList()
        try {
            val bmp = loadTemplateBitmap(client, file, 0) ?: throw EngineException("Could not decode $file")
            bitmap = bmp
            image = bmp.asImageBitmap()
            imgW = bmp.width; imgH = bmp.height
            applyAnnotations(client.request("templates.annotations", buildJsonObject { put("file", file) }).jsonObject)
        } catch (e: EngineException) {
            loadError = e.message ?: "Cannot open $file"
        }
        loading = false
    }
    LaunchedEffect(canvasSize, imgW, imgH, fitted) {
        if (!fitted && canvasSize.width > 0 && imgW > 0) {
            view = Viewport.fit(canvasSize.width.toFloat(), canvasSize.height.toFloat(), imgW, imgH)
            fitted = true
        }
    }

    suspend fun save(): Boolean {
        saving = true
        try {
            val d = client.request("templates.setAnnotations", buildJsonObject {
                put("file", file)
                put("annotations", buildJsonArray {
                    boxes.forEach { b ->
                        add(buildJsonObject { put("name", b.name); put("x", b.x); put("y", b.y); put("width", b.w); put("height", b.h) })
                    }
                })
            }, 20_000).jsonObject
            val keep = selectedId?.let { id -> boxes.indexOfFirst { it.id == id } }
            applyAnnotations(d)
            selectedId = keep?.takeIf { it >= 0 }?.let { boxes.getOrNull(it)?.id }
            changed = true
            toast("Saved")
            return true
        } catch (e: EngineException) {
            toast("Not saved: ${e.message}")
            return false
        } finally {
            saving = false
        }
    }

    fun go(p: Pending) {
        when (p) {
            Pending.Prev -> if (index > 0) index--
            Pending.Next -> if (index < files.size - 1) index++
            Pending.Close -> onClose(changed)
        }
    }

    fun request(p: Pending) {
        if (dirty) pending = p else go(p)
    }

    fun openModify(b: EditBox) {
        draft = BoxDraft(b.id, b.name, b.name, b.x.roundToInt().toString(), b.y.roundToInt().toString(), b.w.roundToInt().toString(), b.h.roundToInt().toString())
    }

    fun sample(cx: Float, cy: Float) {
        val bmp = bitmap ?: return
        val ix = view.toImageX(cx).toInt()
        val iy = view.toImageY(cy).toInt()
        probe = Triple(ix, iy, if (ix in 0 until bmp.width && iy in 0 until bmp.height) bmp.getPixel(ix, iy) else null)
    }

    Dialog(
        onDismissRequest = { request(Pending.Close) },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Box(Modifier.fillMaxSize().safeDrawingPadding()) {
                Row(Modifier.fillMaxSize()) {
                    Column(Modifier.weight(1f).fillMaxHeight()) {
                        // ---------------------------------------------------------------- toolbar
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            IconButton(onClick = { request(Pending.Close) }) { Icon(Icons.Filled.Close, "Close") }
                            Text(
                                "Markup Editor · $file" + (if (dirty) " •" else ""),
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(onClick = { request(Pending.Prev) }, enabled = index > 0) {
                                Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Previous image")
                            }
                            Text("${index + 1} / ${files.size}", style = MaterialTheme.typography.labelLarge)
                            IconButton(onClick = { request(Pending.Next) }, enabled = index < files.size - 1) {
                                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Next image")
                            }
                            FilterChip(
                                selected = drawMode,
                                onClick = { drawMode = !drawMode },
                                label = { Text("Draw") },
                                leadingIcon = { Icon(Icons.Filled.CropFree, null, Modifier.size(18.dp)) },
                                enabled = image != null,
                            )
                            OutlinedButton(onClick = { selected?.let(::openModify) }, enabled = selected != null) {
                                Icon(Icons.Filled.Edit, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Modify")
                            }
                            OutlinedButton(
                                onClick = { confirmDelete = selected },
                                enabled = selected != null,
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                            ) {
                                Icon(Icons.Filled.Delete, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Delete")
                            }
                            IconButton(onClick = { fitted = false }, enabled = image != null) { Icon(Icons.Filled.FitScreen, "Fit") }
                            Button(onClick = { scope.launch { save() } }, enabled = dirty && !saving) {
                                Icon(Icons.Filled.Save, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Save")
                            }
                        }
                        // ---------------------------------------------------------------- canvas
                        Box(
                            Modifier.weight(1f).fillMaxWidth().clipToBounds()
                                .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                                .onSizeChanged { canvasSize = it; fitted = false },
                            contentAlignment = Alignment.Center,
                        ) {
                            val img = image
                            if (img != null && loadError == null && !loading) {
                                MarkupCanvas(
                                    image = img, imgW = imgW, imgH = imgH, boxes = boxes, selectedId = selectedId,
                                    view = view, dragRect = dragRect, drawMode = drawMode,
                                    onView = { view = it },
                                    onDrag = { dragRect = it },
                                    onSample = ::sample,
                                    onDrawn = { a, b ->
                                        dragRect = null
                                        val r = MarkupLogic.rectFrom(
                                            view.toImageX(a.x).toDouble(), view.toImageY(a.y).toDouble(),
                                            view.toImageX(b.x).toDouble(), view.toImageY(b.y).toDouble(), imgW, imgH,
                                        )
                                        if (r != null) draft = BoxDraft(null, "", "", r[0].toString(), r[1].toString(), r[2].toString(), r[3].toString())
                                    },
                                    onTap = { p, double ->
                                        val slop = 8.0 / view.scale
                                        val hit = MarkupLogic.hitTest(boxes, view.toImageX(p.x).toDouble(), view.toImageY(p.y).toDouble(), slop)
                                        selectedId = hit?.id
                                        if (double && hit != null) openModify(hit)
                                    },
                                )
                            } else if (loading) {
                                CircularProgressIndicator()
                            } else {
                                Text(loadError ?: "", color = MaterialTheme.colorScheme.error)
                            }
                        }
                        Text(
                            if (drawMode) "Draw: drag over the screenshot to add a feature  ·  pinch to zoom  ·  two fingers to pan"
                            else "Pinch to zoom  ·  drag to pan  ·  tap a box to select it, double tap to modify  ·  turn on Draw to add one",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                        )
                    }
                    // -------------------------------------------------------------------- side panel
                    Column(
                        Modifier.width(260.dp).fillMaxHeight().background(MaterialTheme.colorScheme.surfaceContainer).padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text("Features", style = MaterialTheme.typography.titleMedium)
                        if (boxes.isEmpty() && !loading) {
                            Text(
                                "No features yet. Turn on Draw and drag over the screenshot to add one.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            items(boxes, key = { it.id }) { b ->
                                val sel = b.id == selectedId
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (sel) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                                    modifier = Modifier.fillMaxWidth().selectable(selected = sel, onClick = { selectedId = b.id }),
                                ) {
                                    Row(Modifier.padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Box(Modifier.size(12.dp).clip(RoundedCornerShape(3.dp)).background(boxColor(b.id)))
                                        Spacer(Modifier.width(8.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(b.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text(
                                                "${b.x.roundToInt()}, ${b.y.roundToInt()}  ${b.w.roundToInt()}×${b.h.roundToInt()}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        HorizontalDivider()
                        ColorProbe(probe, imgW, imgH)
                    }
                }
                SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
            }
        }

        // ---------------------------------------------------------------------------- dialogs
        draft?.let { d ->
            val allOwners = MarkupLogic.ownersFor(owners, file, boxes, d.id)
            BoxDialog(
                draft = d, owners = allOwners,
                onChange = { draft = it },
                onDismiss = { draft = null },
                onConfirm = { name, x, y, w, h ->
                    draft = null
                    if (d.id == null) {
                        val id = (boxes.maxOfOrNull { it.id } ?: 0) + 1
                        boxes += EditBox(id, name, x, y, w, h)
                        selectedId = id
                        drawMode = false // MarkUpWindow ends draw mode after a box
                    } else {
                        val i = boxes.indexOfFirst { it.id == d.id }
                        if (i >= 0) boxes[i] = boxes[i].copy(name = name, x = x, y = y, w = w, h = h)
                    }
                },
            )
        }
        confirmDelete?.let { b ->
            AlertDialog(
                onDismissRequest = { confirmDelete = null },
                title = { Text("Confirm Delete") },
                text = { Text("Are you sure you want to delete '${b.name}'?") },
                confirmButton = {
                    TextButton(
                        onClick = { boxes.removeAll { it.id == b.id }; selectedId = null; confirmDelete = null },
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    ) { Text("Delete") }
                },
                dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Cancel") } },
            )
        }
        pending?.let { p ->
            AlertDialog(
                onDismissRequest = { pending = null },
                title = { Text("Unsaved changes") },
                text = { Text("Save the features of $file?") },
                confirmButton = {
                    TextButton(enabled = !saving, onClick = {
                        scope.launch { if (save()) { pending = null; go(p) } }
                    }) { Text("Save") }
                },
                dismissButton = {
                    Row {
                        TextButton(onClick = { pending = null }) { Text("Cancel") }
                        TextButton(
                            onClick = { pending = null; boxes.clear(); boxes.addAll(savedBoxes); go(p) },
                            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                        ) { Text("Discard") }
                    }
                },
            )
        }
    }
}

@Composable
private fun MarkupCanvas(
    image: ImageBitmap,
    imgW: Int,
    imgH: Int,
    boxes: List<EditBox>,
    selectedId: Int?,
    view: Viewport,
    dragRect: Pair<Offset, Offset>?,
    drawMode: Boolean,
    onView: (Viewport) -> Unit,
    onDrag: (Pair<Offset, Offset>?) -> Unit,
    onSample: (Float, Float) -> Unit,
    onDrawn: (Offset, Offset) -> Unit,
    onTap: (Offset, Boolean) -> Unit,
) {
    val measurer = rememberTextMeasurer()
    val labelStyle = TextStyle(color = Color.Black, fontSize = 11.sp, fontFamily = FontFamily.SansSerif)
    // gesture code reads the latest values through these holders (pointerInput is keyed on drawMode only)
    val viewRef = remember { arrayOf(view) }.also { it[0] = view }
    var lastTap by remember { mutableStateOf(0L to Offset.Zero) }

    Canvas(
        Modifier.fillMaxSize().pointerInput(drawMode, imgW, imgH) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val downTime = down.uptimeMillis
                var multi = false
                var moved = false
                val drawing = drawMode
                onSample(down.position.x, down.position.y)
                while (true) {
                    val ev = awaitPointerEvent()
                    val pressed = ev.changes.filter { it.pressed }
                    if (pressed.isEmpty()) break
                    val cw = size.width.toFloat()
                    val ch = size.height.toFloat()
                    if (pressed.size >= 2) {
                        if (!multi) {
                            multi = true
                            onDrag(null)
                        }
                        val zoom = ev.calculateZoom()
                        val pan = ev.calculatePan()
                        val c = ev.calculateCentroid(useCurrent = true)
                        val nv = Viewport.transform(viewRef[0], c.x, c.y, zoom, pan.x, pan.y, cw, ch, imgW, imgH)
                        viewRef[0] = nv
                        onView(nv)
                        ev.changes.forEach { it.consume() }
                    } else if (!multi) {
                        val c = pressed[0]
                        if ((c.position - down.position).getDistance() > viewConfiguration.touchSlop) moved = true
                        if (drawing) {
                            if (moved) onDrag(down.position to c.position)
                        } else if (moved) {
                            val d = c.positionChange()
                            val v = viewRef[0]
                            val nv = Viewport.clamp(v.copy(ox = v.ox + d.x, oy = v.oy + d.y), cw, ch, imgW, imgH)
                            viewRef[0] = nv
                            onView(nv)
                        }
                        onSample(c.position.x, c.position.y)
                        c.consume()
                    }
                }
                if (!multi) {
                    val up = currentEvent.changes.firstOrNull()
                    val end = up?.position ?: down.position
                    if (drawing && moved) {
                        onDrawn(down.position, end)
                    } else if (!moved) {
                        onDrag(null)
                        val now = up?.uptimeMillis ?: downTime
                        val (t, p) = lastTap
                        val double = now - t < viewConfiguration.doubleTapTimeoutMillis &&
                            (p - down.position).getDistance() < viewConfiguration.touchSlop * 2
                        lastTap = if (double) 0L to Offset.Zero else now to down.position
                        onTap(down.position, double)
                    } else onDrag(null)
                }
            }
        },
    ) {
        val s = view.scale
        drawImage(
            image,
            srcOffset = IntOffset.Zero,
            srcSize = IntSize(image.width, image.height),
            dstOffset = IntOffset(view.ox.roundToInt(), view.oy.roundToInt()),
            dstSize = IntSize((imgW * s).roundToInt(), (imgH * s).roundToInt()),
            filterQuality = if (s >= 2f) FilterQuality.None else FilterQuality.Low,
        )
        for (b in boxes) {
            val color = boxColor(b.id)
            val sel = b.id == selectedId
            val tl = Offset(view.ox + (b.x * s).toFloat(), view.oy + (b.y * s).toFloat())
            val sz = Size((b.w * s).toFloat(), (b.h * s).toFloat())
            drawRect(color.copy(alpha = if (sel) 0.25f else 0.12f), tl, sz)
            drawRect(if (sel) Color(0xFF00C800) else color, tl, sz, style = Stroke(if (sel) 3.dp.toPx() else 2.dp.toPx()))
            val text = measurer.measure(b.name, labelStyle)
            val ly = if (tl.y - text.size.height >= 0) tl.y - text.size.height else tl.y
            drawRect(if (sel) Color(0xFF00C800) else color, Offset(tl.x, ly), Size(text.size.width + 8f, text.size.height.toFloat()))
            drawText(text, topLeft = Offset(tl.x + 4f, ly))
        }
        dragRect?.let { (a, b) ->
            val tl = Offset(minOf(a.x, b.x), minOf(a.y, b.y))
            val sz = Size(kotlin.math.abs(a.x - b.x), kotlin.math.abs(a.y - b.y))
            drawRect(Color(0x4D00C800), tl, sz)
            drawRect(Color(0xFF00C800), tl, sz, style = Stroke(2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f))))
            val iw = (sz.width / s).roundToInt()
            val ih = (sz.height / s).roundToInt()
            val text = measurer.measure("${iw}×$ih", labelStyle.copy(color = Color.White))
            drawText(text, topLeft = Offset(tl.x, tl.y + sz.height + 2f))
        }
    }
}

@Composable
private fun ColorProbe(probe: Triple<Int, Int, Int?>?, imgW: Int, imgH: Int) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        val argb = probe?.third
        Box(
            Modifier.size(28.dp).clip(RoundedCornerShape(4.dp))
                .background(if (argb != null) Color(argb) else Color.Transparent)
                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(4.dp)),
        )
        Spacer(Modifier.width(8.dp))
        val text = if (probe == null) "Touch the image to read a pixel" else buildString {
            if (argb != null) append("R:${(argb shr 16) and 0xFF} G:${(argb shr 8) and 0xFF} B:${argb and 0xFF}\n")
            append("Abs: (${probe.first}, ${probe.second})")
            if (imgW > 0 && imgH > 0) append("  Rel: (${"%.3f".format(probe.first.toDouble() / imgW)}, ${"%.3f".format(probe.second.toDouble() / imgH)})")
        }
        Text(text, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
    }
}

/** BBoxDialog: feature name + x / y / width / height in image pixels, with ok-script's name validation. */
@Composable
private fun BoxDialog(
    draft: BoxDraft,
    owners: Map<String, String>,
    onChange: (BoxDraft) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: (String, Double, Double, Double, Double) -> Unit,
) {
    val nameError = MarkupLogic.validateName(draft.name, draft.original, owners)
    val nums = listOf(draft.x, draft.y, draft.w, draft.h).map { it.trim().toIntOrNull() }
    val numsOk = nums.all { it != null && it >= 0 } && (nums[2] ?: 0) >= 1 && (nums[3] ?: 0) >= 1
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Bounding Box") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Name the feature tasks will look for.", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(
                    value = draft.name,
                    onValueChange = { onChange(draft.copy(name = it)) },
                    label = { Text("Category name") },
                    singleLine = true,
                    isError = nameError != null,
                    supportingText = { nameError?.let { Text(it) } },
                    modifier = Modifier.fillMaxWidth(),
                )
                @Composable
                fun num(label: String, value: String, modifier: Modifier, set: (String) -> Unit) = OutlinedTextField(
                    value = value,
                    onValueChange = { v -> set(v.filter(Char::isDigit).take(5)) },
                    label = { Text(label) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = modifier,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    num("X", draft.x, Modifier.weight(1f)) { onChange(draft.copy(x = it)) }
                    num("Y", draft.y, Modifier.weight(1f)) { onChange(draft.copy(y = it)) }
                    num("Width", draft.w, Modifier.weight(1f)) { onChange(draft.copy(w = it)) }
                    num("Height", draft.h, Modifier.weight(1f)) { onChange(draft.copy(h = it)) }
                }
            }
        },
        confirmButton = {
            FilledTonalButton(
                enabled = nameError == null && numsOk,
                onClick = { onConfirm(draft.name.trim(), nums[0]!!.toDouble(), nums[1]!!.toDouble(), nums[2]!!.toDouble(), nums[3]!!.toDouble()) },
            ) { Text("OK") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

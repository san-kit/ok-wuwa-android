package com.okww.android.ui

import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.okww.android.App
import com.okww.android.engine.ConnectionStatus
import com.okww.android.engine.EngineClient
import com.okww.android.engine.EngineException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

internal data class TemplateImage(val file: String, val width: Int, val height: Int, val created: Long, val categories: List<String>)

internal fun JsonObject.tplStr(k: String): String? = (this[k] as? JsonPrimitive)?.contentOrNull
internal fun JsonObject.tplInt(k: String): Int = (this[k] as? JsonPrimitive)?.intOrNull ?: 0

/** Fetches `templates.image` and decodes it off the main thread (thumbnail JPEG when [maxWidth] > 0, else full PNG). */
internal suspend fun loadTemplateBitmap(client: EngineClient, file: String, maxWidth: Int): android.graphics.Bitmap? {
    val d = client.request("templates.image", buildJsonObject {
        put("file", file); if (maxWidth > 0) put("maxWidth", maxWidth)
    }, if (maxWidth > 0) 15_000 else 45_000).jsonObject
    val b64 = d.tplStr("jpeg") ?: d.tplStr("png") ?: return null
    return withContext(Dispatchers.Default) {
        val bytes = Base64.decode(b64, Base64.DEFAULT)
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }
}

/**
 * Port of ok-script's Templates page (TemplateTab): game screenshots whose marked-up features are exported as
 * template crops for custom scripts (`find_one('name')`).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TemplatesScreen(app: App) {
    val client = app.client
    val status by client.status.collectAsStateWithLifecycle()
    val state by client.state.collectAsStateWithLifecycle()
    if (status != ConnectionStatus.Connected || state == null) {
        NotConnected(status)
        return
    }
    val scope = rememberCoroutineScope()
    val messenger = LocalMessenger.current

    var images by remember { mutableStateOf<List<TemplateImage>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var target by remember { mutableStateOf("ok_tasks/assets/templates") }
    var search by rememberSaveable { mutableStateOf("") }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmGenerate by remember { mutableStateOf(false) }
    var markupFile by rememberSaveable { mutableStateOf<String?>(null) }
    val thumbs = remember { mutableStateMapOf<String, ImageBitmap>() }

    suspend fun refresh() {
        try {
            val d = client.request("templates.list").jsonObject
            target = d.tplStr("target") ?: target
            images = d["images"]?.jsonArray?.map {
                val o = it.jsonObject
                TemplateImage(
                    o.tplStr("file").orEmpty(), o.tplInt("width"), o.tplInt("height"),
                    (o["created"] as? JsonPrimitive)?.longOrNull ?: 0L,
                    o["categories"]?.jsonArray?.mapNotNull { c -> (c as? JsonPrimitive)?.contentOrNull }.orEmpty(),
                )
            }.orEmpty()
            if (selected != null && images.none { it.file == selected }) selected = null
            loaded = true
        } catch (e: EngineException) {
            messenger(e.message ?: "Cannot list templates")
        }
    }

    fun screenshot() {
        scope.launch {
            busy = true
            try {
                val file = client.request("templates.screenshot", null, 20_000).jsonObject.tplStr("file")
                refresh()
                selected = file
                messenger("Screenshot saved: $file")
            } catch (e: EngineException) {
                messenger("Screenshot failed: ${e.message}")
            }
            busy = false
        }
    }

    LaunchedEffect(Unit) { refresh() }

    val visible = images.filter { MarkupLogic.matchesSearch(it.file, it.categories, search) }
    val current = images.firstOrNull { it.file == selected }

    BoxWithConstraints(Modifier.fillMaxSize()) {
    // phones in portrait: the search gets its own row and the buttons wrap below it
    val narrow = maxWidth < 600.dp
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val searchRow = @Composable { modifier: Modifier ->
            Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    placeholder = { Text("Search by name or category...", maxLines = 1) },
                    leadingIcon = { Icon(Icons.Filled.Search, null) },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    if (visible.size == images.size) "${images.size}" else "${visible.size} / ${images.size}",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        val buttons = @Composable {
            FilledTonalButton(onClick = { current?.let { markupFile = it.file } }, enabled = current != null && !busy) {
                Icon(Icons.Filled.Edit, null); Spacer(Modifier.width(6.dp)); Text("Markup", maxLines = 1)
            }
            OutlinedButton(onClick = { confirmDelete = true }, enabled = current != null && !busy) {
                Icon(Icons.Filled.Delete, null); Spacer(Modifier.width(6.dp)); Text("Delete", maxLines = 1)
            }
            FilledTonalButton(onClick = { confirmGenerate = true }, enabled = images.any { it.categories.isNotEmpty() } && !busy) {
                Icon(Icons.Filled.FileUpload, null); Spacer(Modifier.width(6.dp)); Text("Save", maxLines = 1)
            }
            Button(onClick = { screenshot() }, enabled = !busy) {
                Icon(Icons.Filled.PhotoCamera, null); Spacer(Modifier.width(6.dp)); Text("Screenshot", maxLines = 1)
            }
        }
        if (narrow) {
            searchRow(Modifier.fillMaxWidth())
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) { buttons() }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                searchRow(Modifier.weight(1f))
                buttons()
            }
        }

        if (loaded && images.isEmpty()) {
            Column(
                Modifier.fillMaxSize().padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(Icons.Outlined.Image, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.size(12.dp))
                Text("No templates yet", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.size(6.dp))
                Text(
                    "Take a screenshot of the game, then mark up the features tasks should find.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.size(16.dp))
                Button(onClick = { screenshot() }, enabled = !busy) {
                    Icon(Icons.Filled.PhotoCamera, null); Spacer(Modifier.width(6.dp)); Text("Take Screenshot")
                }
            }
        } else if (!loaded) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        } else {
            if (visible.isEmpty()) {
                Text("No template matches \"$search\".", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            LazyVerticalGrid(
                columns = GridCells.Adaptive(240.dp),
                contentPadding = PaddingValues(bottom = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                items(visible, key = { it.file }) { img ->
                    TemplateCard(
                        client, img, thumbs, selected = img.file == selected,
                        onClick = { selected = img.file },
                        onOpen = { selected = img.file; markupFile = img.file },
                    )
                }
            }
        }
    }
    }

    if (confirmDelete && current != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Confirm Delete") },
            text = { Text("Are you sure you want to delete '${current.file}'? Its marked features are removed too.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDelete = false
                        scope.launch {
                            busy = true
                            val err = client.tryRequest("templates.delete", buildJsonObject { put("file", current.file) })
                            if (err != null) messenger("Delete failed: $err") else {
                                messenger("Image deleted.")
                                selected = null
                                thumbs.keys.removeAll { it.startsWith(current.file + "@") }
                            }
                            refresh()
                            busy = false
                        }
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }

    if (confirmGenerate) {
        val count = images.sumOf { it.categories.size }
        AlertDialog(
            onDismissRequest = { confirmGenerate = false },
            title = { Text("Generate function") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Exports the $count marked feature(s) as template crops into:")
                    Text(target, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                    Text(
                        "Custom scripts can then find them by name, e.g. find_one('name'). Crops from an earlier export " +
                            "that are no longer marked are removed. Names already used by the app's own templates keep " +
                            "the built-in template.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmGenerate = false
                    scope.launch {
                        busy = true
                        try {
                            val d = client.request("templates.generate", null, 60_000).jsonObject
                            messenger("Saved ${d.tplInt("count")} template(s) to ${d.tplStr("target").orEmpty()}")
                        } catch (e: EngineException) {
                            messenger("Save failed: ${e.message}")
                        }
                        busy = false
                    }
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { confirmGenerate = false }) { Text("Cancel") } },
        )
    }

    markupFile?.let { start ->
        val files = images.map { it.file }
        MarkupEditor(
            client = client,
            files = files.ifEmpty { listOf(start) },
            startFile = start,
            onCurrentChange = { selected = it },
            onClose = { changed ->
                markupFile = null
                if (changed) scope.launch { refresh() }
            },
        )
    }
}

@Composable
private fun TemplateCard(
    client: EngineClient,
    img: TemplateImage,
    thumbs: MutableMap<String, ImageBitmap>,
    selected: Boolean,
    onClick: () -> Unit,
    onOpen: () -> Unit,
) {
    val key = img.file + "@" + img.created
    val thumb = thumbs[key]
    LaunchedEffect(key) {
        if (thumbs[key] == null) {
            try {
                loadTemplateBitmap(client, img.file, 480)?.let { thumbs[key] = it.asImageBitmap() }
            } catch (_: EngineException) {
            }
        }
    }
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainer,
        ),
        border = if (selected) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
            .combinedClickable(onClick = onClick, onDoubleClick = onOpen, onLongClick = onOpen),
    ) {
        val ratio = if (img.width > 0 && img.height > 0) img.width.toFloat() / img.height else 16f / 9f
        Box(
            Modifier.fillMaxWidth().aspectRatio(ratio).background(MaterialTheme.colorScheme.surfaceContainerHighest),
            contentAlignment = Alignment.Center,
        ) {
            if (thumb != null) Image(thumb, img.file, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            else CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
        }
        Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Text(img.file, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                if (img.categories.isEmpty()) "No features" else img.categories.joinToString(", "),
                style = MaterialTheme.typography.bodySmall,
                color = if (img.categories.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

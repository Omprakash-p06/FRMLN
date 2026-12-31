package com.frmln.editor

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.frmln.camera.ui.Cube
import com.frmln.camera.ui.CubeLutParser
import com.frmln.camera.ui.theme.FrmlnColors
import com.frmln.camera.ui.theme.FrmlnDimens
import com.frmln.camera.ui.theme.FrmlnTextStyles
import com.frmln.imaging.EditRecipe
import com.frmln.imaging.EditorPipeline
import com.frmln.imaging.EditorSource
import com.frmln.imaging.History
import com.frmln.imaging.ImagingSession
import com.frmln.imaging.SourceMode
import com.frmln.imaging.Studio
import com.frmln.imaging.caption
import com.frmln.imaging.digest
import com.frmln.imaging.editable
import com.frmln.imaging.saveEdit
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors

private val orange = FrmlnColors.AccentOrange
private val tile = RoundedCornerShape(FrmlnDimens.ModuleCornerRadius)
private val gap = FrmlnDimens.Gutter

@Composable
private fun DeckKey(
    label: String,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Box(
        modifier
            .heightIn(min = FrmlnDimens.MinTouchTarget)
            .clip(tile)
            .background(if (active) FrmlnColors.ModuleSurfaceActive else FrmlnColors.ModuleSurface)
            .border(FrmlnDimens.BevelStroke, if (active) orange else FrmlnColors.ModuleBevel, tile)
            .semantics { selected = active }
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 5.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label.uppercase(),
            style = FrmlnTextStyles.MicroLabel,
            color =
                if (!enabled) {
                    FrmlnColors.TextMuted
                } else if (active) {
                    orange
                } else {
                    FrmlnColors.TextPrimary
                },
        )
    }
}

class EditorMainActivity : ComponentActivity() {
    private val session by lazy { ImagingSession(applicationContext) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val initial =
            buildList {
                intent.data?.let { add(it) }
                intent.clipData?.let {
                        clip ->
                    repeat(minOf(clip.itemCount, 9)) { i -> clip.getItemAt(i).uri?.let { add(it) } }
                }
                @Suppress("DEPRECATION")
                intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)?.let { add(it) }
            }.filter { it.scheme == "content" }.distinct()
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = orange, background = FrmlnColors.Chassis)) {
                var sources by remember { mutableStateOf(initial) }
                val picker =
                    rememberLauncherForActivityResult(
                        ActivityResultContracts.OpenMultipleDocuments(),
                    ) { if (it.isNotEmpty())sources = it }
                Column(
                    Modifier.fillMaxSize().background(
                        MaterialTheme.colorScheme.background,
                    ).statusBarsPadding().navigationBarsPadding().padding(12.dp),
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                    ) {
                        Text("FRMLN   /   EDITOR", style = FrmlnTextStyles.PillLabel, color = FrmlnColors.TextPrimary)
                        TextButton(onClick = { picker.launch(arrayOf("image/*")) }) { Text("OPEN") }
                    }
                    if (sources.isEmpty()) {
                        Spacer(Modifier.weight(1f))
                        Text(
                            "Choose a photograph",
                            style = MaterialTheme.typography.headlineMedium,
                            color = FrmlnColors.TextPrimary,
                        )
                        Text("Open a JPEG, a RAW file or a matching pair.", color = FrmlnColors.TextSecondary)
                        Button(onClick = { picker.launch(arrayOf("image/*")) }) { Text("Open photos") }
                        TextButton(onClick = {
                            picker.launch(arrayOf("image/x-adobe-dng", "image/dng", "image/*"))
                        }) { Text("Stack RAW burst · 2–8 files") }
                        Spacer(Modifier.weight(1f))
                    } else {
                        key(sources) { Workspace(sources, session) }
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        session.close()
        super.onDestroy()
    }
}

private val processor =
    Executors.newSingleThreadExecutor { r ->
        Thread({
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
            r.run()
        }, "editor")
    }.asCoroutineDispatcher()

private data class Document(val pipeline: EditorPipeline, val id: String, val original: Uri, val initial: EditRecipe)

private fun open(
    ctx: Context,
    uris: List<Uri>,
    session: ImagingSession,
): Document {
    val (raw, other) =
        uris.partition { uri ->
            val type = ctx.contentResolver.getType(uri).orEmpty()
            type.contains("dng", true) ||
                ctx.contentResolver.query(uri, arrayOf("_display_name"), null, null, null)?.use {
                    it.moveToFirst() && it.getString(0).endsWith(".dng", true)
                } == true
        }
    require(raw.size <= 8 && other.size <= 1 && (raw.size <= 1 || other.isEmpty())) {
        "Choose one photograph, a pair or up to eight RAW files"
    }
    val jpg = other.firstOrNull()
    val primary = jpg ?: raw.first()
    val mode =
        when {
            raw.isEmpty() -> SourceMode.JPG_ONLY
            jpg == null -> SourceMode.DNG_PURE
            else -> SourceMode.DNG_JPG_FUSED
        }
    val source = EditorSource(raw, jpg, caption(ctx, primary, raw.isNotEmpty()))
    return Document(
        EditorPipeline(ctx, session, source),
        uris.joinToString("-") {
            ctx.digest(it)
        },
        primary,
        EditRecipe(mode),
    )
}

@Composable
private fun ColumnScope.Workspace(
    uris: List<Uri>,
    session: ImagingSession,
) {
    val ctx = LocalContext.current
    var message by remember { mutableStateOf("Opening…") }
    val doc by produceState<Document?>(null, uris) {
        val result = withContext(processor) { runCatching { open(ctx, uris, session) } }
        value = result.getOrNull()
        message = result.exceptionOrNull()?.message.orEmpty()
    }
    val d = doc
    if (d == null) {
        Text(message, color = FrmlnColors.TextPrimary)
        return
    }
    val prefs = remember { ctx.getSharedPreferences("recipes", 0) }
    val history =
        remember { History(runCatching { EditRecipe.parse(prefs.getString(d.id, null)!!) }.getOrDefault(d.initial)) }
    var recipe by remember { mutableStateOf(history.value) }
    var draft by remember { mutableStateOf(recipe) }
    var before by remember { mutableStateOf(false) }
    var loupe by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var cube by remember { mutableStateOf<Cube?>(null) }
    val scope = rememberCoroutineScope()

    fun set(r: EditRecipe) {
        recipe = r
        draft = r
        prefs.edit().putString(d.id, r.json()).apply()
    }

    fun apply(r: EditRecipe) = set(history.change(r))
    val importer =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                scope.launch {
                    cube =
                        withContext(processor) {
                            runCatching {
                                ctx.contentResolver.openInputStream(uri)!!.use {
                                    CubeLutParser.parse(it.readBytes(), "Imported")
                                }
                            }.getOrNull()
                        }
                    if (cube != null)apply(recipe.copy(look = "Imported")) else message = "Cannot read LUT"
                }
            }
        }
    val current =
        if (before) {
            d.initial
        } else if (loupe) {
            recipe
        } else {
            draft
        }
    var picture by remember { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(current, cube, loupe) {
        if (!before)delay(90)
        message = "Rendering…"
        val result = withContext(processor) { runCatching { d.pipeline.render(current, loupe, cube) } }
        result.getOrNull()?.let { picture = it }
        message =
            if (result.isFailure) "Preview failed · " + result.exceptionOrNull()?.message.orEmpty().take(50) else ""
    }

    fun save(replace: Boolean) {
        if (busy)return
        busy = true
        val chosen = recipe
        scope.launch {
            val outcome =
                withContext(processor) {
                    runCatching {
                        val bitmap = d.pipeline.render(chosen, true, cube)
                        try {
                            ctx.saveEdit(bitmap, d.original, replace, "FRMLN Editor " + BuildConfig.VERSION_NAME)
                        } finally {
                            bitmap.recycle()
                        }
                    }
                }
            message =
                if (outcome.isSuccess) {
                    "Saved to Pictures/FRMLN"
                } else {
                    "Export failed · " + outcome.exceptionOrNull()?.message.orEmpty().take(50)
                }
            busy = false
        }
    }
    Box(
        Modifier.weight(1f).fillMaxWidth().clip(tile).background(FrmlnColors.DeepBlack).pointerInput(Unit) {
            detectTapGestures(onPress = {
                before = true
                try {
                    tryAwaitRelease()
                } finally {
                    before = false
                }
            })
        },
    ) {
        picture?.let {
            Image(
                it.asImageBitmap(),
                "Hold for original",
                Modifier.fillMaxSize(),
                contentScale = if (loupe)ContentScale.None else ContentScale.Fit,
            )
        }
    }
    Text(
        if (busy) {
            "Exporting…"
        } else if (before) {
            "ORIGINAL"
        } else {
            message.ifBlank { "Hold for original" }
        },
        color = FrmlnColors.TextSecondary,
        style = FrmlnTextStyles.MicroLabel,
    )
    val canReplace = remember(d.original) { ctx.editable(d.original) }
    var saving by remember { mutableStateOf(false) }
    if (saving) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { saving = false },
            containerColor = FrmlnColors.ModuleSurface,
            title = { Text("Save edit") },
            text = {
                Text(
                    if (canReplace) {
                        "Override replaces this edited JPEG."
                    } else {
                        "The original stays unchanged."
                    },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    saving = false
                    save(false)
                }) { Text("Save a copy") }
            },
            dismissButton = {
                if (canReplace) {
                    TextButton(onClick = {
                        saving = false
                        save(true)
                    }) { Text("Override") }
                } else {
                    TextButton(onClick = { saving = false }) { Text("Cancel") }
                }
            },
        )
    }
    val tools = listOf("Source", "Light", "Color", "Detail", "Crop", "Look", "Upscale", "Frame")
    var tab by remember { mutableStateOf("Light") }
    Column(Modifier.padding(vertical = gap), verticalArrangement = Arrangement.spacedBy(gap)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
            DeckKey("Undo", Modifier.weight(1f)) { set(history.undo()) }
            DeckKey("Redo", Modifier.weight(1f)) { set(history.redo()) }
            DeckKey("Reset", Modifier.weight(1f)) { apply(d.initial) }
            DeckKey(if (loupe) "Fit" else "1:1", Modifier.weight(1f), loupe) { loupe = !loupe }
            DeckKey("Save", Modifier.weight(1f), true, !busy && picture != null) { saving = true }
        }
        tools.chunked(4).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                row.forEach { tool ->
                    DeckKey(tool, Modifier.weight(1f), tool == tab) { tab = tool }
                }
            }
        }
    }
    val scroll = key(tab) { rememberScrollState() }
    Column(Modifier.weight(.8f).verticalScroll(scroll), verticalArrangement = Arrangement.spacedBy(gap)) {
        when (tab) {
            "Source" -> {
                val modes =
                    if (d.initial.mode == SourceMode.DNG_JPG_FUSED) {
                        SourceMode.entries.toList()
                    } else {
                        listOf(
                            d.initial.mode,
                        )
                    }
                Options(
                    modes.map {
                        it.name.replace('_', ' ')
                    },
                    recipe.mode.name.replace('_', ' '),
                ) { apply(recipe.copy(mode = SourceMode.valueOf(it.replace(' ', '_')))) }
            }
            "Crop" -> {
                Options(
                    listOf("Free", "4:3", "7:6", "1:1", "3:2", "16:9", "2:1"),
                    recipe.ratio,
                ) { apply(recipe.copy(ratio = it)) }
                TextButton(onClick = { apply(recipe.copy(turns = (recipe.turns + 1) % 4)) }) { Text("Rotate 90°") }
            }
            "Look" -> {
                Options(
                    listOf("None", "NEUT", "CHRM", "MONO") + if (cube != null)listOf("Imported") else emptyList(),
                    recipe.look,
                ) {
                    apply(recipe.copy(look = it))
                }
                TextButton(onClick = { importer.launch(arrayOf("*/*")) }) { Text("Import .cube") }
            }
            "Upscale" ->
                Options(listOf("1.0", "1.5", "2.0"), recipe.factor.toString()) {
                    apply(recipe.copy(factor = it.toFloat()))
                }
            "Frame" -> {
                Options(
                    listOf("Off", "On"),
                    if (recipe.branded)"On" else "Off",
                ) { apply(recipe.copy(branded = it == "On")) }
                if (recipe.branded)Studio(recipe.branding) { apply(recipe.copy(branding = it)) }
            }
        }
        val sliders =
            when (tab) {
                "Light" -> listOf("Exposure", "Contrast", "Highlights", "Shadows")
                "Color" -> listOf("Temperature", "Tint", "Saturation")
                "Detail" -> listOf("Sharpening", "Noise reduction", "Grain")
                "Source" -> if (recipe.mode == SourceMode.DNG_JPG_FUSED)listOf("Fusion") else emptyList()
                "Crop" -> listOf("Straighten", "Crop", "Pan X", "Pan Y")
                "Look" -> listOf("Look intensity")
                "Upscale" -> listOf("Upscale sharpness")
                else -> emptyList()
            }
        sliders.forEach { name ->
            val range =
                when (name) {
                    "Exposure" -> -3f..3f
                    "Straighten" -> -45f..45f
                    "Crop" -> 0f..85f
                    else -> if (tab in listOf("Light", "Color", "Crop"))-100f..100f else 0f..100f
                }
            Column(
                Modifier.fillMaxWidth().background(FrmlnColors.ModuleSurface, tile)
                    .border(FrmlnDimens.BevelStroke, FrmlnColors.ModuleBevel, tile)
                    .padding(start = 12.dp, top = 8.dp, end = 12.dp),
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(name.uppercase(), style = FrmlnTextStyles.MicroLabel, color = FrmlnColors.TextPrimary)
                    Text(
                        String.format(java.util.Locale.US, "%.1f", draft[name]),
                        style = FrmlnTextStyles.Telemetry,
                        color = orange,
                    )
                }
                Slider(draft[name], {
                    draft = draft.copy(values = draft.values + (name to it))
                }, valueRange = range, onValueChangeFinished = { apply(draft) })
            }
        }
    }
}

@Composable
private fun Options(
    items: List<String>,
    active: String,
    select: (String) -> Unit,
) {
    val compact = items.size <= 4 && items.all { it.length <= 12 }
    val layout = if (compact) Modifier.fillMaxWidth() else Modifier.horizontalScroll(rememberScrollState())
    Row(layout, horizontalArrangement = Arrangement.spacedBy(gap)) {
        items.forEach { item ->
            val cell = if (compact) Modifier.weight(1f) else Modifier.widthIn(min = 64.dp)
            DeckKey(item, cell, active == item) { select(item) }
        }
    }
}

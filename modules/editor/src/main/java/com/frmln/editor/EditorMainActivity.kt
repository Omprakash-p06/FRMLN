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
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.unit.dp
import com.frmln.camera.ui.Cube
import com.frmln.camera.ui.CubeLutParser
import com.frmln.camera.ui.UiAccentTheme
import com.frmln.camera.ui.theme.DeckKey
import com.frmln.camera.ui.theme.EXTRA_ACCENT
import com.frmln.camera.ui.theme.FrmlnColors
import com.frmln.camera.ui.theme.FrmlnMotion
import com.frmln.camera.ui.theme.FrmlnTextStyles
import com.frmln.camera.ui.theme.FrmlnTypography
import com.frmln.camera.ui.theme.VernierCell
import com.frmln.camera.ui.theme.instrumentCell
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

private val defaultTools = listOf("Source", "Light", "Color", "Detail", "Crop", "Look", "Upscale", "Frame")

internal fun swapTools(
    order: List<String>,
    from: Int,
    to: Int,
): List<String> =
    order.toMutableList().apply {
        if (from in indices && to in indices) {
            this[from] = order[to]
            this[to] = order[from]
        }
    }

@Composable
private fun ToolMatrix(
    selected: String,
    select: (String) -> Unit,
) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("deck", 0) }
    var order by remember {
        val saved = prefs.getString("order", null)?.split(",")
        mutableStateOf(saved?.takeIf { it.sorted() == defaultTools.sorted() } ?: defaultTools)
    }
    var origin by remember { mutableIntStateOf(-1) }
    var target by remember { mutableIntStateOf(-1) }
    val view = LocalView.current
    Column(
        Modifier.fillMaxWidth().pointerInput(order) {
            fun slot(pos: Offset): Int {
                val x = (pos.x * 4 / size.width).toInt().coerceIn(0, 3)
                val y = (pos.y * 2 / size.height).toInt().coerceIn(0, 1)
                return y * 4 + x
            }
            detectDragGesturesAfterLongPress(
                onDragStart = {
                    origin = slot(it)
                    target = origin
                    view.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                },
                onDragCancel = { origin = -1 },
                onDragEnd = {
                    order = swapTools(order, origin, target)
                    prefs.edit().putString("order", order.joinToString(",")).apply()
                    origin = -1
                },
            ) { change, _ ->
                change.consume()
                target = slot(change.position)
            }
        },
    ) {
        val displayed = if (origin < 0) order else swapTools(order, origin, target)
        displayed.chunked(4).forEach { row ->
            Row(Modifier.fillMaxWidth()) {
                row.forEach { tool ->
                    DeckKey(tool, Modifier.weight(1f), if (origin < 0) tool == selected else tool == order[origin]) {
                        select(tool)
                    }
                }
            }
        }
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
        val deck = getSharedPreferences("deck", 0)
        val requested = intent.getIntExtra(EXTRA_ACCENT, deck.getInt("accent", FrmlnColors.AccentOrange.toArgb()))
        val initialTheme =
            UiAccentTheme.entries.firstOrNull { it.colorArgb.toInt() == requested } ?: UiAccentTheme.ORANGE
        deck.edit().putInt("accent", initialTheme.colorArgb.toInt()).apply()
        setContent {
            var theme by remember { mutableStateOf(initialTheme) }
            val accent = Color(theme.colorArgb)
            MaterialTheme(
                typography = FrmlnTypography,
                colorScheme = darkColorScheme(primary = accent, background = FrmlnColors.DeepBlack),
            ) {
                var sources by remember { mutableStateOf(initial) }
                val picker =
                    rememberLauncherForActivityResult(
                        ActivityResultContracts.OpenMultipleDocuments(),
                    ) { if (it.isNotEmpty())sources = it }
                Column(
                    Modifier.fillMaxSize().background(
                        MaterialTheme.colorScheme.background,
                    ).statusBarsPadding().navigationBarsPadding(),
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        DeckKey("Back", Modifier.weight(1f)) { finish() }
                        DeckKey("FRMLN   /   EDITOR", Modifier.weight(2f), active = true) {
                            theme = UiAccentTheme.entries[(theme.ordinal + 1) % UiAccentTheme.entries.size]
                            deck.edit().putInt("accent", theme.colorArgb.toInt()).apply()
                        }
                        DeckKey("Open", Modifier.weight(1f)) { picker.launch(arrayOf("image/*")) }
                    }
                    if (sources.isEmpty()) {
                        Box(Modifier.weight(1f).fillMaxWidth().instrumentCell(), contentAlignment = Alignment.Center) {
                            Text("FRMLN", style = FrmlnTextStyles.Wordmark, color = FrmlnColors.TextPrimary)
                        }
                        Row(Modifier.fillMaxWidth()) {
                            DeckKey("Open photos", Modifier.weight(1f), true) { picker.launch(arrayOf("image/*")) }
                            DeckKey("Stack RAW burst", Modifier.weight(1f)) {
                                picker.launch(arrayOf("image/x-adobe-dng", "image/dng", "image/*"))
                            }
                        }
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
    var deckWeight by remember { mutableStateOf(.46f) }
    var resizing by remember { mutableStateOf(false) }
    val settled by animateFloatAsState(
        deckWeight,
        spring(FrmlnMotion.FRAMELINE_SPRING_DAMPING, FrmlnMotion.FRAMELINE_SPRING_STIFFNESS),
        label = "Deck height",
    )
    Box(
        Modifier.weight(1f).fillMaxWidth().instrumentCell().pointerInput(Unit) {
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
    Row(
        Modifier.fillMaxWidth().height(48.dp).instrumentCell().pointerInput(Unit) {
            detectVerticalDragGestures(
                onDragStart = { resizing = true },
                onDragCancel = { resizing = false },
                onDragEnd = {
                    resizing = false
                    deckWeight = listOf(.46f, .72f, 1.1f).minBy { kotlin.math.abs(it - deckWeight) }
                },
            ) { change, dy ->
                change.consume()
                deckWeight = (deckWeight - dy / 180.dp.toPx()).coerceIn(.36f, 1.35f)
            }
        }.padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            if (busy) {
                "Exporting…"
            } else if (before) {
                "ORIGINAL"
            } else {
                message.ifBlank { "Hold for original" }
            },
            color = FrmlnColors.TextSecondary,
            modifier = Modifier.weight(1f),
            style = FrmlnTextStyles.MicroLabel,
        )
        Text("\u2195  DECK", color = MaterialTheme.colorScheme.primary, style = FrmlnTextStyles.MicroLabel)
    }
    val canReplace = remember(d.original) { ctx.editable(d.original) }
    var saving by remember { mutableStateOf(false) }
    var tab by remember { mutableStateOf("Light") }
    androidx.activity.compose.BackHandler(enabled = saving) { saving = false }
    Row(Modifier.fillMaxWidth()) {
        if (saving) {
            DeckKey("Cancel", Modifier.weight(1f)) { saving = false }
            if (canReplace) {
                DeckKey("Override", Modifier.weight(1f)) {
                    saving = false
                    save(true)
                }
            }
            DeckKey("Save a copy", Modifier.weight(1f), true) {
                saving = false
                save(false)
            }
        } else {
            DeckKey("Undo", Modifier.weight(1f)) { set(history.undo()) }
            DeckKey("Redo", Modifier.weight(1f)) { set(history.redo()) }
            DeckKey("Reset", Modifier.weight(1f)) { apply(d.initial) }
            DeckKey(if (loupe) "Fit" else "1:1", Modifier.weight(1f), loupe) { loupe = !loupe }
            DeckKey("Save", Modifier.weight(1f), true, !busy && picture != null) { saving = true }
        }
    }
    ToolMatrix(tab) { tab = it }
    val scroll = key(tab) { rememberScrollState() }
    Column(Modifier.fillMaxWidth().weight(if (resizing) deckWeight else settled).verticalScroll(scroll)) {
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
                DeckKey(
                    "Rotate 90\u00b0",
                    Modifier.fillMaxWidth(),
                ) { apply(recipe.copy(turns = (recipe.turns + 1) % 4)) }
            }
            "Look" -> {
                Options(
                    listOf("None", "NEUT", "CHRM", "MONO") + if (cube != null)listOf("Imported") else emptyList(),
                    recipe.look,
                ) {
                    apply(recipe.copy(look = it))
                }
                DeckKey("Import .cube", Modifier.fillMaxWidth()) { importer.launch(arrayOf("*/*")) }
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
        sliders.chunked(2).forEach { row ->
            Row(Modifier.fillMaxWidth()) {
                row.forEach { name ->
                    val range =
                        when (name) {
                            "Exposure" -> -3f..3f
                            "Straighten" -> -45f..45f
                            "Crop" -> 0f..85f
                            else -> if (tab in listOf("Light", "Color", "Crop")) -100f..100f else 0f..100f
                        }
                    VernierCell(
                        label = name,
                        value = draft[name],
                        range = range,
                        step =
                            when (name) {
                                "Exposure" -> .1f
                                "Straighten" -> .5f
                                else -> 1f
                            },
                        default = d.initial[name],
                        onPreview = { draft = draft.copy(values = draft.values + (name to it)) },
                        onCommit = { apply(draft.copy(values = draft.values + (name to it))) },
                        modifier = Modifier.weight(1f),
                    )
                }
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
    val compact = items.size <= 4
    val layout = if (compact) Modifier.fillMaxWidth() else Modifier.horizontalScroll(rememberScrollState())
    Row(layout) {
        items.forEach { item ->
            val cell = if (compact) Modifier.weight(1f) else Modifier.widthIn(min = 64.dp)
            DeckKey(item, cell, active == item) { select(item) }
        }
    }
}

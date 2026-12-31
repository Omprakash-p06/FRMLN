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
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.frmln.camera.ui.Cube
import com.frmln.camera.ui.CubeLutParser
import com.frmln.camera.ui.UiAccentTheme
import com.frmln.camera.ui.theme.CellHeight
import com.frmln.camera.ui.theme.DeckKey
import com.frmln.camera.ui.theme.EXTRA_ACCENT
import com.frmln.camera.ui.theme.EmptyCell
import com.frmln.camera.ui.theme.FrmlnColors
import com.frmln.camera.ui.theme.FrmlnTextStyles
import com.frmln.camera.ui.theme.FrmlnTypography
import com.frmln.camera.ui.theme.GridRow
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
import kotlin.math.abs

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
            GridRow {
                row.forEach { tool ->
                    DeckKey(tool, active = if (origin < 0) tool == selected else tool == order[origin]) {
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
                    var saving by remember(sources) { mutableStateOf(false) }
                    GridRow {
                        DeckKey("Back") { finish() }
                        DeckKey("FRMLN", active = true) {
                            theme = UiAccentTheme.entries[(theme.ordinal + 1) % UiAccentTheme.entries.size]
                            deck.edit().putInt("accent", theme.colorArgb.toInt()).apply()
                        }
                        DeckKey("Open") { picker.launch(arrayOf("image/*")) }
                        if (sources.isEmpty()) {
                            DeckKey("Stack RAW") { picker.launch(arrayOf("image/*")) }
                        } else {
                            DeckKey("Save", active = true) { saving = !saving }
                        }
                    }
                    if (sources.isEmpty()) {
                        Box(Modifier.weight(1f).fillMaxWidth().instrumentCell(), contentAlignment = Alignment.Center) {
                            Text("FRMLN", style = FrmlnTextStyles.Wordmark, color = FrmlnColors.TextPrimary)
                        }
                    } else {
                        key(sources) { Workspace(sources, session, saving) { saving = false } }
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
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DEFAULT)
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
    saving: Boolean,
    closeSave: () -> Unit,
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
    var zoom by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    var box by remember { mutableStateOf(IntSize.Zero) }
    var full by remember { mutableStateOf(false) }
    var pendingActual by remember { mutableStateOf(false) }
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
        } else if (full) {
            recipe
        } else {
            draft
        }
    val scrubbing = !full && !before && draft != recipe
    var picture by remember { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(current, cube, full, before) {
        if (!before && !full) delay(if (scrubbing) 12 else 35)
        if (!scrubbing) message = "Rendering…"
        val wantFull = full && !before
        val edge = if (scrubbing) 640 else 1920
        val result =
            withContext(processor) {
                runCatching { d.pipeline.render(current, wantFull, cube, previewEdge = edge, skipUpscale = scrubbing) }
            }
        result.getOrNull()?.let { bitmap ->
            picture = bitmap
            if (wantFull && pendingActual) {
                zoom = oneToOneZoom(bitmap.width, bitmap.height, box)
                pan = Offset.Zero
                pendingActual = false
            }
        }
        if (result.isFailure && pendingActual) pendingActual = false
        message =
            if (result.isFailure) "Preview failed · " + result.exceptionOrNull()?.message.orEmpty().take(50) else ""
    }
    val atActual by remember(full, before, box, picture, zoom) {
        androidx.compose.runtime.derivedStateOf {
            full && !before && box.width > 0 && picture?.let { bmp ->
                abs(zoom - oneToOneZoom(bmp.width, bmp.height, box)) < ONE_TO_ONE_TOLERANCE
            } == true
        }
    }

    fun save(replace: Boolean) {
        if (busy)return
        busy = true
        val chosen = recipe
        scope.launch {
            val outcome =
                withContext(processor) {
                    runCatching {
                        val bitmap = d.pipeline.render(chosen, true, cube, export = true)
                        try {
                            val label = "${bitmap.width}×${bitmap.height}"
                            val version =
                                runCatching {
                                    ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName
                                }.getOrNull() ?: "1.0.0"
                            val software = "FRMLN Editor $version"
                            ctx.saveEdit(bitmap, d.original, replace, software) to label
                        } finally {
                            bitmap.recycle()
                        }
                    }
                }
            message =
                if (outcome.isSuccess) {
                    "Saved ${outcome.getOrThrow().second} to Pictures/FRMLN"
                } else {
                    "Export failed · " + outcome.exceptionOrNull()?.message.orEmpty().take(50)
                }
            busy = false
        }
    }
    var expanded by remember { mutableStateOf(false) }
    var tab by remember { mutableStateOf("Light") }
    val canReplace = remember(d.original) { ctx.editable(d.original) }
    androidx.activity.compose.BackHandler(enabled = saving || expanded) {
        if (saving) closeSave() else expanded = false
    }
    Box(
        Modifier.weight(1f).fillMaxWidth().instrumentCell().clipToBounds()
            .pointerInput(Unit) {
                detectVerticalDragGestures { change, dy ->
                    if (zoom <= 1f) {
                        change.consume()
                        if (abs(dy) > 1.dp.toPx()) expanded = dy > 0
                    }
                }
            }
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { expanded = !expanded },
                    onPress = {
                        try {
                            kotlinx.coroutines.withTimeoutOrNull(220L) { tryAwaitRelease() } ?: run {
                                before = true
                                tryAwaitRelease()
                            }
                        } finally {
                            before = false
                        }
                    },
                )
            }
            .onSizeChanged { box = it }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val multi = event.changes.count { it.pressed } > 1
                        val src = picture
                        if (src != null && box.width > 0 && box.height > 0 && (multi || zoom > 1f)) {
                            val factor = if (multi) event.calculateZoom() else 1f
                            val panChange = event.calculatePan()
                            if (factor != 1f || panChange != Offset.Zero) {
                                val next = (zoom * factor).coerceIn(1f, MAX_ZOOM)
                                val applied = next / zoom
                                val centre = Offset(box.width / 2f, box.height / 2f)
                                val around = event.calculateCentroid(useCurrent = false) - centre
                                val moved = around + panChange - (around - pan) * applied
                                zoom = next
                                pan = if (next <= 1f) Offset.Zero else clampPan(moved, src.width, src.height, box, next)
                                val wantFull = next > MIN_FULL_ZOOM
                                if (wantFull != full) {
                                    full = wantFull
                                    if (!wantFull) pendingActual = false
                                }
                                event.changes.forEach { if (it.positionChanged()) it.consume() }
                            }
                        }
                    } while (event.changes.any { it.pressed })
                }
            },
    ) {
        val imageBitmap = remember(picture) { picture?.asImageBitmap() }
        imageBitmap?.let { bmp ->
            Image(
                bmp,
                contentDescription = "Photo preview",
                modifier =
                    Modifier.fillMaxSize().graphicsLayer {
                        scaleX = if (before) 1f else zoom
                        scaleY = if (before) 1f else zoom
                        translationX = if (before) 0f else pan.x
                        translationY = if (before) 0f else pan.y
                    },
                contentScale = ContentScale.Fit,
            )
        }
        if (busy || before || full || message.isNotBlank()) {
            val dims = picture?.let { "${it.width}×${it.height}" }.orEmpty()
            Text(
                when {
                    busy -> "EXPORTING…"
                    before -> "ORIGINAL"
                    full && message.isNotBlank() -> "$message · x%.2f".format(zoom)
                    full && atActual && recipe.factor > 1f -> "1:1 PREVIEW · $dims"
                    full && atActual -> "1:1 · $dims"
                    full && recipe.factor > 1f -> "UPSCALE ${recipe.factor}x · $dims · x%.2f".format(zoom)
                    full -> "FULL $dims · x%.2f".format(zoom)
                    else -> message
                },
                modifier = Modifier.align(Alignment.BottomStart).background(FrmlnColors.DeepBlack).padding(6.dp),
                color = FrmlnColors.TextPrimary,
                style = FrmlnTextStyles.MicroLabel,
            )
        }
    }
    if (saving) {
        GridRow {
            DeckKey("Cancel") { closeSave() }
            DeckKey("JPG 98", enabled = false) {}
            DeckKey("Override", enabled = canReplace && !busy) {
                closeSave()
                save(true)
            }
            DeckKey("Save copy", active = true, enabled = !busy && picture != null) {
                closeSave()
                save(false)
            }
        }
    } else if (!expanded) {
        val scroll = key(tab) { rememberScrollState() }
        val cap = (LocalConfiguration.current.screenHeightDp.dp * .30f).coerceAtLeast(CellHeight)
        Column(Modifier.fillMaxWidth().heightIn(max = cap).verticalScroll(scroll)) {
            @Composable
            fun adjust(
                name: String,
                label: String = name,
            ) {
                val range =
                    when (name) {
                        "Exposure" -> -3f..3f
                        "Straighten" -> -45f..45f
                        "Crop" -> 0f..85f
                        else -> if (tab in listOf("Light", "Color", "Crop")) -100f..100f else 0f..100f
                    }
                VernierCell(
                    label = label,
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
                )
            }
            when (tab) {
                "Light" ->
                    GridRow {
                        adjust("Exposure", "EV")
                        adjust("Contrast")
                        adjust("Highlights", "High")
                        adjust("Shadows", "Low")
                    }
                "Color" ->
                    GridRow {
                        adjust("Temperature", "Temp")
                        adjust("Tint")
                        adjust("Saturation", "Sat")
                        adjust("Vibrance")
                    }
                "Detail" ->
                    GridRow {
                        adjust("Sharpening", "Sharp")
                        adjust("Noise reduction", "Denoise")
                        adjust("Color NR")
                        adjust("Grain")
                    }
                "Source" -> {
                    GridRow {
                        if (recipe.mode == SourceMode.DNG_JPG_FUSED) {
                            adjust("Fusion")
                        } else {
                            EmptyCell()
                        }
                        EmptyCell()
                        EmptyCell()
                        EmptyCell()
                    }
                    GridRow {
                        val paired = d.initial.mode == SourceMode.DNG_JPG_FUSED
                        SourceMode.entries.forEach { mode ->
                            val label =
                                when (mode) {
                                    SourceMode.DNG_JPG_FUSED -> "Fused"
                                    SourceMode.DNG_PURE -> "RAW"
                                    SourceMode.JPG_ONLY -> "JPG"
                                }
                            DeckKey(label, active = recipe.mode == mode, enabled = paired || mode == d.initial.mode) {
                                apply(recipe.copy(mode = mode))
                            }
                        }
                        EmptyCell()
                    }
                }
                "Crop" -> {
                    GridRow {
                        adjust("Straighten", "Angle")
                        adjust("Crop")
                        adjust("Pan X")
                        adjust("Pan Y")
                    }
                    listOf("Free", "4:3", "7:6", "1:1", "3:2", "16:9", "2:1", "Rotate").chunked(4).forEach { row ->
                        GridRow {
                            row.forEach { ratio ->
                                DeckKey(ratio, active = recipe.ratio == ratio) {
                                    if (ratio == "Rotate") {
                                        apply(recipe.copy(turns = (recipe.turns + 1) % 4))
                                    } else {
                                        apply(recipe.copy(ratio = ratio))
                                    }
                                }
                            }
                        }
                    }
                }
                "Look" -> {
                    GridRow {
                        adjust("Look intensity", "Mix")
                        EmptyCell()
                        EmptyCell()
                        EmptyCell()
                    }
                    GridRow {
                        listOf("None", "NEUT", "CHRM", "MONO").forEach { look ->
                            DeckKey(look, active = recipe.look == look) { apply(recipe.copy(look = look)) }
                        }
                    }
                    GridRow {
                        DeckKey("Import") { importer.launch(arrayOf("*/*")) }
                        DeckKey("Custom", active = recipe.look == "Imported", enabled = cube != null) {
                            apply(recipe.copy(look = "Imported"))
                        }
                        DeckKey("Clear LUT", enabled = cube != null) {
                            cube = null
                            if (recipe.look == "Imported") apply(recipe.copy(look = "None"))
                        }
                        EmptyCell()
                    }
                }
                "Upscale" -> {
                    GridRow {
                        adjust("Upscale sharpness", "Sharp")
                        EmptyCell()
                        EmptyCell()
                        EmptyCell()
                    }
                    GridRow {
                        listOf(1f, 1.5f, 2f).forEach { scale ->
                            DeckKey("${scale}x", active = recipe.factor == scale) { apply(recipe.copy(factor = scale)) }
                        }
                        EmptyCell()
                    }
                }
                "Frame" -> {
                    GridRow {
                        DeckKey("Off", active = !recipe.branded) { apply(recipe.copy(branded = false)) }
                        DeckKey("On", active = recipe.branded) { apply(recipe.copy(branded = true)) }
                        DeckKey("Reset mat") { apply(recipe.copy(branding = d.initial.branding)) }
                        DeckKey("Preview") { expanded = true }
                    }
                    if (recipe.branded) Studio(recipe.branding) { apply(recipe.copy(branding = it)) }
                }
            }
        }
        ToolMatrix(tab) { tab = it }
        GridRow {
            DeckKey("Undo") { set(history.undo()) }
            DeckKey("Redo") { set(history.redo()) }
            DeckKey(if (full || pendingActual) "Fit" else "1:1", active = atActual) {
                if (full || pendingActual) {
                    full = false
                    pendingActual = false
                    zoom = 1f
                    pan = Offset.Zero
                } else {
                    full = true
                    pendingActual = true
                }
            }
            DeckKey("Reset") { apply(d.initial) }
        }
    }
}

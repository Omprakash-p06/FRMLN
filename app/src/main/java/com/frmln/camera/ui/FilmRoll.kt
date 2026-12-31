@file:Suppress("MagicNumber", "LongMethod", "TooManyFunctions")

package com.frmln.camera.ui

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.MediaStore.Images.Media
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.exifinterface.media.ExifInterface
import com.frmln.camera.R
import com.frmln.camera.audio.MechanicalCue
import com.frmln.camera.camera.CombineProgress
import com.frmln.camera.camera.CombineResult
import com.frmln.camera.camera.PhotoCredentials
import com.frmln.camera.camera.RawJpgCombiner
import com.frmln.camera.gpu.DevelopmentOrchestrator
import com.frmln.camera.ui.theme.FrmlnColors
import com.frmln.camera.ui.theme.FrmlnDimens
import com.frmln.camera.ui.theme.FrmlnTextStyles
import com.frmln.camera.ui.theme.SansFamily
import com.frmln.camera.ui.theme.TABULAR_NUMERALS
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

private const val GRID_THUMB_EDGE = 540
private const val DETAIL_PREVIEW_EDGE = 2560
private const val FULL_RES_EDGE = 0

private val LOOK_NAMES = LookId.entries.map { it.name }.toSet()
private val signatureCache = ConcurrentHashMap<String, String>()
private val exifCache = ConcurrentHashMap<String, String>()

private enum class RollViewMode {
    JPG,
    RAW,
    MERGE,
}

private data class Frame(
    val stem: String,
    val jpg: Uri?,
    val dng: Uri?,
) {
    val files: List<Uri> get() = listOfNotNull(jpg, dng)
    val primaryUri: Uri get() = jpg ?: checkNotNull(dng)
    val hasBoth: Boolean get() = jpg != null && dng != null
    val format: String
        get() =
            when {
                hasBoth -> "RAW+JPG"
                dng != null -> "RAW"
                else -> "JPG"
            }
}

private fun Context.frames(): List<Frame> {
    val base = Media.EXTERNAL_CONTENT_URI
    val where =
        if (Build.VERSION.SDK_INT >= 29) {
            "relative_path IN ('DCIM/FRMLN/','Pictures/FRMLN/') AND is_pending=0 AND _display_name LIKE 'FRMLN%'"
        } else {
            "_display_name LIKE 'FRMLN%'"
        }
    val pairs = linkedMapOf<String, MutableMap<String, Uri>>()
    var key: Pair<Long, Long>? = null
    do {
        val last = key
        key = null
        val page = if (last == null) where else "$where AND (date_added < ? OR (date_added = ? AND _id < ?))"
        val args = last?.let { arrayOf(it.first.toString(), it.first.toString(), it.second.toString()) }
        val cols = arrayOf("_id", "_display_name", "date_added")
        contentResolver.query(base, cols, page, args, "date_added DESC, _id DESC")?.use { cursor ->
            key = readPage(cursor, pairs)
        }
    } while (key != null)
    return pairs.mapNotNull { (stem, rows) ->
        val jpg = rows["JPG"]
        val dng = rows["DNG"]
        if (jpg == null && dng == null) null else Frame(stem = stem, jpg = jpg, dng = dng)
    }
}

private val LocalDevelopment = staticCompositionLocalOf<DevelopmentOrchestrator> { error("Missing renderer") }

@Composable
internal fun FilmRoll(
    vm: CameraViewModel,
    count: Int,
    accent: Color = FrmlnColors.AccentOrange,
    modifier: Modifier = Modifier,
) {
    CompositionLocalProvider(LocalDevelopment provides vm.development) {
        RollContent({ vm.panel() }, { vm.playCue(MechanicalCue.DISCARD) }, count, accent, modifier)
    }
}

private suspend fun Context.loadFrames(): List<Frame>? {
    repeat(3) { attempt ->
        val frames = withContext(Dispatchers.IO) { runCatching { frames() }.getOrNull() }
        if (frames != null) return frames
        if (attempt < 2) delay(150)
    }
    return null
}

@Composable
private fun RollContent(
    closePanel: () -> Unit,
    discard: () -> Unit,
    count: Int,
    accent: Color = FrmlnColors.AccentOrange,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var revision by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf("") }
    val jobs by com.frmln.camera.queue.DevelopQueueCoordinator.entries.collectAsState()
    val photos by produceState(emptyList<Frame>(), revision, count, jobs) {
        val frames = context.loadFrames()
        if (frames != null) {
            error = ""
            value = frames
        } else if (value.isEmpty()) {
            error = "Cannot read roll"
        }
    }
    var selected by remember { mutableStateOf<Frame?>(null) }
    val close = { if (selected != null) selected = null else closePanel() }

    BackHandler(onBack = close)

    Column(
        modifier =
            modifier
                .fillMaxSize()
                .background(FrmlnColors.DeepBlack)
                .statusBarsPadding()
                .displayCutoutPadding()
                .navigationBarsPadding(),
    ) {
        if (selected == null) {
            QueueStrip(jobs)
            RollGridHeader(count = photos.size, accent = accent, onClose = close)
            HorizontalHairline()
            if (error.isNotBlank()) {
                Text(
                    text = error,
                    style = FrmlnTextStyles.Telemetry.copy(color = FrmlnColors.ErrorRed),
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            if (photos.isEmpty()) {
                RollEmptyState(modifier = Modifier.weight(1f).fillMaxWidth())
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(106.dp),
                    horizontalArrangement = Arrangement.spacedBy(FrmlnDimens.Gutter),
                    verticalArrangement = Arrangement.spacedBy(FrmlnDimens.Gutter),
                    contentPadding = PaddingValues(FrmlnDimens.ScreenHorizontalPadding),
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                ) {
                    items(photos, key = { it.stem }, contentType = { "roll_tile" }) { frame ->
                        RollTile(frame = frame, accent = accent) { selected = frame }
                    }
                }
            }
        } else if (photos.isNotEmpty()) {
            RollDetailView(
                photos = photos,
                initialFrame = selected ?: photos.first(),
                accent = accent,
                onBack = { selected = null },
                onDelete = { target ->
                    error =
                        runCatching {
                            withContext(Dispatchers.IO) {
                                check(target in context.frames())
                                target.files.forEach { check(context.contentResolver.delete(it, null, null) == 1) }
                            }
                            discard()
                        }.exceptionOrNull()?.let { "Could not delete all files" }.orEmpty()
                    selected = null
                    revision++
                },
            )
        }
    }
}

@Composable
private fun RollGridHeader(
    count: Int,
    accent: Color,
    onClose: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .background(FrmlnColors.DeepBlack)
                .padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(text = "FRMLN", style = FrmlnTextStyles.PillLabel.copy(color = accent, fontSize = 12.sp))
            Text(text = "/", style = FrmlnTextStyles.Telemetry.copy(color = FrmlnColors.TextMuted))
            Text(
                text = "ROLL",
                fontFamily = SansFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp,
                letterSpacing = 1.2.sp,
                color = FrmlnColors.TextPrimary,
            )
            Text(
                text = "$count",
                style =
                    FrmlnTextStyles.Telemetry.copy(
                        fontFeatureSettings = TABULAR_NUMERALS,
                        color = FrmlnColors.TextSecondary,
                    ),
            )
        }
        // Minimal professional rangefinder `>` chevron to return straight to live viewfinder
        Box(
            modifier =
                Modifier
                    .size(44.dp)
                    .clickable(onClick = onClose)
                    .semantics { contentDescription = "Return to camera" },
            contentAlignment = Alignment.Center,
        ) {
            ChevronIcon(pointingRight = true, color = FrmlnColors.TextPrimary, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
private fun ChevronIcon(
    pointingRight: Boolean,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val stroke = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Square, join = StrokeJoin.Miter)
        val path = Path()
        if (pointingRight) {
            path.moveTo(size.width * 0.34f, size.height * 0.22f)
            path.lineTo(size.width * 0.66f, size.height * 0.50f)
            path.lineTo(size.width * 0.34f, size.height * 0.78f)
        } else {
            path.moveTo(size.width * 0.54f, size.height * 0.22f)
            path.lineTo(size.width * 0.24f, size.height * 0.50f)
            path.lineTo(size.width * 0.54f, size.height * 0.78f)
            path.moveTo(size.width * 0.26f, size.height * 0.50f)
            path.lineTo(size.width * 0.80f, size.height * 0.50f)
        }
        drawPath(path, color = color, style = stroke)
    }
}

@Composable
private fun RollEmptyState(modifier: Modifier = Modifier) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FrmlnEmblem(modifier = Modifier.padding(bottom = 8.dp).size(44.dp))
            Text(
                text = "NO CAPTURES YET",
                style = FrmlnTextStyles.PillLabel.copy(color = FrmlnColors.TextPrimary),
            )
            Text(
                text = "Your RAW and graded photos will appear here.",
                style = FrmlnTextStyles.Telemetry.copy(color = FrmlnColors.TextSecondary),
            )
        }
    }
}

private data class CombineUiState(
    val result: CombineResult?,
    val progress: CombineProgress?,
    val error: String,
    val onReady: (CombineResult) -> Unit,
    val onRetry: () -> Unit,
)

@Composable
private fun rememberCombineUiState(
    frame: Frame,
    viewMode: RollViewMode,
): CombineUiState {
    val renderer = LocalDevelopment.current
    val context = LocalContext.current
    var result by remember(frame.stem) { mutableStateOf(RawJpgCombiner.cached(context, frame.stem)) }
    var progress by remember(frame.stem) { mutableStateOf<CombineProgress?>(null) }
    var error by remember(frame.stem) { mutableStateOf("") }
    var trigger by remember(frame.stem) { mutableIntStateOf(0) }

    LaunchedEffect(frame.stem, viewMode, trigger) {
        if (viewMode == RollViewMode.MERGE && result == null && frame.hasBoth) {
            error = ""
            progress = CombineProgress(0.04f, "VERIFYING C2PA SIGNATURES")
            val jpg = frame.jpg ?: return@LaunchedEffect
            val dng = frame.dng ?: return@LaunchedEffect
            runCatching {
                RawJpgCombiner.combine(context, frame.stem, jpg, dng, renderer) { p -> progress = p }
            }.onSuccess { combined ->
                result = combined
                progress = null
            }.onFailure { err ->
                error = err.message ?: "Could not combine JPG and RAW"
                progress = null
            }
        }
    }
    return CombineUiState(
        result = result,
        progress = progress,
        error = error,
        onReady = { result = it },
        onRetry = { trigger++ },
    )
}

private fun Frame.initialMode() = if (jpg != null) RollViewMode.JPG else RollViewMode.RAW

@Composable
private fun RollDetailView(
    photos: List<Frame>,
    initialFrame: Frame,
    accent: Color,
    onBack: () -> Unit,
    onDelete: suspend (Frame) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val startIndex = remember(initialFrame.stem, photos.size) { photos.indexOf(initialFrame).coerceAtLeast(0) }
    val pager = rememberPagerState(initialPage = startIndex) { photos.size }
    val frame = photos[pager.currentPage.coerceAtMost(photos.lastIndex)]
    var viewMode by remember(frame.stem) {
        mutableStateOf(frame.initialMode())
    }
    val combine = rememberCombineUiState(frame = frame, viewMode = viewMode)
    var framing by remember(frame.stem) { mutableStateOf(false) }
    var showShare by remember(frame.stem) { mutableStateOf(false) }
    var showDelete by remember(frame.stem) { mutableStateOf(false) }

    val exifLine by produceState(exifCache[frame.stem].orEmpty(), frame.stem) {
        if (value.isEmpty()) {
            value = withContext(Dispatchers.IO) { readExifSummary(context, frame) }
            exifCache[frame.stem] = value
        }
    }
    val sigKey = "${frame.stem}:${frame.files.size}"
    val sigStatus by produceState(signatureCache[sigKey] ?: "CHECKING", sigKey) {
        if (value == "CHECKING") {
            value = withContext(Dispatchers.IO) { verifySignatures(context, frame) }
            signatureCache[sigKey] = value
        }
    }
    val displayedSig =
        if (viewMode == RollViewMode.MERGE) combine.result?.signerBadge ?: sigStatus else sigStatus
    val sourceTag =
        when (viewMode) {
            RollViewMode.JPG -> "GRADED JPG"
            RollViewMode.RAW -> "16-BIT DNG"
            RollViewMode.MERGE -> if (combine.result != null) "COMBINED JPG+RAW" else "COMBINING..."
        }

    Column(modifier = Modifier.fillMaxSize()) {
        DetailTopBar(
            index = pager.currentPage + 1,
            total = photos.size,
            hasBoth = frame.hasBoth,
            viewMode = viewMode,
            sigStatus = displayedSig,
            accent = accent,
            onSelectMode = { mode -> if (frame.hasBoth) viewMode = mode },
            onBack = onBack,
        )
        HorizontalHairline()
        HorizontalPager(
            state = pager,
            beyondViewportPageCount = 0,
            modifier = Modifier.weight(1f).fillMaxWidth().clipToBounds(),
        ) { index ->
            RollDetailPage(
                pageFrame = photos[index],
                isCurrent = index == pager.currentPage,
                viewMode = viewMode,
                combineResult = combine.result,
                combineProgress = combine.progress,
                combineError = combine.error,
                accent = accent,
                onRetry = combine.onRetry,
            )
        }
        HorizontalHairline()
        DetailBottomBar(
            exifLine = exifLine.ifEmpty { frame.format },
            sourceTag = sourceTag,
            accent = accent,
            actions =
                DetailActions(
                    share = { showShare = true },
                    edit = { launchEditor(context, frame) },
                    frame = frameAction(viewMode, combine.result) { framing = true },
                    delete = { showDelete = true },
                ),
        )
    }

    if (framing) {
        FrameSource(frame, viewMode, combine.result, accent) { framing = false }
    }
    if (showShare) {
        ShareSheetDialog(
            frame = frame,
            cachedCombined = combine.result,
            accent = accent,
            onCombinedReady = combine.onReady,
            onDismiss = { showShare = false },
        )
    }
    if (showDelete) {
        DeleteConfirmDialog(
            format = frame.format,
            onConfirm = {
                showDelete = false
                scope.launch { onDelete(frame) }
            },
            onDismiss = { showDelete = false },
        )
    }
}

@Composable
@Suppress("LongParameterList")
private fun RollDetailPage(
    pageFrame: Frame,
    isCurrent: Boolean,
    viewMode: RollViewMode,
    combineResult: CombineResult?,
    combineProgress: CombineProgress?,
    combineError: String,
    accent: Color,
    onRetry: () -> Unit,
) {
    val activeMode =
        when {
            isCurrent -> viewMode
            pageFrame.jpg != null -> RollViewMode.JPG
            else -> RollViewMode.RAW
        }
    if (isCurrent && activeMode == RollViewMode.MERGE) {
        val merged = combineResult
        if (merged != null) {
            Photo(
                uri = merged.uri,
                edge = DETAIL_PREVIEW_EDGE,
                allowFullResZoom = true,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Box(modifier = Modifier.fillMaxSize()) {
                Photo(
                    uri = pageFrame.primaryUri,
                    edge = DETAIL_PREVIEW_EDGE,
                    allowFullResZoom = false,
                    modifier = Modifier.fillMaxSize().graphicsLayer { alpha = 0.30f },
                )
                CombineProgressOverlay(
                    progress = combineProgress,
                    error = combineError,
                    accent = accent,
                    onRetry = onRetry,
                    modifier = Modifier.align(Alignment.Center),
                )
            }
        }
    } else {
        val uri =
            if (activeMode == RollViewMode.RAW) {
                pageFrame.dng ?: return
            } else {
                pageFrame.primaryUri
            }
        Photo(
            uri = uri,
            raw = activeMode == RollViewMode.RAW,
            edge = DETAIL_PREVIEW_EDGE,
            allowFullResZoom = true,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@Composable
private fun CombineProgressOverlay(
    progress: CombineProgress?,
    error: String,
    accent: Color,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(8.dp)
    val targetFraction = (progress?.fraction ?: 0f).coerceIn(0f, 1f)
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(horizontal = 28.dp)
                .clip(shape)
                .background(FrmlnColors.DeepBlack.copy(alpha = 0.92f))
                .border(FrmlnDimens.HairlineStroke, FrmlnColors.GridLine, shape)
                .padding(horizontal = 18.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "COMBINING JPG + 16-BIT RAW",
                style = FrmlnTextStyles.MicroLabel.copy(color = accent, fontSize = 10.sp),
            )
            if (error.isEmpty()) {
                Text(
                    text = "${(targetFraction * 100f).roundToInt()}%",
                    style =
                        FrmlnTextStyles.Telemetry.copy(
                            fontFeatureSettings = TABULAR_NUMERALS,
                            color = FrmlnColors.TextPrimary,
                        ),
                )
            }
        }
        CombineProgressBar(fraction = targetFraction, accent = accent)
        Text(
            text = error.ifEmpty { progress?.stage ?: "PREPARING PAIR..." },
            style =
                FrmlnTextStyles.Telemetry.copy(
                    color = if (error.isNotEmpty()) FrmlnColors.ErrorRed else FrmlnColors.TextSecondary,
                ),
        )
        if (error.isNotEmpty()) {
            Text(
                text = "RETRY MERGE",
                style = FrmlnTextStyles.PillLabel.copy(color = accent),
                modifier = Modifier.clickable(onClick = onRetry).padding(top = 4.dp),
            )
        }
    }
}

@Composable
private fun CombineProgressBar(
    fraction: Float,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    val animated =
        animateFloatAsState(
            targetValue = fraction.coerceIn(0f, 1f),
            animationSpec = tween(160),
            label = "merge",
        )
    Canvas(modifier = modifier.fillMaxWidth().height(4.dp)) {
        drawRect(color = FrmlnColors.GridLine, size = size)
        drawRect(
            color = accent,
            size = Size(width = size.width * animated.value, height = size.height),
        )
    }
}

@Composable
@Suppress("LongParameterList")
private fun DetailTopBar(
    index: Int,
    total: Int,
    hasBoth: Boolean,
    viewMode: RollViewMode,
    sigStatus: String,
    accent: Color,
    onSelectMode: (RollViewMode) -> Unit,
    onBack: () -> Unit,
) {
    val sigColor =
        when {
            sigStatus == "VERIFIED MERGE" || sigStatus.contains("SIGNED") -> FrmlnColors.AccentSignal
            sigStatus == "CHECKING" -> FrmlnColors.TextSecondary
            else -> FrmlnColors.AccentAmber
        }
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .background(FrmlnColors.DeepBlack)
                .padding(start = 6.dp, end = 12.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Box(
                modifier =
                    Modifier
                        .size(44.dp)
                        .clickable(onClick = onBack)
                        .semantics { contentDescription = "Back to roll" },
                contentAlignment = Alignment.Center,
            ) {
                ChevronIcon(pointingRight = false, color = FrmlnColors.TextPrimary, modifier = Modifier.size(20.dp))
            }
            Text(
                text = "$index / $total",
                style =
                    FrmlnTextStyles.Telemetry.copy(
                        fontFeatureSettings = TABULAR_NUMERALS,
                        color = FrmlnColors.TextSecondary,
                    ),
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (hasBoth) {
                Row(
                    modifier =
                        Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .border(FrmlnDimens.HairlineStroke, FrmlnColors.GridLine, RoundedCornerShape(4.dp)),
                ) {
                    SourcePillSegment(
                        label = "JPG",
                        selected = viewMode == RollViewMode.JPG,
                        accent = accent,
                        onClick = { onSelectMode(RollViewMode.JPG) },
                    )
                    SourcePillSegment(
                        label = "RAW",
                        selected = viewMode == RollViewMode.RAW,
                        accent = accent,
                        onClick = { onSelectMode(RollViewMode.RAW) },
                    )
                    SourcePillSegment(
                        label = "MERGE",
                        selected = viewMode == RollViewMode.MERGE,
                        accent = accent,
                        onClick = { onSelectMode(RollViewMode.MERGE) },
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Box(modifier = Modifier.size(6.dp).clip(CircleShape).background(sigColor))
                Text(
                    text = sigStatus,
                    style = FrmlnTextStyles.MicroLabel.copy(fontSize = 9.sp, color = sigColor),
                )
            }
        }
    }
}

@Composable
private fun SourcePillSegment(
    label: String,
    selected: Boolean,
    accent: Color,
    onClick: () -> Unit,
) {
    Text(
        text = label,
        style =
            FrmlnTextStyles.MicroLabel.copy(
                fontSize = 9.sp,
                color = if (selected) FrmlnColors.DeepBlack else FrmlnColors.TextSecondary,
            ),
        modifier =
            Modifier
                .background(if (selected) accent else FrmlnColors.DeepBlack)
                .clickable(onClick = onClick)
                .padding(horizontal = 7.dp, vertical = 5.dp),
    )
}

private data class DetailActions(
    val edit: () -> Unit,
    val share: () -> Unit,
    val frame: (() -> Unit)?,
    val delete: () -> Unit,
)

private fun frameAction(
    mode: RollViewMode,
    result: CombineResult?,
    open: () -> Unit,
): (() -> Unit)? = if (mode == RollViewMode.MERGE && result == null) null else open

@Composable
private fun FrameSource(
    frame: Frame,
    mode: RollViewMode,
    result: CombineResult?,
    accent: Color,
    close: () -> Unit,
) {
    val source =
        when (mode) {
            RollViewMode.RAW -> frame.dng
            RollViewMode.JPG -> frame.jpg
            RollViewMode.MERGE -> result?.uri
        }
    source?.let { FrameStudio(it, mode == RollViewMode.RAW, LocalDevelopment.current, accent, close) }
}

@Composable
private fun RollAction(
    title: String,
    tint: Color,
    action: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(FrmlnDimens.ModuleCornerRadius)
    Box(
        modifier
            .height(FrmlnDimens.MinTouchTarget)
            .clip(shape)
            .background(FrmlnColors.ModuleSurface)
            .border(FrmlnDimens.BevelStroke, FrmlnColors.ModuleBevel, shape)
            .clickable(enabled = action != null) { action?.invoke() },
        contentAlignment = Alignment.Center,
    ) {
        Text(title, style = FrmlnTextStyles.PillLabel, color = if (action == null) FrmlnColors.TextMuted else tint)
    }
}

@Composable
private fun DetailBottomBar(
    exifLine: String,
    sourceTag: String,
    accent: Color,
    actions: DetailActions,
) {
    Column(
        modifier = Modifier.fillMaxWidth().background(FrmlnColors.DeepBlack),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = exifLine,
                style =
                    FrmlnTextStyles.Telemetry.copy(
                        fontFeatureSettings = TABULAR_NUMERALS,
                        color = FrmlnColors.TextSecondary,
                    ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = sourceTag,
                style = FrmlnTextStyles.MicroLabel.copy(fontSize = 9.sp, color = accent),
                modifier = Modifier.padding(start = 10.dp),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(FrmlnDimens.ScreenHorizontalPadding),
            horizontalArrangement = Arrangement.spacedBy(FrmlnDimens.Gutter),
        ) {
            RollAction("EDIT", accent, actions.edit, Modifier.weight(1f))
            RollAction("FRAME", accent, actions.frame, Modifier.weight(1f))
            RollAction("SHARE", FrmlnColors.TextPrimary, actions.share, Modifier.weight(1f))
            RollAction("DELETE", FrmlnColors.TextSecondary, actions.delete, Modifier.weight(1f))
        }
    }
}

@Composable
private fun ShareSheetDialog(
    frame: Frame,
    cachedCombined: CombineResult?,
    accent: Color,
    onCombinedReady: (CombineResult) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var preparing by remember { mutableStateOf(false) }
    var mergeProgress by remember { mutableStateOf<CombineProgress?>(null) }
    var error by remember { mutableStateOf("") }
    val shape = RoundedCornerShape(10.dp)

    fun send(uris: List<Uri>) {
        context.startActivity(Intent.createChooser(OriginalShare.intent(context, uris), "Share originals"))
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .clip(shape)
                    .background(FrmlnColors.Chassis)
                    .border(FrmlnDimens.HairlineStroke, FrmlnColors.GridLine, shape),
        ) {
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .background(FrmlnColors.DeepBlack)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("SHARE ORIGINALS", style = FrmlnTextStyles.PillLabel.copy(color = accent, fontSize = 12.sp))
                Text(
                    text = "CLOSE",
                    style = FrmlnTextStyles.MicroLabel.copy(color = FrmlnColors.TextPrimary),
                    modifier = Modifier.clickable(onClick = onDismiss).padding(4.dp),
                )
            }
            if (frame.hasBoth) {
                CombineShareSection(
                    frame = frame,
                    cachedCombined = cachedCombined,
                    mergeProgress = mergeProgress,
                    accent = accent,
                    onProgress = { mergeProgress = it },
                    onReady = onCombinedReady,
                    onError = { error = it },
                    onSend = { send(listOf(it)) },
                )
            }
            frame.jpg?.let { uri ->
                Choice(label = "Full-resolution JPEG", trailing = "JPG", accent = accent) { send(listOf(uri)) }
            }
            frame.dng?.let { uri ->
                Choice(label = "Original 16-bit RAW (DNG)", trailing = "DNG", accent = accent) { send(listOf(uri)) }
            }
            if (frame.hasBoth) {
                Choice(label = "JPEG + RAW pair", trailing = "2 FILES", accent = accent) { send(frame.files) }
                Choice(
                    label = if (preparing) "Packing uncompressed ZIP..." else "Uncompressed ZIP archive",
                    trailing = "ZIP",
                    accent = accent,
                ) {
                    if (!preparing) {
                        scope.launch {
                            preparing = true
                            runCatching {
                                withContext(Dispatchers.IO) {
                                    OriginalShare.archive(context, frame.files, frame.stem)
                                }
                            }.onSuccess { send(listOf(it)) }.onFailure { error = "Could not package files" }
                            preparing = false
                        }
                    }
                }
            }
            HorizontalHairline()
            Text(
                text = error.ifEmpty { "Tip: Send as Document in WhatsApp/Telegram to preserve full quality & C2PA." },
                style = FrmlnTextStyles.Telemetry.copy(color = FrmlnColors.TextSecondary),
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            )
        }
    }
}

@Composable
@Suppress("LongParameterList")
private fun CombineShareSection(
    frame: Frame,
    cachedCombined: CombineResult?,
    mergeProgress: CombineProgress?,
    accent: Color,
    onProgress: (CombineProgress?) -> Unit,
    onReady: (CombineResult) -> Unit,
    onError: (String) -> Unit,
    onSend: (Uri) -> Unit,
) {
    val renderer = LocalDevelopment.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val label =
        when {
            mergeProgress != null -> "Combining JPG + RAW..."
            cachedCombined != null -> "Combined JPG + RAW master (Ready)"
            else -> "Combine JPG + RAW (Enhanced)"
        }
    Choice(label = label, trailing = "MERGE", accent = accent) {
        if (cachedCombined != null) {
            onSend(cachedCombined.uri)
        } else if (mergeProgress == null) {
            val jpg = frame.jpg ?: return@Choice
            val dng = frame.dng ?: return@Choice
            scope.launch {
                onError("")
                onProgress(CombineProgress(0.05f, "VERIFYING C2PA SIGNATURES"))
                runCatching {
                    RawJpgCombiner.combine(context, frame.stem, jpg, dng, renderer) { p -> onProgress(p) }
                }.onSuccess { result ->
                    onReady(result)
                    onProgress(null)
                    onSend(result.uri)
                }.onFailure {
                    onError("Could not combine JPG and RAW")
                    onProgress(null)
                }
            }
        }
    }
    mergeProgress?.let { progress ->
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            CombineProgressBar(fraction = progress.fraction, accent = accent)
            Text(
                text = "${progress.stage}  ·  ${(progress.fraction * 100f).roundToInt()}%",
                style = FrmlnTextStyles.MicroLabel.copy(fontSize = 9.sp, color = accent),
            )
        }
    }
}

@Composable
private fun DeleteConfirmDialog(
    format: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val shape = RoundedCornerShape(10.dp)
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp)
                    .clip(shape)
                    .background(FrmlnColors.Chassis)
                    .border(FrmlnDimens.HairlineStroke, FrmlnColors.GridLine, shape),
        ) {
            Text(
                text = "DELETE $format PERMANENTLY?",
                style = FrmlnTextStyles.PillLabel.copy(color = FrmlnColors.ErrorRed),
                modifier = Modifier.padding(16.dp),
            )
            Choice(label = "Delete files", accent = FrmlnColors.ErrorRed, action = onConfirm)
            Choice(label = "Cancel", accent = FrmlnColors.TextSecondary, action = onDismiss)
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun Photo(
    uri: Uri,
    edge: Int,
    allowFullResZoom: Boolean = false,
    raw: Boolean = false,
    modifier: Modifier = Modifier,
) = key(uri, raw) {
    var scale by remember { mutableStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    val requestedEdge = if (allowFullResZoom && (raw || scale > 1.45f)) FULL_RES_EDGE else edge
    val (image, failed) = previewImage(uri, requestedEdge, raw)
    val transform =
        rememberTransformableState { zoom, delta, _ ->
            scale = (scale * zoom).coerceIn(1f, 6f)
            pan = if (scale == 1f) Offset.Zero else pan + delta
        }
    val zoomable =
        if (!allowFullResZoom) {
            modifier
        } else {
            modifier
                .pointerInput(uri) {
                    detectTapGestures(onDoubleTap = {
                        scale = if (scale == 1f) 2.5f else 1f
                        pan = Offset.Zero
                    })
                }
                .transformable(transform, canPan = { scale > 1f })
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = pan.x
                    translationY = pan.y
                }
        }
    image?.let {
        Image(
            bitmap = it,
            contentDescription = "Capture",
            modifier = zoomable,
            contentScale = if (!allowFullResZoom) ContentScale.Crop else ContentScale.Fit,
        )
    } ?: Box(modifier.background(FrmlnColors.ModuleSurface), contentAlignment = Alignment.Center) {
        if (failed) {
            Text(stringResource(R.string.preview_unavailable), color = FrmlnColors.TextSecondary)
        } else if (allowFullResZoom) {
            androidx.compose.material3.CircularProgressIndicator(color = FrmlnColors.TextSecondary)
        }
    }
}

private fun readPage(
    cursor: android.database.Cursor,
    pairs: MutableMap<String, MutableMap<String, Uri>>,
): Pair<Long, Long>? {
    val base = Media.EXTERNAL_CONTENT_URI
    while (cursor.moveToNext()) {
        if (cursor.position == 120) {
            cursor.moveToPrevious()
            return cursor.getLong(2) to cursor.getLong(0)
        }
        val name = cursor.getString(1).orEmpty()
        val ext = name.substringAfterLast('.').uppercase()
        if (name.startsWith("FRMLN_") && ext in listOf("JPG", "DNG")) {
            pairs.getOrPut(name.substringBeforeLast('.')) { sortedMapOf() }
                .putIfAbsent(ext, ContentUris.withAppendedId(base, cursor.getLong(0)))
        }
    }
    return null
}

private fun readExifSummary(
    context: Context,
    frame: Frame,
): String =
    runCatching {
        context.contentResolver.openInputStream(frame.primaryUri)?.use { stream ->
            val tags = ExifInterface(stream)
            val desc = tags.getAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION)?.takeIf { it.isNotBlank() }
            val fNum = tags.getAttribute(ExifInterface.TAG_F_NUMBER)?.let { "f/$it" }
            val exp =
                tags.getAttribute(ExifInterface.TAG_EXPOSURE_TIME)?.toDoubleOrNull()?.let { sec ->
                    if (sec >= 1.0) "${sec.roundToInt()}s" else "1/${(1.0 / sec).roundToInt()}s"
                }
            val iso = tags.getAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY)?.let { "ISO $it" }
            listOfNotNull(desc, fNum, exp, iso).joinToString("  ·  ")
        }
    }.getOrNull().orEmpty()

private fun verifySignatures(
    context: Context,
    frame: Frame,
): String {
    val entries = listOfNotNull(frame.jpg?.let { "jpg" to it }, frame.dng?.let { "dng" to it })
    val validCount =
        entries.count { (ext, uri) ->
            runCatching {
                val file = File.createTempFile("c2pa_chk", ".$ext", context.cacheDir)
                try {
                    checkNotNull(context.contentResolver.openInputStream(uri)).use { src ->
                        file.outputStream().use { src.copyTo(it) }
                    }
                    PhotoCredentials.valid(file)
                } finally {
                    file.delete()
                }
            }.getOrDefault(false)
        }
    return when {
        validCount == entries.size && entries.isNotEmpty() -> "C2PA SIGNED"
        validCount > 0 -> "PARTIAL C2PA"
        else -> "UNVERIFIED"
    }
}

@Composable
private fun RollTile(
    frame: Frame,
    accent: Color,
    open: () -> Unit,
) {
    val shape = RoundedCornerShape(FrmlnDimens.ModuleCornerRadius)
    val look = frame.stem.substringAfterLast('_').takeIf { it in LOOK_NAMES }.orEmpty()
    Column(
        modifier =
            Modifier
                .aspectRatio(0.82f)
                .border(FrmlnDimens.BevelStroke, FrmlnColors.ModuleBevel, shape)
                .clip(shape)
                .background(FrmlnColors.ModuleSurface)
                .clickable(onClick = open),
    ) {
        Photo(
            uri = frame.primaryUri,
            raw = frame.jpg == null,
            edge = GRID_THUMB_EDGE,
            modifier = Modifier.fillMaxWidth().weight(1f),
        )
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = look,
                style = FrmlnTextStyles.MicroLabel.copy(fontSize = 9.sp, color = FrmlnColors.TextPrimary),
            )
            Text(
                text = if (frame.hasBoth) "RAW+" else frame.format,
                style = FrmlnTextStyles.MicroLabel.copy(fontSize = 9.sp, color = accent),
            )
        }
    }
}

@Composable
private fun previewImage(
    uri: Uri,
    requestedEdge: Int,
    raw: Boolean,
): Pair<ImageBitmap?, Boolean> {
    val context = LocalContext.current
    val renderer = LocalDevelopment.current
    val cached = remember { if (raw) null else ThumbnailCache.peek(uri, requestedEdge)?.asImageBitmap() }
    var failed by remember { mutableStateOf(false) }
    val image by produceState<ImageBitmap?>(cached, requestedEdge) {
        if (value == null || requestedEdge == FULL_RES_EDGE) {
            val bitmap =
                withContext(Dispatchers.IO) {
                    runCatching {
                        if (raw) {
                            renderer.preview(
                                uri,
                                requestedEdge,
                            )
                        } else {
                            ThumbnailCache.read(context, uri, requestedEdge)
                        }
                    }.onFailure { android.util.Log.w("FRMLN", "Preview failed", it) }.getOrNull()
                }
            if (bitmap != null) value = bitmap.asImageBitmap() else failed = true
        }
    }
    return image to failed
}

internal fun editorIntent(
    primary: Uri,
    files: List<Uri>,
): android.content.Intent =
    android.content.Intent("com.frmln.editor.action.EDIT_PHOTO").apply {
        setClassName("com.frmln.editor", "com.frmln.editor.EditorMainActivity")
        data = primary
        clipData =
            android.content.ClipData.newRawUri("Source", primary).apply {
                files.filter { it != primary }.forEach { addItem(android.content.ClipData.Item(it)) }
            }
        addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

private fun launchEditor(
    context: Context,
    frame: Frame,
) {
    val intent = editorIntent(frame.primaryUri, frame.files)
    try {
        context.startActivity(intent)
    } catch (_: android.content.ActivityNotFoundException) {
        android.app.AlertDialog.Builder(context, android.R.style.Theme_Material_Dialog_Alert).setTitle("FRMLN Editor")
            .setMessage("Install the editor to adjust this photograph.")
            .setPositiveButton(
                "Download FRMLN Editor",
            ) { _, _ ->
                context.startActivity(
                    android.content.Intent(
                        android.content.Intent.ACTION_VIEW,
                        Uri.parse("https://github.com/Omprakash-p06/frmln/releases"),
                    ),
                )
            }
            .setNegativeButton("Cancel", null).show()
    }
}

@Composable
private fun QueueStrip(jobs: List<com.frmln.camera.queue.QueueEntry>) {
    val context = LocalContext.current
    androidx.compose.foundation.lazy.LazyRow {
        items(jobs.size, key = { jobs[it].dir.name }, contentType = { "develop" }) { i ->
            val item = jobs[i]
            val thumb by produceState<ImageBitmap?>(null, item.dir) {
                value =
                    withContext(Dispatchers.IO) {
                        val path = java.io.File(context.cacheDir, "queue_thumbs/" + item.dir.name + ".jpg")
                        android.graphics.BitmapFactory.decodeFile(path.path)?.asImageBitmap()
                    }
            }
            Column(
                Modifier.clickable(enabled = item.status != "DEVELOPING") {
                    com.frmln.camera.queue.DevelopQueueCoordinator.promoteJob(context, item)
                }.padding(8.dp),
            ) {
                thumb?.let { androidx.compose.foundation.Image(it, null, Modifier.height(68.dp)) }
                Text(
                    when (item.status) {
                        "FAILED" -> "FAILED · RETRY"
                        else -> item.status
                    },
                    color = FrmlnColors.AccentOrange,
                    style = FrmlnTextStyles.MicroLabel,
                )
            }
        }
    }
}

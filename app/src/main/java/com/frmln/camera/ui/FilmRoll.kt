@file:Suppress("MagicNumber", "LongMethod", "TooManyFunctions")

package com.frmln.camera.ui

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.MediaStore.Images.Media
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.exifinterface.media.ExifInterface
import com.frmln.camera.audio.MechanicalCue
import com.frmln.camera.camera.PhotoCredentials
import com.frmln.camera.ui.theme.FrmlnColors
import com.frmln.camera.ui.theme.FrmlnDimens
import com.frmln.camera.ui.theme.FrmlnTextStyles
import com.frmln.camera.ui.theme.SansFamily
import com.frmln.camera.ui.theme.TABULAR_NUMERALS
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

private const val GRID_THUMB_EDGE = 360
private const val DETAIL_PREVIEW_EDGE = 1600

private val LOOK_NAMES = LookId.entries.map { it.name }.toSet()
private val signatureCache = ConcurrentHashMap<String, String>()
private val exifCache = ConcurrentHashMap<String, String>()

private data class Frame(val stem: String, val files: List<Uri>, val format: String)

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
    return pairs.map { (stem, rows) -> Frame(stem, rows.values.reversed(), rows.keys.joinToString("+")) }
}

@Composable
internal fun FilmRoll(
    vm: CameraViewModel,
    count: Int,
    accent: Color = FrmlnColors.AccentOrange,
) {
    val context = LocalContext.current
    var revision by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf("") }
    val photos by produceState(emptyList<Frame>(), revision, count) {
        value =
            runCatching { withContext(Dispatchers.IO) { context.frames() } }
                .getOrElse {
                    error = "Cannot read roll"
                    emptyList()
                }
    }
    var selected by remember { mutableStateOf<Frame?>(null) }
    val close = { if (selected != null) selected = null else vm.panel() }

    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .background(FrmlnColors.DeepBlack)
                    .statusBarsPadding()
                    .navigationBarsPadding(),
        ) {
            if (selected == null) {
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
                        columns = GridCells.Fixed(3),
                        contentPadding = PaddingValues(3.dp),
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
                                vm.playCue(MechanicalCue.DISCARD)
                            }.exceptionOrNull()?.let { "Could not delete all files" }.orEmpty()
                        selected = null
                        revision++
                    },
                )
            }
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
            Modifier.fillMaxWidth().background(
                FrmlnColors.Chassis,
            ).padding(horizontal = 16.dp, vertical = 12.dp),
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
                fontSize = 15.sp,
                color = FrmlnColors.TextPrimary,
            )
            Text(
                text = "$count",
                style =
                    FrmlnTextStyles.Telemetry.copy(
                        fontFeatureSettings = TABULAR_NUMERALS,
                        color = FrmlnColors.TextSecondary,
                    ),
                modifier =
                    Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(FrmlnColors.ModuleSurface)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
        Text(
            text = "CAMERA",
            style = FrmlnTextStyles.MicroLabel.copy(color = FrmlnColors.TextPrimary),
            modifier =
                Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(FrmlnColors.ModuleSurface)
                    .border(FrmlnDimens.HairlineStroke, FrmlnColors.GridLine, RoundedCornerShape(4.dp))
                    .clickable(onClick = onClose)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
        )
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

    Column(modifier = Modifier.fillMaxSize()) {
        DetailTopBar(
            index = pager.currentPage + 1,
            total = photos.size,
            sigStatus = sigStatus,
            accent = accent,
            onBack = onBack,
        )
        HorizontalHairline()
        HorizontalPager(
            state = pager,
            beyondViewportPageCount = 1,
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) { index ->
            Photo(
                uri = photos[index].files.first(),
                edge = DETAIL_PREVIEW_EDGE,
                modifier = Modifier.fillMaxSize(),
            )
        }
        HorizontalHairline()
        DetailBottomBar(
            exifLine = exifLine.ifEmpty { frame.format },
            accent = accent,
            onShare = { showShare = true },
            onDelete = { showDelete = true },
        )
    }

    if (showShare) {
        ShareSheetDialog(frame = frame, accent = accent, onDismiss = { showShare = false })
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
private fun DetailTopBar(
    index: Int,
    total: Int,
    sigStatus: String,
    accent: Color,
    onBack: () -> Unit,
) {
    val sigColor =
        when {
            sigStatus.contains("SIGNED") -> FrmlnColors.AccentSignal
            sigStatus == "CHECKING" -> FrmlnColors.TextSecondary
            else -> FrmlnColors.AccentAmber
        }
    Row(
        modifier =
            Modifier.fillMaxWidth().background(
                FrmlnColors.Chassis,
            ).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = "← ROLL",
            style = FrmlnTextStyles.MicroLabel.copy(color = FrmlnColors.TextPrimary),
            modifier =
                Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(FrmlnColors.ModuleSurface)
                    .border(FrmlnDimens.HairlineStroke, FrmlnColors.GridLine, RoundedCornerShape(4.dp))
                    .clickable(onClick = onBack)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
        )
        Text(
            text = "$index / $total",
            style =
                FrmlnTextStyles.Telemetry.copy(
                    fontFeatureSettings = TABULAR_NUMERALS,
                    color = FrmlnColors.TextSecondary,
                ),
        )
        Text(
            text = sigStatus,
            style = FrmlnTextStyles.MicroLabel.copy(fontSize = 9.sp, color = sigColor),
            modifier =
                Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(sigColor.copy(alpha = 0.12f))
                    .border(FrmlnDimens.HairlineStroke, accent.copy(alpha = 0.25f), RoundedCornerShape(4.dp))
                    .padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun DetailBottomBar(
    exifLine: String,
    accent: Color,
    onShare: () -> Unit,
    onDelete: () -> Unit,
) {
    Column(
        modifier =
            Modifier.fillMaxWidth().background(
                FrmlnColors.Chassis,
            ).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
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
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(
                modifier =
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(6.dp))
                        .background(accent)
                        .clickable(onClick = onShare)
                        .padding(vertical = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "SHARE ORIGINALS",
                    style = FrmlnTextStyles.PillLabel.copy(color = FrmlnColors.DeepBlack),
                )
            }
            Box(
                modifier =
                    Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(FrmlnColors.ModuleSurface)
                        .border(FrmlnDimens.HairlineStroke, FrmlnColors.GridLine, RoundedCornerShape(6.dp))
                        .clickable(onClick = onDelete)
                        .padding(horizontal = 18.dp, vertical = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "DELETE",
                    style = FrmlnTextStyles.PillLabel.copy(color = FrmlnColors.TextSecondary),
                )
            }
        }
    }
}

@Composable
private fun ShareSheetDialog(
    frame: Frame,
    accent: Color,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var preparing by remember { mutableStateOf(false) }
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
            frame.files.forEachIndexed { i, uri ->
                val isJpg = frame.format.split("+").reversed().getOrNull(i) == "JPG"
                Choice(
                    label = if (isJpg) "Full-resolution JPEG" else "Original 16-bit RAW (DNG)",
                    trailing = if (isJpg) "JPG" else "DNG",
                    accent = accent,
                ) { send(listOf(uri)) }
            }
            if (frame.files.size == 2) {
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
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val cached = remember(uri, edge) { ThumbnailCache.peek(uri, edge)?.asImageBitmap() }
    val image by produceState<ImageBitmap?>(cached, uri, edge) {
        if (value == null) {
            value =
                withContext(Dispatchers.IO) {
                    runCatching { ThumbnailCache.read(context, uri, edge).asImageBitmap() }.getOrNull()
                }
        }
    }
    var scale by remember(uri) { mutableStateOf(1f) }
    var pan by remember(uri) { mutableStateOf(Offset.Zero) }
    val transform =
        rememberTransformableState { zoom, delta, _ ->
            scale = (scale * zoom).coerceIn(1f, 6f)
            pan = if (scale == 1f) Offset.Zero else pan + delta
        }
    val zoomable =
        if (edge <= 512) {
            modifier
        } else {
            modifier
                .pointerInput(uri) {
                    detectTapGestures(onDoubleTap = {
                        scale = if (scale == 1f) 2.2f else 1f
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
            contentScale = if (edge <= 512) ContentScale.Crop else ContentScale.Fit,
        )
    } ?: Box(modifier.background(FrmlnColors.ModuleSurface))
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
        context.contentResolver.openInputStream(frame.files.first())?.use { stream ->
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
    val exts = frame.format.split("+").reversed()
    val validCount =
        frame.files.indices.count { i ->
            val ext = exts.getOrElse(i) { "jpg" }.lowercase()
            runCatching {
                val file = File.createTempFile("c2pa_chk", ".$ext", context.cacheDir)
                try {
                    checkNotNull(context.contentResolver.openInputStream(frame.files[i])).use { src ->
                        file.outputStream().use { src.copyTo(it) }
                    }
                    PhotoCredentials.valid(file)
                } finally {
                    file.delete()
                }
            }.getOrDefault(false)
        }
    return when {
        validCount == frame.files.size -> "C2PA SIGNED"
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
    val shape = RoundedCornerShape(4.dp)
    val look = frame.stem.substringAfterLast('_').takeIf { it in LOOK_NAMES }.orEmpty()
    Box(
        modifier =
            Modifier
                .padding(2.dp)
                .aspectRatio(0.82f)
                .clip(shape)
                .background(FrmlnColors.ModuleSurface)
                .clickable(onClick = open),
    ) {
        Photo(uri = frame.files.first(), edge = GRID_THUMB_EDGE, modifier = Modifier.fillMaxSize())
        Row(
            modifier =
                Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color.Transparent, FrmlnColors.DeepBlack.copy(alpha = 0.85f)),
                        ),
                    )
                    .padding(horizontal = 6.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = look,
                style = FrmlnTextStyles.MicroLabel.copy(fontSize = 9.sp, color = FrmlnColors.TextPrimary),
            )
            Text(
                text = if (frame.files.size == 2) "RAW+" else frame.format,
                style = FrmlnTextStyles.MicroLabel.copy(fontSize = 9.sp, color = accent),
            )
        }
    }
}

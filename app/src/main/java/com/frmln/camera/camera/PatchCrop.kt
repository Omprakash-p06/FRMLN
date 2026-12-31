package com.frmln.camera.camera
import java.io.File

// Commit the new root only once all nested directories are complete.
@Suppress("MagicNumber")
internal fun patchCrop(
    file: File,
    state: com.frmln.camera.ui.CameraUiState,
    metadata: CaptureMetadata,
    thumbnail: android.graphics.Bitmap?,
) {
    java.io.RandomAccessFile(file, "rw").use { io ->
        val head = io.block(0, 8)
        require(head.int == 0x002a4949)
        val root = Directory(io, head.int)
        root.identity(io, metadata, state.gps)
        val a = state.ratio.longSide
        val b = state.ratio.shortSide
        val child = root.value(330)?.let { Directory(io, it) }
        val raw = if (root.value(262) == 32803) root else requireNotNull(child)
        val bounds = requireNotNull(raw.data(50829))
        val region = crop(bounds.getInt(12) - bounds.getInt(4), bounds.getInt(8) - bounds.getInt(0), a, b)
        raw.field(50719, 4, 2, little(8).putInt(region.x).putInt(region.y).array())
        raw.field(50720, 4, 2, little(8).putInt(region.width).putInt(region.height).array())
        if (child != null) {
            val preview = if (raw === root) child else root
            if (thumbnail != null) preview.preview(io, thumbnail)
            root.number(330, child.append())
        }
        val ptr = root.append()
        io.seek(4)
        io.write(little(4).putInt(ptr).array())
    }
}

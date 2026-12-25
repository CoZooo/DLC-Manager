package com.cozooo.dlc_manager.ui.components

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toComposeImageBitmap
import org.jetbrains.skia.Image as SkiaImage

/**
 * Provides a platform-safe clipboard writer wired from Compose's ClipboardManager
 * (Nucleus Tao handles StringSelection natively without initializing AWT Toolkit).
 */
val LocalClipboardWriter = compositionLocalOf<(String) -> Unit> { {} }

fun decodeImageBitmap(bytes: ByteArray?): ImageBitmap? {
    if (bytes == null || bytes.isEmpty()) return null
    return runCatching {
        SkiaImage.makeFromEncoded(bytes).toComposeImageBitmap()
    }.getOrNull()
}

fun loadResourcePainter(resourcePath: String, filterQuality: FilterQuality = FilterQuality.Low): Painter? {
    val stream = object {}.javaClass.getResourceAsStream(resourcePath) ?: return null
    val bytes = runCatching { stream.use { it.readBytes() } }.getOrNull() ?: return null
    return decodeImageBitmap(bytes)?.let { BitmapPainter(it, filterQuality = filterQuality) }
}

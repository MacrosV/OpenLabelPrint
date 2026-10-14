/*
 * OpenLabelPrint
 * Copyright (C) 2026 macrosv
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package io.github.macrosv.openlabelprint

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.ParcelFileDescriptor
import io.github.macrosv.openlabelprint.core.ImageSource
import io.github.macrosv.openlabelprint.core.LabelImage
import io.github.macrosv.openlabelprint.driver.Monochrome

/** A decoded [Bitmap] as the print engine reads it, with its pixels copied out once. */
class BitmapLabelImage(bitmap: Bitmap) : LabelImage {
    override val width: Int = bitmap.width
    override val height: Int = bitmap.height
    private val pixels = IntArray(width * height).also {
        bitmap.getPixels(it, 0, width, 0, 0, width, height)
    }

    override fun luminanceAt(x: Int, y: Int): Int = Monochrome.luminanceOf(pixels[y * width + x])
}

/**
 * A client's PNG, arriving through the file descriptor it passed to `print`.
 *
 * It is read as a stream rather than with `decodeFileDescriptor` because
 * PROTOCOL.md tells clients to pass a pipe, which cannot seek. The bytes are
 * read in full first, with a ceiling, so that the picture's size can be
 * checked before Android allocates a bitmap for it: a 672-dot receipt is a
 * few hundred kilobytes, and a client must not be able to exhaust the
 * service's memory with one PNG.
 */
class PngImageSource(private val fd: ParcelFileDescriptor) : ImageSource {

    companion object {
        /** Far more than any label; a whole metre of 300-dpi receipt is about 2 MB as PNG. */
        private const val MAX_PNG_BYTES = 32 * 1024 * 1024

        /** About a 3.5-metre receipt at 672 dots wide; anything bigger is a mistake. */
        private const val MAX_PIXELS = 30_000_000L
    }

    private val stream = ParcelFileDescriptor.AutoCloseInputStream(fd)

    override fun read(): LabelImage? {
        val bytes = readCapped() ?: return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        if (bounds.outWidth.toLong() * bounds.outHeight > MAX_PIXELS) return null
        val options = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return null
        return try {
            BitmapLabelImage(bitmap)
        } finally {
            bitmap.recycle()
        }
    }

    private fun readCapped(): ByteArray? {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val n = stream.read(buffer)
            if (n < 0) return out.toByteArray()
            out.write(buffer, 0, n)
            if (out.size() > MAX_PNG_BYTES) return null
        }
    }

    override fun close() {
        stream.close()
    }
}

/** The app's own Test print label, already drawn. */
class BitmapImageSource(private val bitmap: Bitmap) : ImageSource {
    override fun read(): LabelImage = BitmapLabelImage(bitmap)

    override fun close() {
        bitmap.recycle()
    }
}

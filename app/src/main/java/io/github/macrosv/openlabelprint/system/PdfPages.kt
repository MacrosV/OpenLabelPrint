/*
 * OpenLabelPrint
 * Copyright (C) 2026 macrosv
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package io.github.macrosv.openlabelprint.system

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import io.github.macrosv.openlabelprint.BitmapLabelImage
import io.github.macrosv.openlabelprint.core.ImageSource
import io.github.macrosv.openlabelprint.core.LabelImage
import io.github.macrosv.openlabelprint.core.PageScaling
import io.github.macrosv.openlabelprint.core.PageSource
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * The PDF Android hands a print service, read one page at a time as labels
 * [printableWidthDots] wide (Sprint 124 decision 3, 2026-11-11).
 *
 * Everything here runs on the print engine's single worker, which suits
 * [PdfRenderer]: it is not thread-safe and allows one open page at a time.
 * The document is copied to a file in [cacheDir] before it is opened,
 * because [PdfRenderer] needs a seekable descriptor and nothing promises
 * that the print spooler's is one.
 */
class PdfPages(
    private val document: ParcelFileDescriptor,
    private val cacheDir: File,
    private val printableWidthDots: Int,
) : PageSource {

    private companion object {
        /** The same ceiling as a client's PNG: about 3.5 m of 672-dot label. */
        const val MAX_PIXELS = 30_000_000L
    }

    private var copy: File? = null
    private var renderer: PdfRenderer? = null

    @Synchronized
    @Throws(IOException::class)
    private fun renderer(): PdfRenderer {
        renderer?.let { return it }
        val file = File.createTempFile("system-print-", ".pdf", cacheDir)
        copy = file
        ParcelFileDescriptor.AutoCloseInputStream(document).use { input ->
            FileOutputStream(file).use { output -> input.copyTo(output) }
        }
        return PdfRenderer(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)).also { renderer = it }
    }

    override fun page(index: Int): ImageSource = object : ImageSource {
        override fun read(): LabelImage? = render(index)

        override fun close() = Unit
    }

    override fun pageCount(): Int = renderer().pageCount

    /**
     * Draws page [index] onto white at the printer's width. The renderer
     * stretches the page to fill the bitmap, and the bitmap keeps the page's
     * shape, so nothing is cropped or distorted.
     */
    private fun render(index: Int): LabelImage? {
        val pdf = renderer()
        if (index >= pdf.pageCount) return null
        val page = pdf.openPage(index)
        val bitmap = try {
            val dots = PageScaling.dotsFor(page.width, page.height, printableWidthDots)
            if (dots.width.toLong() * dots.height > MAX_PIXELS) return null
            Bitmap.createBitmap(dots.width, dots.height, Bitmap.Config.ARGB_8888).also {
                it.eraseColor(Color.WHITE)
                page.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
            }
        } finally {
            page.close()
        }
        return try {
            BitmapLabelImage(bitmap)
        } finally {
            bitmap.recycle()
        }
    }

    @Synchronized
    override fun close() {
        renderer?.close()
        renderer = null
        copy?.delete()
        copy = null
        // Already closed when the copy was made; this covers a job that
        // never reached its first page.
        try {
            document.close()
        } catch (_: IOException) {
            // Our end of the spooler's descriptor; nothing is left to lose.
        }
    }
}

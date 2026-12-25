package dev.compy.ui.files

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import dev.compy.ui.common.LocalHaptics
import dev.compy.ui.common.Motion

/** One page of a PDF drawn for the screen. */
class PdfPage(val index: Int, val bitmap: Bitmap)

/**
 * A PDF on the phone, open for as long as its file sheet is, drawn one page at a time. Android's
 * renderer can only do one thing at once, so every use of it takes turns, closing included.
 */
class PdfPages private constructor(private val descriptor: ParcelFileDescriptor, private val renderer: PdfRenderer) {
    val count: Int = renderer.pageCount
    private val lock = Mutex()
    @Volatile private var closed = false

    /**
     * Draws page [index] as wide as [widthPx], or narrower so it is no taller than [maxHeightPx].
     * Null once closed, or for a page too odd or too large to draw.
     */
    suspend fun render(index: Int, widthPx: Int, maxHeightPx: Int): PdfPage? = withContext(Dispatchers.Default) {
        lock.withLock {
            if (closed || index !in 0 until count) return@withLock null
            try {
                renderer.openPage(index).use { page ->
                    val (w, h) = pdfPageSize(page.width, page.height, widthPx, maxHeightPx) ?: return@withLock null
                    val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    // A page has no background of its own, and its text is usually black.
                    bitmap.eraseColor(AndroidColor.WHITE)
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    PdfPage(index, bitmap)
                }
            } catch (_: Exception) {
                null
            } catch (_: OutOfMemoryError) {
                null
            }
        }
    }

    /** Lets go of the file. Waits for a page being drawn, so it never closes under one. */
    suspend fun close() {
        lock.withLock {
            if (closed) return
            closed = true
            runCatching { renderer.close() }
            runCatching { descriptor.close() }
        }
    }

    companion object {
        /** Opens a PDF, or says in a few words why it can't be shown. */
        fun open(file: File): Result<PdfPages> {
            var descriptor: ParcelFileDescriptor? = null
            return try {
                descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                val renderer = PdfRenderer(descriptor)
                if (renderer.pageCount <= 0) {
                    renderer.close()
                    descriptor.close()
                    Result.failure(IllegalStateException("This PDF has no pages"))
                } else {
                    Result.success(PdfPages(descriptor, renderer))
                }
            } catch (_: SecurityException) {
                runCatching { descriptor?.close() }
                Result.failure(IllegalStateException("This PDF is locked with a password"))
            } catch (_: Exception) {
                runCatching { descriptor?.close() }
                Result.failure(IllegalStateException("Couldn't read this PDF"))
            }
        }
    }
}

/** The longest side a page is drawn at, whatever the screen. */
private const val PDF_MAX_SIDE = 2048

/**
 * The size in pixels to draw a page of [pageWidth] by [pageHeight] points at: [widthPx] wide, or
 * less so it is no taller than [maxHeightPx], and never past [PDF_MAX_SIDE]. Null for a page with
 * no size or a shape no screen can show, such as a strip a hundred times longer than it is wide.
 */
internal fun pdfPageSize(pageWidth: Int, pageHeight: Int, widthPx: Int, maxHeightPx: Int): Pair<Int, Int>? {
    if (pageWidth <= 0 || pageHeight <= 0 || widthPx <= 0 || maxHeightPx <= 0) return null
    val ratio = pageWidth.toDouble() / pageHeight
    if (ratio > 20 || ratio < 1.0 / 20) return null
    var w = minOf(widthPx, PDF_MAX_SIDE).toDouble()
    var h = w / ratio
    val tallest = minOf(maxHeightPx, PDF_MAX_SIDE).toDouble()
    if (h > tallest) {
        h = tallest
        w = h * ratio
    }
    return w.toInt().coerceAtLeast(1) to h.toInt().coerceAtLeast(1)
}

/** "Page 2 of 14". */
internal fun pageText(index: Int, count: Int) = "Page ${index + 1} of $count"

/**
 * A PDF in the file sheet: one page at a time, drawn at the sheet's width, with buttons and a
 * sideways swipe to turn the pages. Pages no longer shown give back their memory at once.
 */
@Composable
internal fun PdfPreview(pages: PdfPages, name: String) {
    val scheme = MaterialTheme.colorScheme
    val haptics = LocalHaptics.current
    var index by remember(pages) { mutableIntStateOf(0) }
    var shown by remember(pages) { mutableStateOf<PdfPage?>(null) }
    var failed by remember(pages) { mutableStateOf(false) }
    // Pages that were shown, kept until their slide out is over and then recycled.
    val retired = remember(pages) { ArrayList<PdfPage>() }
    fun turn(by: Int) {
        val next = (index + by).coerceIn(0, pages.count - 1)
        if (next == index) return
        haptics.tick()
        index = next
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val widthPx = constraints.maxWidth
        val maxHeightPx = with(LocalDensity.current) { PAGE_MAX_HEIGHT.roundToPx() }
        LaunchedEffect(pages, index, widthPx) {
            val page = pages.render(index, widthPx, maxHeightPx)
            failed = page == null
            if (page == null) return@LaunchedEffect
            shown?.let { retired += it }
            shown = page
        }
        LaunchedEffect(shown) {
            delay(RECYCLE_AFTER_MS)
            retired.forEach { it.bitmap.recycle() }
            retired.clear()
        }
        DisposableEffect(pages) {
            onDispose {
                retired.forEach { it.bitmap.recycle() }
                retired.clear()
                shown?.bitmap?.recycle()
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(scheme.surfaceContainerHigh)
                    .pointerInput(pages) {
                        var dragged = 0f
                        detectHorizontalDragGestures(
                            onDragStart = { dragged = 0f },
                            onDragEnd = {
                                if (dragged < -SWIPE_PX) turn(1) else if (dragged > SWIPE_PX) turn(-1)
                            },
                        ) { _, amount -> dragged += amount }
                    },
                contentAlignment = Alignment.Center,
            ) {
                val page = shown
                when {
                    page != null -> AnimatedContent(
                        targetState = page,
                        transitionSpec = {
                            val shift = if (targetState.index >= initialState.index) 1 else -1
                            (slideInHorizontally(Motion.spatialOffset()) { shift * it / 6 } + fadeIn(Motion.enter(Motion.BRISK))) togetherWith
                                (slideOutHorizontally(Motion.spatialOffset()) { -shift * it / 6 } + fadeOut(Motion.exit(Motion.QUICK)))
                        },
                        contentKey = { it.index },
                        label = "pdf page",
                    ) { p ->
                        val ratio = p.bitmap.width.toFloat() / p.bitmap.height.coerceAtLeast(1)
                        Image(
                            remember(p) { p.bitmap.asImageBitmap() },
                            "$name, ${pageText(p.index, pages.count).lowercase()}",
                            Modifier.heightIn(max = PAGE_MAX_HEIGHT).aspectRatio(ratio.coerceIn(0.05f, 20f)),
                            contentScale = ContentScale.Fit,
                        )
                    }
                    failed -> Column(Modifier.padding(vertical = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Rounded.ErrorOutline, null, Modifier.size(32.dp), tint = scheme.onSurfaceVariant)
                        Text(
                            "Couldn't draw this page",
                            Modifier.padding(top = 8.dp),
                            style = MaterialTheme.typography.bodyMedium,
                            color = scheme.onSurfaceVariant,
                        )
                    }
                    else -> Box(Modifier.height(200.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    }
                }
            }
            if (pages.count > 1) {
                Row(
                    Modifier.fillMaxWidth().padding(top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    FilledTonalIconButton(onClick = { turn(-1) }, enabled = index > 0) {
                        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, "Previous page")
                    }
                    Text(
                        pageText(index, pages.count),
                        Modifier.padding(horizontal = 16.dp),
                        style = MaterialTheme.typography.labelLarge,
                        color = scheme.onSurfaceVariant,
                    )
                    FilledTonalIconButton(onClick = { turn(1) }, enabled = index < pages.count - 1) {
                        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, "Next page")
                    }
                }
            }
        }
    }
}

private val PAGE_MAX_HEIGHT = 360.dp
private const val SWIPE_PX = 80f
private const val RECYCLE_AFTER_MS = 800L

package com.dolphinbot.bot

import android.content.Context
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.Display

/** يلتقط لقطات للشاشة عبر MediaProjection (بعد موافقة المستخدم). */
class ScreenCapturer(
    private val ctx: Context,
    private val projection: MediaProjection
) {
    private var reader: ImageReader? = null
    private var display: VirtualDisplay? = null
    private var width = 0
    private var height = 0
    private var last: Bitmap? = null
    private var released = false

    init {
        // أندرويد 14 يشترط تسجيل callback قبل إنشاء VirtualDisplay
        projection.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                release()
            }
        }, Handler(Looper.getMainLooper()))

        val (w, h, dpi) = realSize()
        width = w
        height = h
        val r = newReader(w, h)
        reader = r
        display = projection.createVirtualDisplay(
            "DolphinBotCapture", w, h, dpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            r.surface, null, null
        )
    }

    private fun newReader(w: Int, h: Int): ImageReader =
        ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)

    private fun realSize(): Triple<Int, Int, Int> {
        val dm = DisplayMetrics()
        val d = ctx.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        @Suppress("DEPRECATION")
        d.getRealMetrics(dm)
        return Triple(dm.widthPixels, dm.heightPixels, dm.densityDpi)
    }

    /** إذا تغيّر اتجاه الشاشة (طولي/عرضي) نعدّل حجم الالتقاط. */
    private fun ensureSize() {
        val (w, h, dpi) = realSize()
        if (w == width && h == height) return
        val old = reader
        val r = newReader(w, h)
        display?.resize(w, h, dpi)
        display?.surface = r.surface
        reader = r
        old?.close()
        width = w
        height = h
        last?.recycle()
        last = null
    }

    /** يرجع آخر لقطة للشاشة (نسخة جديدة كل مرة يقدر المستدعي يتصرف بها). */
    @Synchronized
    fun capture(): Bitmap? {
        if (released) return null
        ensureSize()
        // أول لقطة أو بعد تدوير الشاشة: ننتظر شوي لحد ما تجي لقطة
        var tries = 0
        while (true) {
            val img = reader?.acquireLatestImage()
            if (img != null) {
                val bmp = toBitmap(img)
                img.close()
                last?.recycle()
                last = bmp
            }
            if (last != null || tries >= 20) break
            tries++
            Thread.sleep(50)
        }
        return last?.copy(Bitmap.Config.ARGB_8888, false)
    }

    private fun toBitmap(img: Image): Bitmap {
        val plane = img.planes[0]
        val pixelStride = plane.pixelStride
        val rowPadding = plane.rowStride - pixelStride * img.width
        val full = Bitmap.createBitmap(
            img.width + rowPadding / pixelStride, img.height, Bitmap.Config.ARGB_8888
        )
        full.copyPixelsFromBuffer(plane.buffer)
        if (rowPadding == 0) return full
        val cropped = Bitmap.createBitmap(full, 0, 0, img.width, img.height)
        full.recycle()
        return cropped
    }

    @Synchronized
    fun release() {
        if (released) return
        released = true
        display?.release()
        display = null
        reader?.close()
        reader = null
        last?.recycle()
        last = null
        try {
            projection.stop()
        } catch (_: Exception) {
        }
    }
}

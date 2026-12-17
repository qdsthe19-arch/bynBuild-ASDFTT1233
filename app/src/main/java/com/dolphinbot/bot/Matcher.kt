package com.dolphinbot.bot

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.opencv.android.OpenCVLoader
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.Mat
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc

/** يبحث عن صورة قالب داخل لقطة الشاشة (OpenCV matchTemplate). */
object Matcher {

    // نصغّر الصور للنصف لتسريع البحث
    private const val SCALE = 0.5

    private var ready = false

    private class CachedTemplate(val modified: Long, val gray: Mat)

    private val cache = HashMap<String, CachedTemplate>()

    @Synchronized
    fun init(): Boolean {
        if (!ready) ready = OpenCVLoader.initLocal()
        return ready
    }

    @Synchronized
    fun forget(name: String) {
        cache.remove(name)?.gray?.release()
    }

    private fun toSmallGray(bmp: Bitmap): Mat {
        val rgba = Mat()
        Utils.bitmapToMat(bmp, rgba)
        val gray = Mat()
        Imgproc.cvtColor(rgba, gray, Imgproc.COLOR_RGBA2GRAY)
        rgba.release()
        val small = Mat()
        Imgproc.resize(gray, small, Size(), SCALE, SCALE, Imgproc.INTER_AREA)
        gray.release()
        return small
    }

    @Synchronized
    private fun template(ctx: Context, name: String): Mat? {
        val f = TemplateStore.file(ctx, name)
        if (!f.exists()) return null
        val cached = cache[name]
        if (cached != null && cached.modified == f.lastModified()) return cached.gray

        val bmp = BitmapFactory.decodeFile(f.absolutePath) ?: return null
        val gray = toSmallGray(bmp)
        bmp.recycle()
        cache.remove(name)?.gray?.release()
        cache[name] = CachedTemplate(f.lastModified(), gray)
        return gray
    }

    /** يرجع مركز القالب بإحداثيات الشاشة الحقيقية، أو null إذا ما لقاه. */
    @Synchronized
    fun find(ctx: Context, screen: Bitmap, name: String, threshold: Double): Pair<Int, Int>? {
        if (!init()) return null
        val tpl = template(ctx, name) ?: return null
        val scr = toSmallGray(screen)
        try {
            if (tpl.cols() > scr.cols() || tpl.rows() > scr.rows()) return null
            val result = Mat()
            try {
                Imgproc.matchTemplate(scr, tpl, result, Imgproc.TM_CCOEFF_NORMED)
                val mm = Core.minMaxLoc(result)
                if (mm.maxVal.isNaN() || mm.maxVal < threshold) return null
                val cx = ((mm.maxLoc.x + tpl.cols() / 2.0) / SCALE).toInt()
                val cy = ((mm.maxLoc.y + tpl.rows() / 2.0) / SCALE).toInt()
                return cx to cy
            } finally {
                result.release()
            }
        } finally {
            scr.release()
        }
    }
}

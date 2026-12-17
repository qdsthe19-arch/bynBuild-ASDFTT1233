package com.dolphinbot.bot

import android.content.Context
import android.graphics.Bitmap
import java.io.File

/** يخزّن صور القوالب (أزرار اللعبة اللي تقصها انت) والسكربت. */
object TemplateStore {

    const val DEFAULT_SCRIPT = """# مثال بسيط — عدّله حسب لعبتك
# 1) اقصّ زر من اللعبة بزر الكاميرا العائم، يتسمى tpl_1 مثلاً
# 2) غيّر اسمه من التطبيق إلى شي مفهوم مثل find_match
log بدأ السكربت
tapimg find_match 5000
wait 1000
log خلص
"""

    private fun templatesDir(ctx: Context): File =
        File(ctx.filesDir, "templates").apply { mkdirs() }

    private fun scriptFile(ctx: Context): File = File(ctx.filesDir, "script.txt")

    fun list(ctx: Context): List<String> =
        templatesDir(ctx).listFiles { f -> f.extension == "png" }
            ?.map { it.nameWithoutExtension }
            ?.sorted()
            ?: emptyList()

    fun file(ctx: Context, name: String): File = File(templatesDir(ctx), "$name.png")

    /** يحفظ الصورة باسم تلقائي tpl_N ويرجع الاسم. */
    fun save(ctx: Context, bmp: Bitmap): String {
        val existing = list(ctx).toSet()
        var n = 1
        while ("tpl_$n" in existing) n++
        val name = "tpl_$n"
        file(ctx, name).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return name
    }

    /** الأسماء: حروف إنجليزية وأرقام وشرطة سفلية فقط (حتى يشتغل بالسكربت). */
    fun sanitize(name: String): String =
        name.trim().replace(Regex("[^A-Za-z0-9_]"), "_").take(40)

    fun rename(ctx: Context, old: String, new: String): Boolean {
        val clean = sanitize(new)
        if (clean.isEmpty() || clean == old) return false
        val target = file(ctx, clean)
        if (target.exists()) return false
        val ok = file(ctx, old).renameTo(target)
        if (ok) Matcher.forget(old)
        return ok
    }

    fun delete(ctx: Context, name: String) {
        file(ctx, name).delete()
        Matcher.forget(name)
    }

    fun loadScript(ctx: Context): String {
        val f = scriptFile(ctx)
        return if (f.exists()) f.readText() else DEFAULT_SCRIPT
    }

    fun saveScript(ctx: Context, text: String) {
        scriptFile(ctx).writeText(text)
    }
}

package com.dolphinbot.bot

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private val bg = Color.parseColor("#0F172A")
    private val card = Color.parseColor("#1E293B")
    private val blue = Color.parseColor("#2563EB")
    private val green = Color.parseColor("#22C55E")
    private val red = Color.parseColor("#EF4444")
    private val gray = Color.parseColor("#475569")
    private val muted = Color.parseColor("#94A3B8")

    private lateinit var tvAccess: TextView
    private lateinit var tvOverlay: TextView
    private lateinit var tvRun: TextView
    private lateinit var etScript: EditText
    private lateinit var templatesBox: LinearLayout

    private val projectionLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
            val data = res.data
            if (res.resultCode == Activity.RESULT_OK && data != null) {
                BotService.start(this, res.resultCode, data)
                toast("تم تشغيل البوت — ارجع للعبة وستجد اللوحة العائمة")
                tvRun.postDelayed({ refreshStatus() }, 800)
            } else {
                toast("لازم توافق على التقاط الشاشة")
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
        refreshTemplates()
    }

    // ------------------------------------------------------------------ واجهة

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()

    private fun label(text: String, size: Float = 14f, color: Int = Color.WHITE, bold: Boolean = false) =
        TextView(this).apply {
            this.text = text
            textSize = size
            setTextColor(color)
            if (bold) typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(4), 0, dp(4))
        }

    private fun button(text: String, color: Int, onClick: () -> Unit) = Button(this).apply {
        this.text = text
        setTextColor(Color.WHITE)
        isAllCaps = false
        background = GradientDrawable().apply {
            cornerRadius = dp(12).toFloat()
            setColor(color)
        }
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(8) }
    }

    private fun section(vararg views: View) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(14), dp(12), dp(14), dp(14))
        background = GradientDrawable().apply {
            cornerRadius = dp(16).toFloat()
            setColor(card)
        }
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(12) }
        views.forEach { addView(it) }
    }

    private fun buildUi() {
        tvAccess = label("")
        tvOverlay = label("")
        tvRun = label("")

        val steps = section(
            label("1) الصلاحيات والتشغيل", 17f, bold = true),
            tvAccess, tvOverlay, tvRun,
            button("فتح إعدادات إمكانية الوصول", blue) {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            },
            button("السماح بالعرض فوق التطبيقات", blue) {
                startActivity(
                    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
                )
            },
            button("تشغيل البوت", green) { startBot() },
            button("إيقاف البوت", red) {
                BotService.stop(this)
                tvRun.postDelayed({ refreshStatus() }, 400)
            }
        )

        etScript = EditText(this).apply {
            setText(TemplateStore.loadScript(this@MainActivity))
            typeface = Typeface.MONOSPACE
            textSize = 13f
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#0B1220"))
            setPadding(dp(10), dp(10), dp(10), dp(10))
            minLines = 8
            gravity = Gravity.TOP or Gravity.START
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            textDirection = View.TEXT_DIRECTION_LTR
        }
        val scriptSection = section(
            label("2) السكربت", 17f, bold = true),
            etScript,
            button("حفظ وفحص السكربت", blue) { saveScript() },
            label(HELP, 12f, muted)
        )

        templatesBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val tplSection = section(
            label("3) القوالب (صور الأزرار)", 17f, bold = true),
            label("شغّل البوت، افتح اللعبة، واضغط زر 📷 بالعائم، ثم اسحب مستطيل حول الزر. بعدها غيّر اسمه من هنا.", 12f, muted),
            templatesBox
        )

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(24), dp(16), dp(32))
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            addView(label("🐬 DolphinBot", 24f, bold = true))
            addView(steps)
            addView(scriptSection)
            addView(tplSection)
        }
        setContentView(ScrollView(this).apply {
            setBackgroundColor(bg)
            isFillViewport = true
            addView(root)
        })
    }

    private fun refreshStatus() {
        val acc = BotAccessibilityService.instance != null
        val ov = Settings.canDrawOverlays(this)
        tvAccess.text = (if (acc) "✓ " else "✗ ") + "إمكانية الوصول"
        tvAccess.setTextColor(if (acc) green else red)
        tvOverlay.text = (if (ov) "✓ " else "✗ ") + "العرض فوق التطبيقات"
        tvOverlay.setTextColor(if (ov) green else red)
        tvRun.text = if (BotService.running) "● البوت يعمل" else "○ البوت متوقف"
        tvRun.setTextColor(if (BotService.running) green else muted)
    }

    private fun refreshTemplates() {
        templatesBox.removeAllViews()
        val names = TemplateStore.list(this)
        if (names.isEmpty()) {
            templatesBox.addView(label("ما في قوالب بعد", 13f, muted))
            return
        }
        names.forEach { name -> templatesBox.addView(templateRow(name)) }
    }

    private fun templateRow(name: String): View {
        val thumb = ImageView(this).apply {
            val opts = BitmapFactory.Options().apply { inSampleSize = 2 }
            setImageBitmap(BitmapFactory.decodeFile(TemplateStore.file(this@MainActivity, name).path, opts))
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = LinearLayout.LayoutParams(dp(72), dp(56))
        }
        val title = label(name, 14f).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                .apply { marginStart = dp(8) }
        }
        val rename = smallButton("اسم", blue) { askRename(name) }
        val del = smallButton("حذف", red) {
            TemplateStore.delete(this, name)
            refreshTemplates()
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(4))
            addView(thumb); addView(title); addView(rename); addView(del)
        }
    }

    private fun smallButton(text: String, color: Int, onClick: () -> Unit) = Button(this).apply {
        this.text = text
        setTextColor(Color.WHITE)
        isAllCaps = false
        textSize = 12f
        minWidth = 0
        minimumWidth = dp(56)
        background = GradientDrawable().apply {
            cornerRadius = dp(10).toFloat()
            setColor(color)
        }
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, dp(40)
        ).apply { marginStart = dp(6) }
    }

    private fun askRename(old: String) {
        val input = EditText(this).apply {
            setText(old)
            setSingleLine()
        }
        AlertDialog.Builder(this)
            .setTitle("اسم القالب (إنجليزي وأرقام و _ فقط)")
            .setView(input)
            .setPositiveButton("حفظ") { _, _ ->
                if (!TemplateStore.rename(this, old, input.text.toString())) {
                    toast("الاسم غير صالح أو مستخدم")
                }
                refreshTemplates()
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    // ------------------------------------------------------------------ أفعال

    private fun startBot() {
        refreshStatus()
        if (BotService.running) {
            toast("البوت يعمل أصلاً")
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            toast("فعّل العرض فوق التطبيقات أول")
            return
        }
        if (BotAccessibilityService.instance == null) {
            toast("فعّل إمكانية الوصول أول (تحتاجها للنقر)")
            return
        }
        val mpm = getSystemService(MediaProjectionManager::class.java)
        projectionLauncher.launch(mpm.createScreenCaptureIntent())
    }

    private fun saveScript() {
        val text = etScript.text.toString()
        try {
            val nodes = ScriptParser.parse(text)
            TemplateStore.saveScript(this, text)
            val missing = missingTemplates(nodes)
            toast(
                if (missing.isEmpty()) "تم الحفظ ✓"
                else "تم الحفظ، لكن هذي القوالب مفقودة: ${missing.joinToString()}"
            )
        } catch (e: ScriptParseException) {
            toast(e.message ?: "خطأ بالسكربت")
        }
    }

    private fun missingTemplates(nodes: List<Node>): Set<String> {
        val have = TemplateStore.list(this).toSet()
        val used = mutableSetOf<String>()
        fun walk(list: List<Node>) {
            for (n in list) when (n) {
                is Cmd -> if ((n.name == "tapimg" || n.name == "waitimg") && n.args.isNotEmpty()) used += n.args[0]
                is Block -> {
                    if ((n.kind == "if" || n.kind == "ifnot") && n.args.isNotEmpty()) used += n.args[0]
                    walk(n.body); walk(n.elseBody)
                }
            }
        }
        walk(nodes)
        return used - have
    }

    companion object {
        private const val HELP = """الأوامر:
tap X Y
swipe X1 Y1 X2 Y2 [مللي]
wait مللي
tapimg اسم [مهلة] [دقة]   ← ينتظر الصورة وينقر عليها
waitimg اسم [مهلة] [دقة]
if اسم ... else ... end
ifnot اسم ... end
repeat N ... end
forever ... end
break / stop / log نص
# تعليق

الدقة من 0.3 إلى 0.99 (الافتراضي 0.85). المهلة بالمللي ثانية."""
    }
}

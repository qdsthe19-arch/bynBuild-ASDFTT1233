package com.dolphinbot.bot

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat

/**
 * الخدمة الأمامية: تمسك التقاط الشاشة، وتعرض اللوحة العائمة، وتشغّل السكربت.
 * اللوحة: ⠿ سحب | ▶/■ تشغيل وإيقاف | 📷 قص زر جديد | ✕ إغلاق البوت
 */
class BotService : Service() {

    companion object {
        private const val CHANNEL_ID = "dolphinbot_service"
        private const val NOTIFICATION_ID = 1
        private const val EXTRA_CODE = "code"
        private const val EXTRA_DATA = "data"
        private const val ACTION_STOP = "dolphinbot.STOP"

        @Volatile
        var running = false
            private set

        fun start(ctx: Context, resultCode: Int, data: Intent) {
            val i = Intent(ctx, BotService::class.java)
                .putExtra(EXTRA_CODE, resultCode)
                .putExtra(EXTRA_DATA, data)
            ctx.startForegroundService(i)
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, BotService::class.java))
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private lateinit var wm: WindowManager

    private var capturer: ScreenCapturer? = null
    private var panel: View? = null
    private var selector: View? = null
    private var logView: TextView? = null
    private var runButton: TextView? = null

    @Volatile
    private var stopFlag = false
    private var worker: Thread? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        // أندرويد يشترط ننادي startForeground فورًا بعد startForegroundService،
        // ولازم تكون من نوع mediaProjection قبل نطلب الـ projection
        ServiceCompat.startForeground(
            this, NOTIFICATION_ID, buildNotification(),
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION else 0
        )
        if (running) return START_NOT_STICKY

        val data: Intent? = if (Build.VERSION.SDK_INT >= 33) {
            intent?.getParcelableExtra(EXTRA_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(EXTRA_DATA)
        }
        val code = intent?.getIntExtra(EXTRA_CODE, 0) ?: 0
        if (data == null) {
            stopSelf()
            return START_NOT_STICKY
        }

        if (!Matcher.init()) {
            toast("فشل تحميل OpenCV")
            stopSelf()
            return START_NOT_STICKY
        }

        try {
            val mpm = getSystemService(MediaProjectionManager::class.java)
            val projection = mpm.getMediaProjection(code, data)
            capturer = ScreenCapturer(this, projection)
        } catch (e: Exception) {
            toast("فشل التقاط الشاشة: ${e.message}")
            stopSelf()
            return START_NOT_STICKY
        }

        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        showPanel()
        running = true
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        running = false
        stopFlag = true
        worker?.interrupt()
        panel?.let { runCatching { wm.removeView(it) } }
        selector?.let { runCatching { wm.removeView(it) } }
        panel = null
        selector = null
        capturer?.release()
        capturer = null
        super.onDestroy()
    }

    // ---------------------------------------------------------------- اللوحة

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun overlayParams(w: Int, h: Int, flags: Int) = WindowManager.LayoutParams(
        w, h, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, flags, PixelFormat.TRANSLUCENT
    )

    private fun chip(label: String, bg: Int): TextView = TextView(this).apply {
        text = label
        setTextColor(Color.WHITE)
        textSize = 18f
        gravity = Gravity.CENTER
        typeface = Typeface.DEFAULT_BOLD
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(10).toFloat()
            setColor(bg)
        }
        layoutParams = LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(4) }
    }

    private fun showPanel() {
        val handle = chip("⠿", Color.parseColor("#475569"))
        val run = chip("▶", Color.parseColor("#22C55E"))
        val cam = chip("📷", Color.parseColor("#2563EB"))
        val close = chip("✕", Color.parseColor("#EF4444"))
        runButton = run

        val log = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 11f
            maxLines = 2
            setPadding(dp(4), dp(2), dp(4), dp(2))
            text = "جاهز"
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        logView = log

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            addView(handle); addView(run); addView(cam); addView(close)
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
            background = GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                setColor(Color.argb(200, 15, 23, 42))
            }
            addView(row)
            addView(log, LinearLayout.LayoutParams(dp(184), LinearLayout.LayoutParams.WRAP_CONTENT))
        }

        val params = overlayParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(8)
            y = dp(80)
        }

        // سحب اللوحة من المقبض
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        handle.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY
                    startX = params.x; startY = params.y
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = startX + (e.rawX - downX).toInt()
                    params.y = startY + (e.rawY - downY).toInt()
                    wm.updateViewLayout(root, params)
                    true
                }
                else -> false
            }
        }

        run.setOnClickListener { toggleRun() }
        cam.setOnClickListener { startCrop() }
        close.setOnClickListener { stopSelf() }

        wm.addView(root, params)
        panel = root
    }

    private fun setLog(msg: String) {
        main.post { logView?.text = msg }
    }

    private fun toast(msg: String) {
        main.post { Toast.makeText(applicationContext, msg, Toast.LENGTH_SHORT).show() }
    }

    private fun setRunning(on: Boolean) {
        main.post {
            runButton?.text = if (on) "■" else "▶"
        }
    }

    // ---------------------------------------------------------------- تشغيل السكربت

    private fun toggleRun() {
        if (worker?.isAlive == true) {
            stopFlag = true
            setLog("جاري الإيقاف…")
            return
        }
        if (BotAccessibilityService.instance == null) {
            setLog("فعّل إمكانية الوصول أول")
            return
        }
        val nodes = try {
            ScriptParser.parse(TemplateStore.loadScript(this))
        } catch (e: ScriptParseException) {
            setLog(e.message ?: "خطأ بالسكربت")
            return
        }
        stopFlag = false
        setRunning(true)
        worker = Thread {
            try {
                ScriptRunner(Actions()).run(nodes)
                setLog("انتهى السكربت")
            } catch (e: Exception) {
                setLog("خطأ: ${e.message}")
            } finally {
                setRunning(false)
            }
        }.also { it.start() }
    }

    private inner class Actions : BotActions {
        private fun check() {
            if (stopFlag || Thread.currentThread().isInterrupted) throw StopException()
        }

        private fun service(): BotAccessibilityService {
            return BotAccessibilityService.instance ?: run {
                setLog("خدمة إمكانية الوصول توقفت")
                throw StopException()
            }
        }

        override fun tap(x: Int, y: Int) {
            check()
            service().tap(x, y)
        }

        override fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long) {
            check()
            service().swipe(x1, y1, x2, y2, durationMs)
        }

        override fun find(template: String, threshold: Double): Pair<Int, Int>? {
            check()
            val shot = capturer?.capture() ?: return null
            try {
                return Matcher.find(applicationContext, shot, template, threshold)
            } finally {
                shot.recycle()
            }
        }

        override fun sleep(ms: Long) {
            var left = ms
            while (left > 0) {
                check()
                val step = minOf(left, 50L)
                try {
                    Thread.sleep(step)
                } catch (_: InterruptedException) {
                    throw StopException()
                }
                left -= step
            }
            check()
        }

        override fun log(message: String) {
            setLog(message)
        }
    }

    // ---------------------------------------------------------------- قص زر جديد

    private fun startCrop() {
        if (selector != null) return
        if (worker?.isAlive == true) {
            setLog("أوقف السكربت أول")
            return
        }
        // نخفي اللوحة حتى ما تطلع باللقطة
        panel?.visibility = View.INVISIBLE
        Thread {
            Thread.sleep(300)
            val shot = capturer?.capture()
            main.post {
                if (shot == null) {
                    panel?.visibility = View.VISIBLE
                    setLog("ما قدرت ألتقط الشاشة")
                } else {
                    showSelector(shot)
                }
            }
        }.start()
    }

    private fun showSelector(shot: Bitmap) {
        val view = SelectionView(this, shot) { rect -> finishCrop(shot, rect) }
        val params = overlayParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        ).apply {
            if (Build.VERSION.SDK_INT >= 28) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        wm.addView(view, params)
        selector = view
    }

    private fun finishCrop(shot: Bitmap, rect: Rect?) {
        selector?.let { runCatching { wm.removeView(it) } }
        selector = null
        panel?.visibility = View.VISIBLE
        if (rect != null) {
            val crop = Bitmap.createBitmap(shot, rect.left, rect.top, rect.width(), rect.height())
            val name = TemplateStore.save(this, crop)
            setLog("تم حفظ $name (${crop.width}×${crop.height}) — غيّر اسمه من التطبيق")
            crop.recycle()
        } else {
            setLog("أُلغي")
        }
        shot.recycle()
    }

    // ---------------------------------------------------------------- الإشعار

    private fun buildNotification(): Notification {
        val channel = NotificationChannel(
            CHANNEL_ID, getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW
        )
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)

        val stop = PendingIntent.getService(
            this, 0,
            Intent(this, BotService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getString(R.string.notification_text))
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, getString(R.string.btn_stop), stop)
            .setOngoing(true)
            .build()
    }
}

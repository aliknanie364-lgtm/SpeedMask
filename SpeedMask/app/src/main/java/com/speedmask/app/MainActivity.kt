package com.speedmask.app

import android.app.Activity
import android.os.Bundle
import android.graphics.Color
import android.view.Gravity
import android.view.ViewGroup
import android.widget.*
import java.io.File
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.max

class MainActivity : Activity() {
    private lateinit var urlInput: EditText
    private lateinit var status: TextView
    private lateinit var progress: ProgressBar
    private lateinit var startButton: Button
    private var running = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.rgb(16, 24, 32)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 32, 24, 24)
            setBackgroundColor(Color.rgb(13, 20, 28))
        }
        fun text(value: String, size: Float, color: Int = Color.WHITE): TextView = TextView(this).apply {
            this.text = value; textSize = size; setTextColor(color)
        }
        root.addView(text("SPEEDMASK", 27f).apply { gravity = Gravity.CENTER; setPadding(0, 8, 0, 4) })
        root.addView(text("SMART DOWNLOAD ENGINE", 12f, Color.rgb(22, 160, 133)).apply { gravity = Gravity.CENTER; setPadding(0, 0, 0, 28) })
        root.addView(text("رابط الملف", 14f))
        urlInput = EditText(this).apply {
            hint = "https://example.com/file.zip"
            setSingleLine(true)
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
            setPadding(14, 12, 14, 12)
            setBackgroundColor(Color.rgb(31, 43, 54))
        }
        root.addView(urlInput, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT))
        startButton = Button(this).apply { text = "بدء التحميل"; isAllCaps = false }
        root.addView(startButton, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = 18 })
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100; progress = 0 }
        root.addView(progress, LinearLayout.LayoutParams(-1, 12).apply { topMargin = 24 })
        status = text("جاهز للتحميل. يدعم الروابط المباشرة التي تسمح بالوصول إليها.", 14f, Color.LTGRAY)
        status.setPadding(0, 18, 0, 12)
        root.addView(status)
        root.addView(text("ملاحظات", 17f).apply { setPadding(0, 20, 0, 8) })
        root.addView(text("• يجرب التحميل المجزأ عند دعم الخادم لطلبات Range.\n• يعود تلقائياً إلى التحميل المتسلسل إذا لم يدعم الخادم التجزئة.\n• يحفظ الملفات داخل مجلد التطبيق.\n• لا يزوّر حركة YouTube ولا يضمن تجاوز سياسة مزود الخدمة.", 13f, Color.LTGRAY))
        setContentView(root)
        startButton.setOnClickListener { beginDownload() }
    }

    private fun beginDownload() {
        if (running) return
        val raw = urlInput.text.toString().trim()
        val parsed = try { URL(raw) } catch (_: Exception) { null }
        if (parsed == null || (parsed.protocol != "http" && parsed.protocol != "https")) {
            status.text = "أدخل رابط HTTP أو HTTPS صحيحاً."; return
        }
        running = true
        startButton.isEnabled = false
        progress.progress = 0
        status.text = "يفحص الخادم ويحدد طريقة التحميل..."
        Thread {
            try {
                val result = Downloader.download(raw, getExternalFilesDir("Downloads") ?: filesDir) { p, msg ->
                    runOnUiThread { progress.progress = p; status.text = msg }
                }
                runOnUiThread { status.text = "اكتمل التحميل: ${result.name}\nالموقع: ${result.absolutePath}" }
            } catch (e: Exception) {
                runOnUiThread { status.text = "فشل التحميل: ${e.message ?: "خطأ غير معروف"}" }
            } finally {
                runOnUiThread { running = false; startButton.isEnabled = true }
            }
        }.start()
    }

    override fun onDestroy() { super.onDestroy() }
}

private object Downloader {
    private const val CONNECT_TIMEOUT = 15000
    private const val READ_TIMEOUT = 30000
    private const val PARTS = 4

    fun download(address: String, directory: File, update: (Int, String) -> Unit): File {
        if (!directory.exists() && !directory.mkdirs()) error("تعذر إنشاء مجلد التنزيل")
        val head = open(address, "HEAD")
        val length = head.getHeaderFieldLong("Content-Length", -1L)
        val ranges = head.getHeaderField("Accept-Ranges")?.equals("bytes", true) == true
        val disposition = head.getHeaderField("Content-Disposition")
        head.disconnect()
        val name = safeName(disposition, URL(address).path.substringAfterLast('/').ifBlank { "download_${System.currentTimeMillis()}" })
        val target = File(directory, name)
        val temp = File(directory, "$name.part")
        if (temp.exists()) temp.delete()
        val downloaded = AtomicLong(0)
        val started = System.currentTimeMillis()
        var segmentedDone = false
        if (length > 0 && ranges && length >= PARTS * 1024L * 1024L) {
            try {
                RandomAccessFile(temp, "rw").use { it.setLength(length) }
                val executor = Executors.newFixedThreadPool(PARTS)
                try {
                    val futures = (0 until PARTS).map { index ->
                        val from = length * index / PARTS
                        val to = length * (index + 1) / PARTS - 1
                        executor.submit {
                            val conn = open(address, "GET")
                            conn.setRequestProperty("Range", "bytes=$from-$to")
                            try {
                                val code = conn.responseCode
                                if (code != 206) throw IllegalStateException("الخادم لم يقبل تقسيم الملف (HTTP $code)")
                                var partBytes = 0L
                                RandomAccessFile(temp, "rw").use { out ->
                                    out.seek(from)
                                    conn.inputStream.use { input ->
                                        val buffer = ByteArray(64 * 1024)
                                        while (true) {
                                            val n = input.read(buffer)
                                            if (n < 0) break
                                            out.write(buffer, 0, n)
                                            partBytes += n
                                            val total = downloaded.addAndGet(n.toLong())
                                            val pct = (total * 100 / length).toInt().coerceIn(0, 100)
                                            val seconds = max(1, (System.currentTimeMillis() - started) / 1000)
                                            update(pct, "تحميل مجزأ: $pct% • ${format(total / seconds)}/ث")
                                        }
                                    }
                                }
                                if (partBytes != to - from + 1) throw IllegalStateException("جزء التحميل غير مكتمل")
                            } finally { conn.disconnect() }
                        }
                    }
                    futures.forEach { it.get() }
                } finally { executor.shutdownNow() }
                if (temp.length() != length) throw IllegalStateException("حجم الملف النهائي غير مكتمل")
                segmentedDone = true
            } catch (_: Exception) {
                temp.delete()
                downloaded.set(0)
                update(0, "تعذر التحميل المجزأ؛ ينتقل إلى الاتصال العادي...")
            }
        }
        if (!segmentedDone) {
            val conn = open(address, "GET")
            try {
                if (conn.responseCode !in 200..299) error("الخادم أعاد HTTP ${conn.responseCode}")
                conn.inputStream.use { input -> temp.outputStream().buffered().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buffer); if (n < 0) break
                        output.write(buffer, 0, n)
                        val total = downloaded.addAndGet(n.toLong())
                        val pct = if (length > 0) (total * 100 / length).toInt().coerceIn(0, 100) else 0
                        val seconds = max(1, (System.currentTimeMillis() - started) / 1000)
                        update(pct, "تحميل عادي: ${if (length > 0) "$pct%" else format(total)} • ${format(total / seconds)}/ث")
                    }
                } }
            } finally { conn.disconnect() }
            if (length > 0 && temp.length() != length) error("التحميل غير مكتمل؛ الحجم المتوقع $length بايت")
        }
        if (target.exists() && !target.delete()) error("تعذر استبدال الملف الموجود")
        if (!temp.renameTo(target)) error("اكتمل التنزيل لكن تعذر نقل الملف النهائي")
        update(100, "اكتمل التحميل بنجاح")
        return target
    }

    private fun open(address: String, method: String): HttpURLConnection {
        val c = URL(address).openConnection() as HttpURLConnection
        c.requestMethod = method
        c.connectTimeout = CONNECT_TIMEOUT
        c.readTimeout = READ_TIMEOUT
        c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", "SpeedMask/1.0 Android")
        c.setRequestProperty("Accept-Encoding", "identity")
        return c
    }

    private fun safeName(disposition: String?, fallback: String): String {
        val fromHeader = disposition?.let { Regex("filename\\*=UTF-8''([^;]+)|filename=\\\"?([^;\\\"]+)", RegexOption.IGNORE_CASE).find(it)?.let { m -> m.groupValues.drop(1).firstOrNull { v -> v.isNotBlank() } } }
        val candidate = (fromHeader ?: fallback).substringAfterLast('/').substringAfterLast('\\')
        return candidate.replace(Regex("[^A-Za-z0-9._ -]"), "_").take(120).ifBlank { "download.bin" }
    }
    private fun format(bytes: Long): String = when {
        bytes >= 1024L * 1024 -> String.format("%.2f MB", bytes / 1048576.0)
        bytes >= 1024 -> String.format("%.1f KB", bytes / 1024.0)
        else -> "$bytes B"
    }
}

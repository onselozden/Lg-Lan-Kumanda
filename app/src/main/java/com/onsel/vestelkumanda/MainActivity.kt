package com.onsel.vestelkumanda

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.wifi.WifiManager
import android.text.InputType
import android.widget.EditText
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.util.Collections
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import kotlin.math.roundToInt

/** Vestel SmartCenter ağ kumandası (port 56789). Tuş kodu = 1000 + RC5 komutu. */
object Net {
    private val pool = Executors.newSingleThreadExecutor()
    private val paths = listOf("apps/SmartCenter", "apps/vr/remote")

    fun post(ip: String, path: String, code: Int): Boolean = try {
        val c = URL("http://$ip:56789/$path").openConnection() as HttpURLConnection
        c.connectTimeout = 1500; c.readTimeout = 1500
        c.requestMethod = "POST"; c.doOutput = true
        c.setRequestProperty("Content-Type", "application/xml")
        c.setRequestProperty("Connection", "close")
        // TV tırnaklı kodu reddediyor: tırnaksız gönder
        c.outputStream.use { it.write("<remote><key code=$code /></remote>".toByteArray()) }
        val ok = c.responseCode in 200..299
        c.disconnect(); ok
    } catch (e: Exception) { false }

    /** Arka planda gönderir; çalışan yolu hatırlar. */
    fun send(prefs: SharedPreferences, ip: String, code: Int, done: (Boolean) -> Unit) {
        pool.execute {
            val saved = prefs.getString("path", null)
            val order = if (saved != null) listOf(saved) + paths.filter { it != saved } else paths
            var ok = false
            for (p in order) if (post(ip, p, code)) { prefs.edit().putString("path", p).apply(); ok = true; break }
            done(ok)
        }
    }

    /** Alt ağda 56789 portu açık cihazları arar. */
    fun scan(ctx: Context): List<String> {
        val wifi = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        @Suppress("DEPRECATION")
        val me = wifi.connectionInfo.ipAddress
        if (me == 0) return emptyList()
        val base = "${me and 0xFF}.${me shr 8 and 0xFF}.${me shr 16 and 0xFF}."
        val ex = Executors.newFixedThreadPool(64)
        val found = Collections.synchronizedList(ArrayList<String>())
        for (i in 1..254) ex.execute {
            try {
                Socket().use { it.connect(InetSocketAddress(base + i, 56789), 600); found.add(base + i) }
            } catch (_: Exception) {}
        }
        ex.shutdown(); ex.awaitTermination(8, TimeUnit.SECONDS)
        return found.sortedBy { it.substringAfterLast('.').toInt() }
    }
}

class MainActivity : Activity() {

    private val C_BG = Color.parseColor("#0E1116")
    private val C_BTN = Color.parseColor("#1F242D")
    private val C_BTN2 = Color.parseColor("#2A303B")
    private val C_TXT = Color.parseColor("#E8EAED")
    private val C_DIM = Color.parseColor("#8A919C")
    private val C_ACC = Color.parseColor("#0A5CFF")
    private val C_PWR = Color.parseColor("#E53935")

    // Tuş kodları (1000 + değer)
    private object K {
        const val POWER = 0x0C; const val MUTE = 0x0D; const val SOURCE = 0x38
        const val VOLUP = 0x10; const val VOLDN = 0x11; const val CHUP = 0x20; const val CHDN = 0x21
        const val UP = 0x14; const val DOWN = 0x13; const val LEFT = 0x15; const val RIGHT = 0x16; const val OK = 0x35
        const val BACK = 0x0A; const val EXIT = 0x25; const val MENU = 0x42; const val HOME = 0x30; const val QMENU = 0x2B
        const val INFO = 0x12; const val GUIDE = 0x2F; const val TXT = 0x3C; const val LANG = 0x0F; const val SUB = 0x1F
        const val CHLIST = 0x26; const val PREVCH = 0x22; const val USB = 0x39; const val ASPECT = 0x0B
        const val REW = 0x1B; const val PLAY = 0x19; const val PAUSE = 0x31; const val STOP = 0x18; const val FF = 0x1C; const val REC = 0x33
        const val RED = 0x37; const val GREEN = 0x36; const val YELLOW = 0x32; const val BLUE = 0x34
        const val NETFLIX = 0x27; const val YOUTUBE = 0x29; const val PRIME = 0x3E
    }

    private lateinit var prefs: SharedPreferences
    private val ui = Handler(Looper.getMainLooper())
    private lateinit var addrText: TextView

    private var ip: String?
        get() = prefs.getString("ip", null)
        set(v) { prefs.edit().putString("ip", v).remove("path").apply(); addrText.text = v ?: "TV seçilmedi" }
    private var lastErr = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences("vestel", Context.MODE_PRIVATE)
        setContentView(buildUi())
        if (ip == null) ui.postDelayed({ findTv() }, 300)
    }

    @Suppress("UNUSED_PARAMETER")
    private fun send(cmd: Int, newPress: Boolean = true) {
        val h = ip ?: run { findTv(); return }
        Net.send(prefs, h, 1000 + cmd) { ok ->
            if (!ok) ui.post {
                val now = System.currentTimeMillis()
                if (now - lastErr > 3000) {
                    lastErr = now
                    Toast.makeText(this, "TV'ye ulaşılamadı ($h)", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun findTv() {
        val d = AlertDialog.Builder(this).setTitle("TV aranıyor…").setMessage("Aynı Wi-Fi'deki Vestel TV aranıyor.")
            .setCancelable(false).show()
        Thread {
            val list = Net.scan(this)
            ui.post {
                d.dismiss()
                val items = (list + "IP'yi elle gir").toTypedArray()
                AlertDialog.Builder(this).setTitle(if (list.isEmpty()) "TV bulunamadı" else "TV seç")
                    .setItems(items) { _, w -> if (w < list.size) ip = list[w] else manualIp() }
                    .setNeutralButton("Tekrar ara") { _, _ -> findTv() }
                    .setNegativeButton("Kapat", null).show()
            }
        }.start()
    }

    private fun manualIp() {
        val e = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_PHONE; hint = "192.168.1.50"; setText(ip ?: "")
        }
        AlertDialog.Builder(this).setTitle("TV IP adresi").setView(e)
            .setPositiveButton("Kaydet") { _, _ -> val t = e.text.toString().trim(); if (t.isNotEmpty()) ip = t }
            .setNegativeButton("İptal", null).show()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> { send(K.VOLUP, (event?.repeatCount ?: 0) == 0); return true }
            KeyEvent.KEYCODE_VOLUME_DOWN -> { send(K.VOLDN, (event?.repeatCount ?: 0) == 0); return true }
        }
        return super.onKeyDown(keyCode, event)
    }

    // ---------------- arayüz ----------------

    private fun dp(v: Int) = (v * resources.displayMetrics.density).roundToInt()
    private fun bg(color: Int, r: Int) = GradientDrawable().apply { setColor(color); cornerRadius = dp(r).toFloat() }
    private fun lp(w: Int, h: Int, weight: Float = 0f, m: Int = 5) =
        LinearLayout.LayoutParams(w, h, weight).apply { setMargins(dp(m), dp(m), dp(m), dp(m)) }

    @SuppressLint("ClickableViewAccessibility")
    private fun btn(text: String, cmd: Int?, color: Int = C_BTN, size: Float = 15f, radius: Int = 16,
                    repeat: Boolean = false, action: (() -> Unit)? = null): Button {
        val b = Button(this)
        b.text = text; b.isAllCaps = false; b.setTextColor(C_TXT); b.textSize = size
        b.stateListAnimator = null; b.setPadding(0, 0, 0, 0)
        b.minWidth = 0; b.minimumWidth = 0; b.minHeight = 0; b.minimumHeight = 0
        b.background = bg(color, radius)
        if (cmd != null && repeat) {
            val r = object : Runnable { override fun run() { send(cmd, false); ui.postDelayed(this, 200) } }
            b.setOnTouchListener { v, e ->
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> {
                        v.alpha = 0.6f; v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        send(cmd); ui.postDelayed(r, 400)
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { v.alpha = 1f; ui.removeCallbacks(r) }
                }
                true
            }
        } else {
            b.setOnClickListener { v ->
                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                if (action != null) action() else if (cmd != null) send(cmd)
            }
        }
        return b
    }

    private fun row(vararg views: View, h: Int = 52): LinearLayout {
        val r = LinearLayout(this); r.orientation = LinearLayout.HORIZONTAL
        for (v in views) r.addView(v, lp(0, dp(h), 1f))
        return r
    }

    private fun buildUi(): View {
        val scroll = ScrollView(this); scroll.setBackgroundColor(C_BG)
        val root = LinearLayout(this); root.orientation = LinearLayout.VERTICAL
        root.setPadding(dp(12), dp(14), dp(12), dp(14))
        scroll.addView(root)

        // Üst
        val top = LinearLayout(this); top.orientation = LinearLayout.HORIZONTAL; top.gravity = Gravity.CENTER_VERTICAL
        addrText = TextView(this).apply {
            setTextColor(C_DIM); textSize = 14f; setPadding(dp(8), 0, 0, 0)
            text = prefs.getString("ip", null) ?: "TV seçilmedi"
            setOnClickListener { findTv() }
        }
        top.addView(addrText, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        top.addView(btn("TV", null, C_BTN2, 14f) { findTv() }, lp(dp(64), dp(44)))
        top.addView(btn("⏻", K.POWER, C_PWR, 22f, 22), lp(dp(64), dp(44)))
        root.addView(top)

        root.addView(row(
            btn("Kaynak", K.SOURCE, size = 13f), btn("Menü", K.MENU, size = 13f),
            btn("Ana Sayfa", K.HOME, size = 13f), btn("Q.Menü", K.QMENU, size = 13f), h = 46))

        root.addView(buildDpad(), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(250)).apply {
            setMargins(0, dp(8), 0, dp(4))
        })

        root.addView(row(btn("↩  Geri", K.BACK), btn("Bilgi", K.INFO), btn("Çıkış", K.EXIT)))

        // Ses / kanal
        val mid = LinearLayout(this); mid.orientation = LinearLayout.HORIZONTAL
        mid.addView(rocker("SES", K.VOLUP, K.VOLDN, "+", "−"), lp(0, dp(146), 1f, 6))
        val center = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        center.addView(btn("🔇", K.MUTE, size = 18f), lp(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f, 4))
        center.addView(btn("Liste", K.CHLIST, size = 13f), lp(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f, 4))
        center.addView(btn("Rehber", K.GUIDE, size = 13f), lp(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f, 4))
        mid.addView(center, lp(0, dp(146), 1.1f, 2))
        mid.addView(rocker("KANAL", K.CHUP, K.CHDN, "˄", "˅"), lp(0, dp(146), 1f, 6))
        root.addView(mid)

        // Rakamlar
        root.addView(row(btn("1", 1, size = 18f), btn("2", 2, size = 18f), btn("3", 3, size = 18f), h = 48))
        root.addView(row(btn("4", 4, size = 18f), btn("5", 5, size = 18f), btn("6", 6, size = 18f), h = 48))
        root.addView(row(btn("7", 7, size = 18f), btn("8", 8, size = 18f), btn("9", 9, size = 18f), h = 48))
        root.addView(row(btn("◀◀ Önceki", K.PREVCH, size = 13f), btn("0", 0, size = 18f), btn("TXT", K.TXT, size = 13f), h = 48))

        // Renkli
        root.addView(row(
            btn("", K.RED, Color.parseColor("#C62828"), radius = 8),
            btn("", K.GREEN, Color.parseColor("#2E7D32"), radius = 8),
            btn("", K.YELLOW, Color.parseColor("#F9A825"), radius = 8),
            btn("", K.BLUE, Color.parseColor("#1565C0"), radius = 8), h = 22))

        // Medya
        root.addView(row(
            btn("⏪", K.REW, size = 18f), btn("▶", K.PLAY, size = 18f), btn("⏸", K.PAUSE, size = 18f),
            btn("⏹", K.STOP, size = 18f), btn("⏩", K.FF, size = 18f), btn("⏺", K.REC, size = 16f), h = 48))

        // Uygulamalar
        root.addView(row(
            btn("YouTube", K.YOUTUBE, Color.parseColor("#B71C1C"), 13f),
            btn("Netflix", K.NETFLIX, Color.parseColor("#7F0000"), 13f),
            btn("Prime", K.PRIME, Color.parseColor("#0D47A1"), 13f),
            btn("USB", K.USB, size = 13f), h = 46))

        root.addView(row(
            btn("Dil", K.LANG, size = 13f), btn("Altyazı", K.SUB, size = 13f),
            btn("Görüntü", K.ASPECT, size = 13f), h = 44))

        root.addView(TextView(this).apply {
            text = "Hazırlayan: Önsel Özden"; setTextColor(C_DIM); textSize = 12f; gravity = Gravity.CENTER
            setPadding(0, dp(10), 0, 0)
        })
        return scroll
    }

    private fun rocker(label: String, up: Int, down: Int, upTxt: String, dnTxt: String): View {
        val v = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = bg(C_BTN, 30) }
        v.addView(btn(upTxt, up, C_BTN, 26f, 30, repeat = true), lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(58), m = 0))
        v.addView(TextView(this).apply { text = label; setTextColor(C_DIM); textSize = 13f; gravity = Gravity.CENTER },
            lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(30), m = 0))
        v.addView(btn(dnTxt, down, C_BTN, 26f, 30, repeat = true), lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(58), m = 0))
        return v
    }

    private fun buildDpad(): View {
        val g = LinearLayout(this); g.orientation = LinearLayout.VERTICAL; g.gravity = Gravity.CENTER
        fun r(vararg v: View): LinearLayout {
            val l = LinearLayout(this); l.orientation = LinearLayout.HORIZONTAL; l.gravity = Gravity.CENTER
            for (x in v) l.addView(x, LinearLayout.LayoutParams(dp(78), dp(78)).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) })
            return l
        }
        fun sp() = View(this)
        g.addView(r(sp(), btn("▲", K.UP, size = 22f, radius = 39, repeat = true), sp()))
        g.addView(r(btn("◀", K.LEFT, size = 22f, radius = 39, repeat = true),
            btn("OK", K.OK, C_ACC, 18f, 39),
            btn("▶", K.RIGHT, size = 22f, radius = 39, repeat = true)))
        g.addView(r(sp(), btn("▼", K.DOWN, size = 22f, radius = 39, repeat = true), sp()))
        return g
    }
}

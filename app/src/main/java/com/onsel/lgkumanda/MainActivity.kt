package com.onsel.lgkumanda

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import kotlin.math.abs
import kotlin.math.roundToInt

class MainActivity : Activity(), WebOsClient.Listener {

    private val C_BG = Color.parseColor("#0E1116")
    private val C_BTN = Color.parseColor("#1F242D")
    private val C_BTN2 = Color.parseColor("#2A303B")
    private val C_TXT = Color.parseColor("#E8EAED")
    private val C_DIM = Color.parseColor("#8A919C")
    private val C_ACC = Color.parseColor("#E6004C")

    private lateinit var prefs: SharedPreferences
    private lateinit var client: WebOsClient
    private val ui = Handler(Looper.getMainLooper())

    private lateinit var statusDot: View
    private lateinit var statusText: TextView
    private lateinit var volText: TextView
    private lateinit var muteBtn: Button

    private var volume = -1
    private var muted = false
    private var wakeTries = 0

    // ---------------- yaşam döngüsü ----------------

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences("lg", Context.MODE_PRIVATE)
        client = WebOsClient(this)
        setContentView(buildUi())
        if (prefs.getString("host", null) == null) ui.postDelayed({ showTvDialog() }, 300)
    }

    override fun onStart() {
        super.onStart()
        connectSaved()
    }

    override fun onStop() {
        super.onStop()
        ui.removeCallbacksAndMessages(null)
        client.disconnect()
    }

    private fun connectSaved() {
        val h = prefs.getString("host", null) ?: return
        if (client.state == WebOsClient.State.DISCONNECTED || client.host != h) {
            client.connect(h, prefs.getString("key_$h", null))
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (client.state == WebOsClient.State.CONNECTED) {
            when (keyCode) {
                KeyEvent.KEYCODE_VOLUME_UP -> { client.button("VOLUMEUP"); return true }
                KeyEvent.KEYCODE_VOLUME_DOWN -> { client.button("VOLUMEDOWN"); return true }
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    // ---------------- dinleyici ----------------

    override fun onState(state: WebOsClient.State, msg: String?) {
        val name = prefs.getString("name", null) ?: prefs.getString("host", "") ?: ""
        when (state) {
            WebOsClient.State.CONNECTED -> {
                wakeTries = 0
                setStatus(Color.parseColor("#22C55E"), name)
            }
            WebOsClient.State.CONNECTING -> setStatus(Color.parseColor("#F59E0B"), "Bağlanıyor…")
            WebOsClient.State.WAIT_PROMPT -> setStatus(Color.parseColor("#3B82F6"), "TV ekranında İZİN VER'e bas")
            WebOsClient.State.DISCONNECTED -> {
                if (wakeTries in 1..12) {
                    wakeTries++
                    setStatus(Color.parseColor("#F59E0B"), "TV açılıyor…")
                    ui.postDelayed({ connectSaved() }, 2000)
                } else {
                    wakeTries = 0
                    setStatus(Color.parseColor("#6B7280"), if (prefs.getString("host", null) == null) "TV seçilmedi" else "Bağlı değil — yenilemek için dokun")
                }
            }
        }
    }

    override fun onClientKey(host: String, key: String) {
        prefs.edit().putString("key_$host", key).apply()
    }

    override fun onVolume(volume: Int, muted: Boolean) {
        this.volume = volume
        this.muted = muted
        volText.text = if (volume >= 0) "$volume" else "SES"
        styleBtn(muteBtn, if (muted) C_ACC else C_BTN, 18f)
    }

    override fun onMac(host: String, mac: String) {
        prefs.edit().putString("mac_$host", mac).apply()
    }

    private fun setStatus(color: Int, text: String) {
        (statusDot.background as GradientDrawable).setColor(color)
        statusText.text = text
    }

    // ---------------- arayüz ----------------

    private fun dp(v: Float) = (v * resources.displayMetrics.density).roundToInt()
    private fun dp(v: Int) = dp(v.toFloat())

    private fun bg(color: Int, radius: Float) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(radius).toFloat()
    }

    private fun styleBtn(b: Button, color: Int, radius: Float) {
        b.background = bg(color, radius)
    }

    private fun lp(w: Int, h: Int, weight: Float = 0f, m: Int = 5) =
        LinearLayout.LayoutParams(w, h, weight).apply { setMargins(dp(m), dp(m), dp(m), dp(m)) }

    @SuppressLint("ClickableViewAccessibility")
    private fun btn(
        text: String, color: Int = C_BTN, textSize: Float = 15f, radius: Float = 16f,
        repeat: Boolean = false, onLong: (() -> Unit)? = null, action: () -> Unit
    ): Button {
        val b = Button(this)
        b.text = text
        b.isAllCaps = false
        b.setTextColor(C_TXT)
        b.textSize = textSize
        b.stateListAnimator = null
        b.setPadding(0, 0, 0, 0)
        b.minWidth = 0; b.minimumWidth = 0
        b.minHeight = 0; b.minimumHeight = 0
        styleBtn(b, color, radius)
        if (repeat) {
            val r = object : Runnable {
                override fun run() { action(); ui.postDelayed(this, 110) }
            }
            b.setOnTouchListener { v, e ->
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> {
                        v.alpha = 0.6f
                        v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        action(); ui.postDelayed(r, 420)
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        v.alpha = 1f; ui.removeCallbacks(r)
                    }
                }
                true
            }
        } else {
            b.setOnClickListener { v ->
                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                action()
            }
            if (onLong != null) b.setOnLongClickListener { v ->
                v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                onLong(); true
            }
        }
        return b
    }

    private fun row(vararg views: View, height: Int = 52): LinearLayout {
        val r = LinearLayout(this)
        r.orientation = LinearLayout.HORIZONTAL
        for (v in views) r.addView(v, lp(0, dp(height), 1f))
        return r
    }

    private fun need(): Boolean {
        if (client.state != WebOsClient.State.CONNECTED) {
            Toast.makeText(this, "TV'ye bağlı değil", Toast.LENGTH_SHORT).show()
            connectSaved()
            return false
        }
        return true
    }

    private fun key(name: String): () -> Unit = { if (need()) client.button(name) }

    private fun buildUi(): View {
        val scroll = ScrollView(this)
        scroll.setBackgroundColor(C_BG)
        scroll.isFillViewport = true
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(dp(12), dp(14), dp(12), dp(14))
        scroll.addView(root)

        // Üst çubuk
        val top = LinearLayout(this)
        top.orientation = LinearLayout.HORIZONTAL
        top.gravity = Gravity.CENTER_VERTICAL
        statusDot = View(this).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.GRAY) }
        }
        top.addView(statusDot, LinearLayout.LayoutParams(dp(10), dp(10)).apply { setMargins(dp(8), 0, dp(8), 0) })
        statusText = TextView(this).apply {
            setTextColor(C_TXT); textSize = 15f; text = "…"; maxLines = 1
            setOnClickListener { client.disconnect(); connectSaved() }
        }
        top.addView(statusText, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        top.addView(btn("TV", C_BTN2, 14f) { showTvDialog() }, lp(dp(56), dp(44)))
        top.addView(btn("⏻", C_ACC, 22f, 22f, onLong = { if (need()) { client.screenOff(); toast("Ekran kapatıldı") } }) { power() },
            lp(dp(56), dp(44)))
        root.addView(top)

        // Kısayollar
        root.addView(row(
            btn("Kaynak", textSize = 13f) { if (need()) showInputs() },
            btn("Uygulama", textSize = 13f) { if (need()) showApps() },
            btn("Ayarlar", textSize = 13f, onLong = key("MENU")) { if (need()) client.button("QMENU") },
            btn("Klavye", textSize = 13f) { if (need()) showKeyboard() },
            height = 46
        ))

        // Yön tuşları
        root.addView(buildDpad(), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(270)).apply {
            setMargins(0, dp(10), 0, dp(6))
        })

        root.addView(row(
            btn("↩  Geri", onLong = key("EXIT"), action = key("BACK")),
            btn("⌂  Ana", action = key("HOME")),
            btn("Çıkış", action = key("EXIT"))
        ))

        // Ses / orta / kanal
        val mid = LinearLayout(this)
        mid.orientation = LinearLayout.HORIZONTAL
        val vol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = bg(C_BTN, 30f) }
        vol.addView(btn("+", C_BTN, 26f, 30f, repeat = true, action = key("VOLUMEUP")), lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(58), m = 0))
        volText = TextView(this).apply {
            text = "SES"; setTextColor(C_DIM); textSize = 13f; gravity = Gravity.CENTER
            setOnClickListener { if (need()) showVolume() }
        }
        vol.addView(volText, lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(30), m = 0))
        vol.addView(btn("−", C_BTN, 26f, 30f, repeat = true, action = key("VOLUMEDOWN")), lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(58), m = 0))

        val center = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        muteBtn = btn("🔇", C_BTN, 18f) { if (need()) client.setMute(!muted) }
        center.addView(muteBtn, lp(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f, 4))
        center.addView(btn("Touchpad", textSize = 13f) { if (need()) showTouchpad() }, lp(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f, 4))
        center.addView(btn("1 2 3", textSize = 13f) { if (need()) showNumpad() }, lp(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f, 4))

        val ch = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = bg(C_BTN, 30f) }
        ch.addView(btn("˄", C_BTN, 24f, 30f, repeat = true, action = key("CHANNELUP")), lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(58), m = 0))
        ch.addView(TextView(this).apply { text = "KANAL"; setTextColor(C_DIM); textSize = 13f; gravity = Gravity.CENTER },
            lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(30), m = 0))
        ch.addView(btn("˅", C_BTN, 24f, 30f, repeat = true, action = key("CHANNELDOWN")), lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(58), m = 0))

        mid.addView(vol, lp(0, dp(146), 1f, 6))
        mid.addView(center, lp(0, dp(146), 1.1f, 2))
        mid.addView(ch, lp(0, dp(146), 1f, 6))
        root.addView(mid)

        // Medya
        root.addView(row(
            btn("⏪", textSize = 18f, action = key("REWIND")),
            btn("▶", textSize = 18f, action = key("PLAY")),
            btn("⏸", textSize = 18f, action = key("PAUSE")),
            btn("⏹", textSize = 18f, action = key("STOP")),
            btn("⏩", textSize = 18f, action = key("FASTFORWARD")),
            height = 48
        ))

        // Renkli tuşlar
        root.addView(row(
            btn("", Color.parseColor("#C62828"), radius = 8f, action = key("RED")),
            btn("", Color.parseColor("#2E7D32"), radius = 8f, action = key("GREEN")),
            btn("", Color.parseColor("#F9A825"), radius = 8f, action = key("YELLOW")),
            btn("", Color.parseColor("#1565C0"), radius = 8f, action = key("BLUE")),
            height = 22
        ))

        root.addView(TextView(this).apply {
            text = "Hazırlayan: Önsel"; setTextColor(Color.parseColor("#4B515C")); textSize = 11f; gravity = Gravity.CENTER
            setPadding(0, dp(10), 0, 0)
        })
        return scroll
    }

    private fun buildDpad(): View {
        val frame = FrameLayout(this)
        val size = dp(262)
        val ring = FrameLayout(this).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(C_BTN) }
        }
        frame.addView(ring, FrameLayout.LayoutParams(size, size, Gravity.CENTER))

        fun arrow(t: String, g: Int, k: String): Button {
            val b = btn(t, Color.TRANSPARENT, 26f, 40f, repeat = true, action = key(k))
            b.setTextColor(C_TXT)
            ring.addView(b, FrameLayout.LayoutParams(dp(84), dp(84), g))
            return b
        }
        arrow("▲", Gravity.TOP or Gravity.CENTER_HORIZONTAL, "UP")
        arrow("▼", Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL, "DOWN")
        arrow("◀", Gravity.START or Gravity.CENTER_VERTICAL, "LEFT")
        arrow("▶", Gravity.END or Gravity.CENTER_VERTICAL, "RIGHT")

        val ok = btn("OK", C_BTN2, 18f, 60f, action = key("ENTER"))
        ok.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(C_BTN2) }
        ok.typeface = Typeface.DEFAULT_BOLD
        ring.addView(ok, FrameLayout.LayoutParams(dp(98), dp(98), Gravity.CENTER))
        return frame
    }

    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()

    private fun dialog() = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)

    // ---------------- güç ----------------

    private fun power() {
        if (client.state == WebOsClient.State.CONNECTED) {
            client.powerOff()
            return
        }
        val h = prefs.getString("host", null)
        if (h == null) { showTvDialog(); return }
        val mac = prefs.getString("mac_$h", null)
        if (mac == null) {
            toast("MAC bilinmiyor. TV açıkken bir kez bağlan, ya da TV menüsünden MAC gir.")
            return
        }
        setStatus(Color.parseColor("#F59E0B"), "TV açılıyor…")
        Thread {
            Net.wake(this, mac, h)
            ui.post {
                wakeTries = 1
                client.disconnect()
                ui.postDelayed({ connectSaved() }, 1500)
            }
        }.start()
    }

    // ---------------- TV seçimi ----------------

    private fun showTvDialog() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), 0) }
        val info = TextView(this).apply { setTextColor(C_DIM); text = "Ağda LG TV aranıyor…"; textSize = 14f }
        box.addView(info)
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        box.addView(list)

        val ipEdit = EditText(this).apply {
            hint = "Elle IP (örn. 192.168.1.40)"; inputType = InputType.TYPE_CLASS_PHONE
            setText(prefs.getString("host", "")); setTextColor(C_TXT); setHintTextColor(C_DIM)
        }
        box.addView(ipEdit)
        val cur = prefs.getString("host", null)
        val macEdit = EditText(this).apply {
            hint = "MAC (açmak için, otomatik dolar)"; setTextColor(C_TXT); setHintTextColor(C_DIM)
            setText(if (cur != null) prefs.getString("mac_$cur", "") else "")
        }
        box.addView(macEdit)

        val d = dialog().setTitle("Televizyon").setView(box)
            .setPositiveButton("Bağlan") { _, _ ->
                val ip = ipEdit.text.toString().trim()
                if (ip.isNotEmpty()) select(ip, if (ip == cur) prefs.getString("name", null) else null, macEdit.text.toString().trim())
            }
            .setNeutralButton("Yeniden eşleştir") { _, _ ->
                val ip = ipEdit.text.toString().trim().ifEmpty { cur ?: "" }
                if (ip.isNotEmpty()) {
                    prefs.edit().remove("key_$ip").apply()
                    select(ip, prefs.getString("name", null), macEdit.text.toString().trim())
                }
            }
            .setNegativeButton("Kapat", null)
            .create()
        d.show()

        Thread {
            val tvs = Net.discover(this)
            ui.post {
                if (!d.isShowing) return@post
                info.text = if (tvs.isEmpty()) "TV bulunamadı. Aynı Wi-Fi'de mi? IP'yi elle gir." else "Bulunanlar (dokun):"
                for (tv in tvs) {
                    list.addView(btn("${tv.name}\n${tv.ip}", C_BTN2, 14f) {
                        d.dismiss()
                        select(tv.ip, tv.name, macEdit.text.toString().trim().takeIf { tv.ip == cur } ?: "")
                    }, lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(64), m = 4))
                }
            }
        }.start()
    }

    private fun select(ip: String, name: String?, mac: String) {
        val e = prefs.edit().putString("host", ip).putString("name", name ?: "LG TV ($ip)")
        if (mac.length >= 12) e.putString("mac_$ip", mac)
        e.apply()
        client.connect(ip, prefs.getString("key_$ip", null))
    }

    // ---------------- listeler ----------------

    private fun pickList(title: String, items: List<Pair<String, String>>, onPick: (String) -> Unit) {
        if (items.isEmpty()) { toast("Liste alınamadı"); return }
        dialog().setTitle(title)
            .setItems(items.map { it.second }.toTypedArray()) { _, i -> onPick(items[i].first) }
            .setNegativeButton("Kapat", null).show()
    }

    private fun showApps() = client.listApps { pickList("Uygulamalar", it) { id -> client.launch(id) } }

    private fun showInputs() = client.listInputs { list ->
        pickList("Kaynak", list) { id ->
            if (id.startsWith("app:")) client.launch(id.removePrefix("app:")) else client.switchInput(id)
        }
    }

    private fun showVolume() {
        val sb = SeekBar(this).apply { max = 100; progress = volume.coerceAtLeast(0); setPadding(dp(24), dp(24), dp(24), dp(24)) }
        val d = dialog().setTitle("Ses: ${sb.progress}").setView(sb).setPositiveButton("Tamam", null).create()
        sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                d.setTitle("Ses: $p"); if (fromUser) client.setVolume(p)
            }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
        d.show()
    }

    // ---------------- klavye ----------------

    private fun showKeyboard() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), 0) }
        box.addView(TextView(this).apply {
            text = "TV'de bir arama/yazı kutusu açıkken yaz, anında gider."
            setTextColor(C_DIM); textSize = 13f
        })
        val edit = EditText(this).apply { setTextColor(C_TXT); hint = "Yaz…"; setHintTextColor(C_DIM) }
        box.addView(edit)
        var last = ""
        edit.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val now = s?.toString() ?: ""
                var p = 0
                while (p < now.length && p < last.length && now[p] == last[p]) p++
                val del = last.length - p
                if (del > 0) client.deleteChars(del)
                if (now.length > p) client.insertText(now.substring(p))
                last = now
            }
        })
        val d = dialog().setTitle("Klavye").setView(box)
            .setPositiveButton("Enter") { _, _ -> client.sendEnter() }
            .setNegativeButton("Kapat", null)
            .create()
        d.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        d.show()
        edit.requestFocus()
    }

    // ---------------- numaralar ----------------

    private fun showNumpad() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(8), dp(12), dp(8)) }
        val keys = listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf("-", "0", "OK"))
        for (r in keys) {
            box.addView(row(*r.map { k ->
                btn(k, C_BTN2, 20f) {
                    client.button(when (k) { "-" -> "DASH"; "OK" -> "ENTER"; else -> k })
                }
            }.toTypedArray(), height = 58))
        }
        box.addView(row(
            btn("Liste", C_BTN2, 14f) { client.button("LIST") },
            btn("Bilgi", C_BTN2, 14f) { client.button("INFO") },
            btn("Rehber", C_BTN2, 14f) { client.button("GUIDE") },
            height = 46
        ))
        dialog().setView(box).setNegativeButton("Kapat", null).show()
    }

    // ---------------- touchpad ----------------

    private fun showTouchpad() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(12), dp(12), dp(4)) }
        val pad = TouchPad(this)
        box.addView(pad, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(340)))
        box.addView(row(
            btn("↩ Geri", C_BTN2, 14f) { client.button("BACK") },
            btn("⌂ Ana", C_BTN2, 14f) { client.button("HOME") },
            btn("OK", C_BTN2, 14f) { client.button("ENTER") },
            height = 48
        ))
        dialog().setView(box).setNegativeButton("Kapat", null).show()
    }

    private inner class TouchPad(ctx: Context) : View(ctx) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = C_DIM; textSize = dp(14).toFloat(); textAlign = Paint.Align.CENTER }
        private var lx = 0f
        private var ly = 0f
        private var downT = 0L
        private var moved = 0f
        private var accX = 0f
        private var accY = 0f
        private var multi = false

        init { background = bg(C_BTN, 18f) }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            canvas.drawText("Kaydır: imleç · Dokun: tıkla · 2 parmak: kaydırma", width / 2f, height / 2f, paint)
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    lx = e.x; ly = e.y; downT = System.currentTimeMillis(); moved = 0f; multi = false
                    accX = 0f; accY = 0f
                }
                MotionEvent.ACTION_POINTER_DOWN -> { multi = true; lx = e.getX(0); ly = e.getY(0) }
                MotionEvent.ACTION_MOVE -> {
                    val x = e.getX(0); val y = e.getY(0)
                    val dx = x - lx; val dy = y - ly
                    lx = x; ly = y
                    moved += abs(dx) + abs(dy)
                    if (multi || e.pointerCount > 1) {
                        accY += dy
                        if (abs(accY) > 30) {
                            client.scroll(0, if (accY > 0) -1 else 1)
                            accY = 0f
                        }
                    } else {
                        accX += dx * 1.4f; accY += dy * 1.4f
                        val ix = accX.toInt(); val iy = accY.toInt()
                        if (ix != 0 || iy != 0) {
                            client.move(ix, iy)
                            accX -= ix; accY -= iy
                        }
                    }
                }
                MotionEvent.ACTION_UP -> {
                    if (!multi && moved < dp(10) && System.currentTimeMillis() - downT < 250) {
                        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        client.click()
                    }
                }
            }
            return true
        }
    }
}

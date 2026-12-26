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
import android.content.ActivityNotFoundException
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.speech.RecognizerIntent
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

private const val REQ_VOICE = 42
private val TR = Locale("tr", "TR")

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
                pendingKey?.let { k -> pendingKey = null; ui.postDelayed({ client.button(k) }, 300) }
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
        for (v in views) r.addView(v, LinearLayout.LayoutParams(0, dp(height), 1f).apply { setMargins(dp(5), dp(4), dp(5), dp(4)) })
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

    private var pendingKey: String? = null

    private fun key(name: String): () -> Unit = {
        if (client.state == WebOsClient.State.CONNECTED) client.button(name)
        else if (prefs.getString("host", null) == null) need()
        else {
            // bağlantı kopmuşsa kendini yeniden bağlar, tuşu bağlanınca gönderir
            pendingKey = name
            setStatus(Color.parseColor("#F59E0B"), "Bağlanıyor…")
            client.disconnect(); connectSaved()
        }
    }

    private fun buildUi(): View {
        val scroll = ScrollView(this)
        scroll.setBackgroundColor(C_BG)
        scroll.isFillViewport = true
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(dp(12), dp(6), dp(12), dp(6))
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
        top.addView(btn("", C_ACC, 22f, 22f, onLong = { if (need()) { client.screenOff(); toast("Ekran kapatıldı") } }) { power() }.apply {
            foreground = this@MainActivity.getDrawable(R.drawable.ic_power); foregroundGravity = Gravity.CENTER; contentDescription = "Güç"
        },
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
        // Yükseklik: diğer satırlardan kalan boşluk; böylece her şey tek ekrana sığar
        root.addView(buildDpad(), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply {
            setMargins(0, dp(4), 0, dp(4))
        })

        root.addView(row(
            btn("↩  Geri", onLong = key("EXIT"), action = key("BACK")),
            btn("⌂  Ana", action = key("HOME")),
            btn("Çıkış", action = key("EXIT"))
        ))

        root.addView(row(
            btn("🎤  Sesli komut", C_ACC, 15f) { if (need()) startVoice() },
            btn("✋  Hava fare", C_BTN2, 15f) { if (need()) showAirMouse() },
            height = 54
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
            setPadding(0, dp(2), 0, 0)
        })
        return scroll
    }

    private fun buildDpad(): View {
        val ring = FrameLayout(this).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(C_BTN) }
        }

        val arrows = ArrayList<View>()
        fun arrow(t: String, g: Int, k: String): Button {
            val b = btn(t, Color.TRANSPARENT, 26f, 40f, repeat = true, action = key(k))
            b.setTextColor(C_TXT)
            ring.addView(b, FrameLayout.LayoutParams(0, 0, g))
            arrows.add(b)
            return b
        }
        arrow("▲", Gravity.TOP or Gravity.CENTER_HORIZONTAL, "UP")
        arrow("▼", Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL, "DOWN")
        // ◀ ▶ bazı telefonlarda emoji çıkıyor; ▲ döndürülerek kullanılıyor
        arrow("▲", Gravity.START or Gravity.CENTER_VERTICAL, "LEFT").rotation = -90f
        arrow("▲", Gravity.END or Gravity.CENTER_VERTICAL, "RIGHT").rotation = 90f

        val ok = btn("OK", C_BTN2, 18f, 60f, action = key("ENTER"))
        ok.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(C_BTN2) }
        ok.typeface = Typeface.DEFAULT_BOLD
        ring.addView(ok, FrameLayout.LayoutParams(0, 0, Gravity.CENTER))

        // Daire, verilen alana göre 180–262dp arasında kendini ölçekler
        val frame = object : FrameLayout(this) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val w = MeasureSpec.getSize(widthMeasureSpec)
                val h = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY)
                    MeasureSpec.getSize(heightMeasureSpec) else dp(180)
                val size = minOf(w, h, dp(262))
                ring.layoutParams.apply { width = size; height = size }
                for (a in arrows) a.layoutParams.apply { width = size * 32 / 100; height = width }
                ok.layoutParams.apply { width = size * 37 / 100; height = width }
                super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY))
            }
        }
        frame.addView(ring, FrameLayout.LayoutParams(0, 0, Gravity.CENTER))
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

    // ---------------- sesli komut ----------------

    private fun startVoice() {
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "tr-TR")
            .putExtra(RecognizerIntent.EXTRA_PROMPT, "Komut söyle (örn. \"Netflix aç\", \"ses 15\")")
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(i, REQ_VOICE)
        } catch (e: ActivityNotFoundException) {
            toast("Telefonda konuşma tanıma yok (Google uygulaması gerekli)")
        }
    }

    @Deprecated("Activity API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_VOICE || resultCode != RESULT_OK) return
        val text = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull() ?: return
        // onStart bağlantıyı yeniden kuruyor; kayıt bitene kadar bekle
        runWhenConnected(0) { handleVoice(text) }
    }

    private fun runWhenConnected(tries: Int, job: () -> Unit) {
        if (client.state == WebOsClient.State.CONNECTED) job()
        else if (tries < 20) ui.postDelayed({ runWhenConnected(tries + 1, job) }, 250)
        else toast("TV'ye bağlanılamadı")
    }

    private fun norm(s: String) = s.lowercase(TR)
        .replace('ı', 'i').replace('ğ', 'g').replace('ü', 'u').replace('ş', 's')
        .replace('ö', 'o').replace('ç', 'c').replace(Regex("[^a-z0-9]"), "")

    private fun repeatKey(name: String, times: Int, gap: Long = 140) {
        for (k in 0 until times) ui.postDelayed({ client.button(name) }, k * gap)
    }

    private fun handleVoice(raw: String) {
        val t = raw.lowercase(TR).trim()
        toast("🎤 \"$raw\"")
        val num = Regex("\\d+").find(t)?.value?.toIntOrNull()
        fun has(vararg w: String) = w.any { t.contains(it) }

        when {
            has("ileri sar") -> client.button("FASTFORWARD")
            has("geri sar") -> client.button("REWIND")
            has("ekranı kapat") -> client.screenOff()
            t == "kapat" || (has("kapat") && has("televizyon", "tv", "kendini")) -> client.powerOff()
            has("sessiz", "sesi kapat", "sesi kes") -> client.setMute(true)
            has("ses") && num != null -> client.setVolume(num.coerceIn(0, 100))
            has("sesi aç") && muted -> client.setMute(false)
            has("sesi artır", "sesi yükselt", "sesi aç", "sesi arttır") -> repeatKey("VOLUMEUP", 5)
            has("sesi azalt", "sesi kıs", "sesi düşür") -> repeatKey("VOLUMEDOWN", 5)
            has("hdmi") -> client.launch("com.webos.app.hdmi" + (num ?: 1))
            has("kanal") && num != null -> {
                val d = num.toString()
                d.forEachIndexed { k, c -> ui.postDelayed({ client.button(c.toString()) }, k * 180L) }
                ui.postDelayed({ client.button("ENTER") }, d.length * 180L + 200)
            }
            has("kanal") && has("yukarı", "sonraki", "ileri", "artır") -> client.button("CHANNELUP")
            has("kanal") && has("aşağı", "önceki", "azalt") -> client.button("CHANNELDOWN")
            has("canlı tv", "canlı yayın", "televizyon izle") -> client.launch("com.webos.app.livetv")
            has("ana ekran", "ana sayfa", "ana menü") -> client.button("HOME")
            t == "geri" || has("geri dön", "geri git") -> client.button("BACK")
            t == "tamam" || t == "seç" || t == "ok" -> client.button("ENTER")
            has("duraklat", "durdur", "beklet") -> client.button("PAUSE")
            has("oynat", "devam et", "başlat") && !has(" aç") -> client.button("PLAY")
            has("ayarlar") -> client.button("MENU")
            t.endsWith(" ara") -> {
                val q = raw.trim().dropLast(4).trim()
                client.insertText(q)
                ui.postDelayed({ client.sendEnter() }, 400)
            }
            t.endsWith(" aç") || t.endsWith(" başlat") || t.endsWith(" uygulamasını aç") -> {
                val name = norm(t.removeSuffix(" aç").removeSuffix(" başlat").removeSuffix(" uygulamasını")
                    .removeSuffix("'yu").removeSuffix("'u").removeSuffix("'i").removeSuffix("'ı"))
                openApp(name, raw)
            }
            else -> openApp(norm(t), raw, dictate = true)
        }
    }

    /** Ada göre uygulama açar; bulamazsa (dictate ise) metni TV'ye yazar. */
    private fun openApp(name: String, raw: String, dictate: Boolean = false) {
        if (name.isEmpty()) return
        client.listApps { apps ->
            val hit = apps.firstOrNull { norm(it.second) == name }
                ?: apps.firstOrNull { norm(it.second).startsWith(name) }
                ?: apps.firstOrNull { name.length >= 3 && (norm(it.second).contains(name) || name.contains(norm(it.second))) }
            when {
                hit != null -> { client.launch(hit.first); toast("${hit.second} açılıyor") }
                dictate -> client.insertText(raw)
                else -> toast("\"$raw\" bulunamadı")
            }
        }
    }

    // ---------------- hava fare (jiroskop) ----------------

    private fun showAirMouse() {
        val sm = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val gyro = sm.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
        if (gyro == null) { toast("Telefonda jiroskop yok"); return }
        val grav = sm.getDefaultSensor(Sensor.TYPE_GRAVITY) ?: sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

        val g = floatArrayOf(0f, 0f, 9.8f)
        var active = false
        var lastTs = 0L
        var accX = 0f
        var accY = 0f
        var sens = prefs.getInt("gyro", 1600).toFloat()
        var sy = 0f
        var sp = 0f

        val listener = object : SensorEventListener {
            override fun onAccuracyChanged(s: Sensor?, a: Int) {}
            override fun onSensorChanged(e: SensorEvent) {
                if (e.sensor.type != Sensor.TYPE_GYROSCOPE) {
                    // basit alçak geçiren filtre
                    for (k in 0..2) g[k] = g[k] * 0.8f + e.values[k] * 0.2f
                    return
                }
                val ts = e.timestamp
                val dt = if (lastTs == 0L) 0f else (ts - lastTs) / 1e9f
                lastTs = ts
                if (!active || dt <= 0f || dt > 0.1f) { sy = 0f; sp = 0f; return }
                val gn = sqrt(g[0] * g[0] + g[1] * g[1] + g[2] * g[2]).coerceAtLeast(0.1f)
                // Telefon nasıl tutulursa tutulsun: dünya dikey eksenine göre dönüş = sağ/sol
                val yawRaw = (e.values[0] * g[0] + e.values[1] * g[1] + e.values[2] * g[2]) / gn
                // titremeyi yumuşat (EMA) + ölü bölge
                sy = sy * 0.6f + yawRaw * 0.4f
                sp = sp * 0.6f + e.values[0] * 0.4f
                val yaw = if (abs(sy) < 0.04f) 0f else sy
                val pitch = if (abs(sp) < 0.04f) 0f else sp
                accX += -yaw * dt * sens
                accY += -pitch * dt * sens
                val ix = accX.toInt(); val iy = accY.toInt()
                if (ix != 0 || iy != 0) {
                    client.move(ix, iy)
                    accX -= ix; accY -= iy
                }
            }
        }

        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(12), dp(12), dp(4)) }

        // AÇ/KAPA tuşu: açıkken telefonu oynatınca imleç hareket eder
        lateinit var toggle: Button
        fun paint() {
            toggle.text = if (active) "✋ Hava fare: AÇIK" else "✋ Hava fare: KAPALI"
            styleBtn(toggle, if (active) Color.parseColor("#16A34A") else C_BTN2, 18f)
        }
        toggle = btn("", C_BTN2, 17f) {
            active = !active
            accX = 0f; accY = 0f; sy = 0f; sp = 0f
            paint()
        }
        paint()
        box.addView(toggle, lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(60), m = 0))

        // Büyük tıklama alanı
        val pad = btn("TIKLA", C_BTN, 22f, 22f) { client.click() }
        pad.typeface = Typeface.DEFAULT_BOLD
        // TIKLA + sağda tekerlek
        val clickRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        clickRow.addView(pad, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        clickRow.addView(Wheel(this), LinearLayout.LayoutParams(dp(68), ViewGroup.LayoutParams.MATCH_PARENT).apply { leftMargin = dp(10) })
        box.addView(clickRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(260)).apply { topMargin = dp(10) })

        box.addView(row(
            btn("↩ Geri", C_BTN2, 14f) { client.button("BACK") },
            btn("⌂ Ana", C_BTN2, 14f) { client.button("HOME") },
            btn("🎤", C_ACC, 16f) { startVoice() },
            height = 48
        ))

        box.addView(TextView(this).apply { text = "Hassasiyet"; setTextColor(C_DIM); textSize = 13f; setPadding(dp(4), dp(6), 0, 0) })
        box.addView(SeekBar(this).apply {
            max = 3500; progress = sens.toInt() - 500
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    sens = (p + 500).toFloat(); prefs.edit().putInt("gyro", p + 500).apply()
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        })

        val d = dialog().setView(box).setNegativeButton("Kapat", null).create()
        d.setOnDismissListener { sm.unregisterListener(listener) }
        sm.registerListener(listener, gyro, SensorManager.SENSOR_DELAY_GAME)
        if (grav != null) sm.registerListener(listener, grav, SensorManager.SENSOR_DELAY_GAME)
        d.show()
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

    /** Fare tekerleği: yukarı/aşağı sürükle → kaydır (her çentikte titreşim). */
    private inner class Wheel(ctx: Context) : View(ctx) {
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#3A414D"); strokeWidth = dp(2).toFloat() }
        private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = C_DIM; textSize = dp(16).toFloat(); textAlign = Paint.Align.CENTER }
        private val notch = dp(18).toFloat()
        private var ly = 0f
        private var acc = 0f
        private var offset = 0f

        init { background = bg(C_BTN, 22f) }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val pad = dp(34).toFloat()
            val x1 = width * 0.22f; val x2 = width * 0.78f
            var y = pad + (offset % notch + notch) % notch
            while (y < height - pad) {
                canvas.drawLine(x1, y, x2, y, line)
                y += notch
            }
            canvas.drawText("▲", width / 2f, dp(24).toFloat(), txt)
            canvas.drawText("▼", width / 2f, height - dp(12).toFloat(), txt)
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { ly = e.y; acc = 0f; background = bg(C_BTN2, 22f) }
                MotionEvent.ACTION_MOVE -> {
                    val dy = e.y - ly
                    ly = e.y
                    acc += dy; offset += dy
                    while (abs(acc) >= notch) {
                        val up = acc < 0
                        client.scroll(0, if (up) 1 else -1)
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        acc += if (up) notch else -notch
                    }
                    invalidate()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> background = bg(C_BTN, 22f)
            }
            return true
        }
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

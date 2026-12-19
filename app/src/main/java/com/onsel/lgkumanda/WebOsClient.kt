package com.onsel.lgkumanda

import android.os.Handler
import android.os.Looper
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/** LG webOS SSAP istemcisi (port 3001 wss, olmazsa 3000 ws). */
class WebOsClient(private val listener: Listener) {

    enum class State { DISCONNECTED, CONNECTING, WAIT_PROMPT, CONNECTED }

    interface Listener {
        fun onState(state: State, msg: String? = null)
        fun onClientKey(host: String, key: String)
        fun onVolume(volume: Int, muted: Boolean)
        fun onMac(host: String, mac: String)
    }

    private val main = Handler(Looper.getMainLooper())
    private val http: OkHttpClient = buildClient()
    private var ws: WebSocket? = null
    private var inputWs: WebSocket? = null
    private val ids = AtomicInteger(1)
    private val callbacks = HashMap<String, (JSONObject?) -> Unit>()
    private var useWss = true
    private var signed = true
    private var triedOther = false
    private var generation = 0

    var host: String? = null
        private set
    private var clientKey: String? = null
    var state = State.DISCONNECTED
        private set

    private fun buildClient(): OkHttpClient {
        val tm = object : X509TrustManager {
            override fun checkClientTrusted(c: Array<out X509Certificate>?, a: String?) {}
            override fun checkServerTrusted(c: Array<out X509Certificate>?, a: String?) {}
            override fun getAcceptedIssuers(): Array<X509Certificate> = arrayOf()
        }
        val ssl = SSLContext.getInstance("TLS")
        ssl.init(null, arrayOf<TrustManager>(tm), SecureRandom())
        return OkHttpClient.Builder()
            .sslSocketFactory(ssl.socketFactory, tm)
            .hostnameVerifier { _, _ -> true }
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.SECONDS)
            .pingInterval(15, TimeUnit.SECONDS)
            .build()
    }

    private fun setState(s: State, msg: String? = null) {
        state = s
        main.post { listener.onState(s, msg) }
    }

    fun connect(host: String, key: String?) {
        disconnect()
        this.host = host
        this.clientKey = key
        useWss = true
        signed = true
        triedOther = false
        open()
    }

    private fun open() {
        val h = host ?: return
        val gen = ++generation
        setState(State.CONNECTING)
        val url = if (useWss) "wss://$h:3001" else "ws://$h:3000"
        ws = http.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (gen != generation) return
                webSocket.send(registerMessage().toString())
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (gen != generation) return
                handle(text)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (gen != generation) return
                if (state != State.CONNECTED && !triedOther) {
                    triedOther = true
                    useWss = !useWss
                    main.post { if (gen == generation) open() }
                    return
                }
                closeInput()
                setState(State.DISCONNECTED, "Bağlantı yok: ${t.message ?: "hata"}")
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (gen != generation) return
                closeInput()
                setState(State.DISCONNECTED, "Bağlantı kapandı")
            }
        })
    }

    fun disconnect() {
        generation++
        closeInput()
        ws?.cancel()
        ws = null
        synchronized(callbacks) { callbacks.clear() }
        state = State.DISCONNECTED // sessiz: dinleyiciye bildirmez
    }

    private fun closeInput() {
        inputWs?.cancel()
        inputWs = null
        inputOpening = false
        pendingInput.clear()
    }

    private fun handle(text: String) {
        val msg = try { JSONObject(text) } catch (e: Exception) { return }
        val type = msg.optString("type")
        val id = msg.optString("id")
        val payload = msg.optJSONObject("payload")

        if (id == "register_0") {
            when (type) {
                "response" -> if (payload?.optString("pairingType") == "PROMPT")
                    setState(State.WAIT_PROMPT, "TV ekranında izin ver")
                "registered" -> {
                    val k = payload?.optString("client-key")
                    if (!k.isNullOrEmpty()) {
                        clientKey = k
                        val h = host
                        if (h != null) main.post { listener.onClientKey(h, k) }
                    }
                    setState(State.CONNECTED)
                    afterRegister()
                }
                "error" -> {
                    if (signed) {
                        // Yeni yazılımlar imzalı manifesti reddedebilir: imzasız dene
                        signed = false
                        ws?.send(registerMessage().toString())
                    } else {
                        setState(State.DISCONNECTED, "Eşleştirme reddedildi")
                        ws?.cancel()
                    }
                }
            }
            return
        }

        val cb = synchronized(callbacks) {
            if (id.startsWith("sub_")) callbacks[id] else callbacks.remove(id)
        }
        if (cb != null) main.post { cb(if (type == "error") null else payload) }
    }

    private fun afterRegister() {
        openInputSocket()
        subscribe("ssap://audio/getVolume") { p -> p?.let { parseVolume(it) } }
        request("ssap://com.webos.service.connectionmanager/getinfo") { p ->
            val h = host ?: return@request
            val mac = p?.optJSONObject("wiredInfo")?.optString("macAddress")?.takeIf { it.length >= 17 }
                ?: p?.optJSONObject("wifiInfo")?.optString("macAddress")?.takeIf { it.length >= 17 }
            if (mac != null) listener.onMac(h, mac)
        }
    }

    private fun parseVolume(p: JSONObject) {
        val vs = p.optJSONObject("volumeStatus")
        if (vs != null) {
            listener.onVolume(vs.optInt("volume", -1), vs.optBoolean("muteStatus", false))
        } else if (p.has("volume")) {
            listener.onVolume(p.optInt("volume", -1), p.optBoolean("muted", false))
        }
    }

    private fun openInputSocket() {
        val gen = generation
        request("ssap://com.webos.service.networkinput/getPointerInputSocket") { p ->
            var path = p?.optString("socketPath") ?: return@request
            if (path.isEmpty()) return@request
            if (useWss && path.startsWith("ws://")) {
                path = path.replaceFirst("ws://", "wss://").replace(":3000/", ":3001/")
            }
            connectInput(path, gen, true)
        }
    }

    private val pendingInput = java.util.Collections.synchronizedList(ArrayList<String>())
    @Volatile private var inputOpening = false

    private fun connectInput(path: String, gen: Int, allowFallback: Boolean) {
        inputOpening = true
        inputWs = http.newWebSocket(Request.Builder().url(path).build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (gen != generation) return
                inputOpening = false
                val list = synchronized(pendingInput) { ArrayList(pendingInput).also { pendingInput.clear() } }
                for (t in list) webSocket.send(t)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (gen != generation) return
                if (inputWs === webSocket) { inputWs = null; inputOpening = false }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                if (gen != generation) return
                if (inputWs === webSocket) { inputWs = null; inputOpening = false }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (gen != generation) return
                inputWs = null
                inputOpening = false
                if (allowFallback) {
                    inputOpening = true
                    val alt = if (path.startsWith("wss://"))
                        path.replaceFirst("wss://", "ws://").replace(":3001/", ":3000/")
                    else path.replaceFirst("ws://", "wss://").replace(":3000/", ":3001/")
                    main.post { if (gen == generation) connectInput(alt, gen, false) }
                }
            }
        })
    }

    private fun send(type: String, uri: String, payload: JSONObject?, id: String, cb: ((JSONObject?) -> Unit)?) {
        val w = ws ?: return
        if (cb != null) synchronized(callbacks) { callbacks[id] = cb }
        val m = JSONObject().put("id", id).put("type", type).put("uri", uri)
        m.put("payload", payload ?: JSONObject())
        w.send(m.toString())
    }

    fun request(uri: String, payload: JSONObject? = null, cb: ((JSONObject?) -> Unit)? = null) {
        if (state != State.CONNECTED) return
        send("request", uri, payload, "req_" + ids.getAndIncrement(), cb)
    }

    private fun subscribe(uri: String, cb: (JSONObject?) -> Unit) {
        send("subscribe", uri, null, "sub_" + ids.getAndIncrement(), cb)
    }

    // ---- işaretçi soketi ----
    private fun input(text: String): Boolean {
        val w = inputWs
        if (w != null && !inputOpening && w.send(text)) return true
        // Soket kapanmış (ör. başka telefon bağlandı): yeniden aç, tuşu sonra gönder
        if (state != State.CONNECTED) return false
        if (pendingInput.size < 20) pendingInput.add(text)
        if (!inputOpening) { inputWs = null; inputOpening = true; main.post { openInputSocket() } }
        return true
    }

    fun button(name: String) {
        if (!input("type:button\nname:$name\n\n")) {
            // Soket yoksa bazı tuşlar için SSAP yedeği
            when (name) {
                "VOLUMEUP" -> request("ssap://audio/volumeUp")
                "VOLUMEDOWN" -> request("ssap://audio/volumeDown")
                "CHANNELUP" -> request("ssap://tv/channelUp")
                "CHANNELDOWN" -> request("ssap://tv/channelDown")
                "PLAY" -> request("ssap://media.controls/play")
                "PAUSE" -> request("ssap://media.controls/pause")
                "STOP" -> request("ssap://media.controls/stop")
                "REWIND" -> request("ssap://media.controls/rewind")
                "FASTFORWARD" -> request("ssap://media.controls/fastForward")
            }
        }
    }

    fun move(dx: Int, dy: Int) { input("type:move\ndx:$dx\ndy:$dy\ndown:0\n\n") }
    fun click() { input("type:click\n\n") }
    fun scroll(dx: Int, dy: Int) { input("type:scroll\ndx:$dx\ndy:$dy\n\n") }

    // ---- komutlar ----
    fun powerOff() = request("ssap://system/turnOff")
    fun screenOff() = request("ssap://com.webos.service.tvpower/power/turnOffScreen", JSONObject().put("standbyMode", "active")) { r ->
        if (r == null) request("ssap://com.webos.service.tv.power/turnOffScreen", JSONObject().put("standbyMode", "active"))
    }
    fun setMute(m: Boolean) = request("ssap://audio/setMute", JSONObject().put("mute", m))
    fun setVolume(v: Int) = request("ssap://audio/setVolume", JSONObject().put("volume", v))
    fun insertText(t: String) = request("ssap://com.webos.service.ime/insertText", JSONObject().put("text", t).put("replace", 0))
    fun deleteChars(n: Int) = request("ssap://com.webos.service.ime/deleteCharacters", JSONObject().put("count", n))
    fun sendEnter() = request("ssap://com.webos.service.ime/sendEnterKey")
    fun launch(id: String) = request("ssap://system.launcher/launch", JSONObject().put("id", id))
    fun switchInput(id: String) = request("ssap://tv/switchInput", JSONObject().put("inputId", id))
    fun toast(t: String) = request("ssap://system.notifications/createToast", JSONObject().put("message", t))

    fun listApps(cb: (List<Pair<String, String>>) -> Unit) {
        request("ssap://com.webos.applicationManager/listLaunchPoints") { p ->
            cb(parseList(p?.optJSONArray("launchPoints"), "id", "title"))
        }
    }

    fun listInputs(cb: (List<Pair<String, String>>) -> Unit) {
        request("ssap://tv/getExternalInputList") { p ->
            val list = parseList(p?.optJSONArray("devices"), "id", "label")
            if (list.isNotEmpty()) cb(list)
            else listApps { apps ->
                val keys = listOf("hdmi", "livetv", "component", "composite", ".av")
                cb(apps.filter { a -> a.first.startsWith("com.webos.app.") && keys.any { a.first.contains(it) } }
                    .map { "app:" + it.first to it.second })
            }
        }
    }

    private fun parseList(arr: JSONArray?, idKey: String, nameKey: String): List<Pair<String, String>> {
        if (arr == null) return emptyList()
        val out = ArrayList<Pair<String, String>>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString(idKey)
            if (id.isEmpty()) continue
            out.add(id to o.optString(nameKey, id).ifEmpty { id })
        }
        return out.sortedBy { it.second.lowercase() }
    }

    private fun registerMessage(): JSONObject {
        val signedPerms = listOf(
            "TEST_SECURE", "CONTROL_INPUT_TEXT", "CONTROL_MOUSE_AND_KEYBOARD", "READ_INSTALLED_APPS",
            "READ_LGE_SDX", "READ_NOTIFICATIONS", "SEARCH", "WRITE_SETTINGS", "WRITE_NOTIFICATION_ALERT",
            "CONTROL_POWER", "READ_CURRENT_CHANNEL", "READ_RUNNING_APPS", "READ_UPDATE_INFO",
            "UPDATE_FROM_REMOTE_APP", "READ_LGE_TV_INPUT_EVENTS", "READ_TV_CURRENT_TIME"
        )
        val perms = listOf(
            "LAUNCH", "LAUNCH_WEBAPP", "APP_TO_APP", "CLOSE", "TEST_OPEN", "TEST_PROTECTED",
            "CONTROL_AUDIO", "CONTROL_DISPLAY", "CONTROL_INPUT_JOYSTICK", "CONTROL_INPUT_MEDIA_RECORDING",
            "CONTROL_INPUT_MEDIA_PLAYBACK", "CONTROL_INPUT_TV", "CONTROL_POWER", "CONTROL_TV_SCREEN",
            "READ_APP_STATUS", "READ_CURRENT_CHANNEL", "READ_INPUT_DEVICE_LIST", "READ_NETWORK_STATE",
            "READ_RUNNING_APPS", "READ_TV_CHANNEL_LIST", "WRITE_NOTIFICATION_TOAST", "READ_POWER_STATE",
            "READ_COUNTRY_INFO", "CONTROL_INPUT_TEXT", "CONTROL_MOUSE_AND_KEYBOARD", "READ_INSTALLED_APPS",
            "READ_SETTINGS"
        )
        val manifest = JSONObject().put("appVersion", "1.1").put("manifestVersion", 1)
        if (signed) {
            manifest.put("permissions", JSONArray(perms))
            manifest.put("signatures", JSONArray().put(JSONObject().put("signature", SIGNATURE).put("signatureVersion", 1)))
            manifest.put(
                "signed", JSONObject()
                    .put("appId", "com.lge.test")
                    .put("created", "20140509")
                    .put("localizedAppNames", JSONObject().put("", "LG Remote App").put("ko-KR", "리모컨 앱").put("zxx-XX", "ЛГ Rэмotэ AПП"))
                    .put("localizedVendorNames", JSONObject().put("", "LG Electronics"))
                    .put("permissions", JSONArray(signedPerms))
                    .put("serial", "2f930e2d2cfe083771f68e4fe7bb07")
                    .put("vendorId", "com.lge")
            )
        } else {
            manifest.put("permissions", JSONArray((perms + signedPerms).toSortedSet().toList()))
        }
        val payload = JSONObject()
            .put("forcePairing", false)
            .put("pairingType", "PROMPT")
            .put("manifest", manifest)
        clientKey?.let { payload.put("client-key", it) }
        return JSONObject().put("type", "register").put("id", "register_0").put("payload", payload)
    }

    companion object {
        private const val SIGNATURE =
            "eyJhbGdvcml0aG0iOiJSU0EtU0hBMjU2Iiwia2V5SWQiOiJ0ZXN0LXNpZ25pbm" +
            "ctY2VydCIsInNpZ25hdHVyZVZlcnNpb24iOjF9.hrVRgjCwXVvE2OOSpDZ58hR" +
            "+59aFNwYDyjQgKk3auukd7pcegmE2CzPCa0bJ0ZsRAcKkCTJrWo5iDzNhMBWRy" +
            "aMOv5zWSrthlf7G128qvIlpMT0YNY+n/FaOHE73uLrS/g7swl3/qH/BGFG2Hu4" +
            "RlL48eb3lLKqTt2xKHdCs6Cd4RMfJPYnzgvI4BNrFUKsjkcu+WD4OO2A27Pq1n" +
            "50cMchmcaXadJhGrOqH5YmHdOCj5NSHzJYrsW0HPlpuAx/ECMeIZYDh6RMqaFM" +
            "2DXzdKX9NmmyqzJ3o/0lkk/N97gfVRLW5hA29yeAwaCViZNCP8iC9aO0q9fQoj" +
            "oa7NQnAtw=="
    }
}

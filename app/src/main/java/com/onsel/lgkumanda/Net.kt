package com.onsel.lgkumanda

import android.content.Context
import android.net.wifi.WifiManager
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit

object Net {

    data class Tv(val ip: String, val name: String)

    /** SSDP ile ağdaki LG webOS TV'leri bulur (arka planda çağır). */
    fun discover(ctx: Context, timeoutMs: Int = 3000): List<Tv> {
        val wifi = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val lock = wifi.createMulticastLock("lgkumanda")
        lock.setReferenceCounted(false)
        lock.acquire()
        val found = LinkedHashMap<String, String?>()
        try {
            DatagramSocket().use { sock ->
                sock.broadcast = true
                sock.soTimeout = 400
                val targets = listOf(
                    "urn:lge-com:service:webos-second-screen:1",
                    "urn:schemas-upnp-org:device:MediaRenderer:1"
                )
                val group = InetAddress.getByName("239.255.255.250")
                repeat(2) {
                    for (st in targets) {
                        val msg = "M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\n" +
                                "MAN: \"ssdp:discover\"\r\nMX: 2\r\nST: $st\r\n\r\n"
                        val b = msg.toByteArray()
                        sock.send(DatagramPacket(b, b.size, group, 1900))
                    }
                }
                val end = System.currentTimeMillis() + timeoutMs
                val buf = ByteArray(4096)
                while (System.currentTimeMillis() < end) {
                    val p = DatagramPacket(buf, buf.size)
                    try {
                        sock.receive(p)
                    } catch (e: SocketTimeoutException) {
                        continue
                    }
                    val text = String(p.data, 0, p.length)
                    val low = text.lowercase()
                    if (!(low.contains("webos") || low.contains("lge") || low.contains("lg electronics"))) continue
                    val ip = p.address.hostAddress ?: continue
                    if (!found.containsKey(ip)) {
                        val loc = text.lines().firstOrNull { it.lowercase().startsWith("location:") }
                            ?.substringAfter(":")?.trim()
                        found[ip] = loc
                    }
                }
            }
        } catch (_: Exception) {
        } finally {
            lock.release()
        }
        val http = OkHttpClient.Builder().connectTimeout(1500, TimeUnit.MILLISECONDS)
            .readTimeout(1500, TimeUnit.MILLISECONDS).build()
        return found.map { (ip, loc) ->
            var name = "LG TV"
            if (loc != null) try {
                http.newCall(Request.Builder().url(loc).build()).execute().use { r ->
                    val body = r.body?.string() ?: ""
                    Regex("<friendlyName>(.*?)</friendlyName>").find(body)?.groupValues?.get(1)
                        ?.let { if (it.isNotBlank()) name = it }
                }
            } catch (_: Exception) {}
            Tv(ip, name)
        }
    }

    /** Wake-on-LAN sihirli paketi (arka planda çağır). */
    fun wake(ctx: Context, mac: String, tvIp: String?) {
        val hex = mac.replace(":", "").replace("-", "")
        if (hex.length != 12) return
        val macBytes = ByteArray(6) { i -> hex.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
        val packet = ByteArray(102)
        for (i in 0 until 6) packet[i] = 0xFF.toByte()
        for (i in 1..16) System.arraycopy(macBytes, 0, packet, i * 6, 6)

        val targets = ArrayList<InetAddress>()
        targets.add(InetAddress.getByName("255.255.255.255"))
        try {
            val wifi = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            @Suppress("DEPRECATION")
            val dhcp = wifi.dhcpInfo
            if (dhcp != null && dhcp.ipAddress != 0) {
                val bc = (dhcp.ipAddress and dhcp.netmask) or dhcp.netmask.inv()
                val b = ByteArray(4) { k -> (bc shr (k * 8) and 0xFF).toByte() }
                targets.add(InetAddress.getByAddress(b))
            }
        } catch (_: Exception) {}
        if (tvIp != null) {
            val parts = tvIp.split(".")
            if (parts.size == 4) try {
                targets.add(InetAddress.getByName("${parts[0]}.${parts[1]}.${parts[2]}.255"))
            } catch (_: Exception) {}
        }
        try {
            DatagramSocket().use { s ->
                s.broadcast = true
                repeat(3) {
                    for (t in targets) for (port in intArrayOf(9, 7)) {
                        try { s.send(DatagramPacket(packet, packet.size, t, port)) } catch (_: Exception) {}
                    }
                    Thread.sleep(100)
                }
            }
        } catch (_: Exception) {}
    }
}

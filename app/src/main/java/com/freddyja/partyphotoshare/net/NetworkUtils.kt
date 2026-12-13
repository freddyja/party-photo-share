package com.freddyja.partyphotoshare.net

import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.Locale

enum class NetworkKind(val label: String) {
    WIFI("Local Wi-Fi"),
    HOTSPOT("Hotspot"),
    OTHER("Local network"),
}

data class LocalAddress(val ip: String, val interfaceName: String, val kind: NetworkKind)

/** Finds the phone's LAN IPv4 on Wi-Fi or its own hotspot (never cellular). */
object NetworkUtils {
    private val excludedPrefixes = listOf(
        "lo", "rmnet", "ccmni", "pdp", "v4-", "clat", "tun", "ppp", "dummy", "ip6tnl", "sit", "seth", "ims",
    )

    fun findLocalAddress(): LocalAddress? {
        val candidates = mutableListOf<Pair<LocalAddress, Int>>()
        val interfaces = try {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
        } catch (e: Exception) {
            emptyList()
        }
        for (ni in interfaces) {
            val usable = try { ni.isUp && !ni.isLoopback } catch (e: Exception) { false }
            if (!usable) continue
            val name = ni.name.lowercase(Locale.US)
            if (excludedPrefixes.any { name.startsWith(it) }) continue
            val kind = kindFor(name)
            for (addr in ni.inetAddresses.toList()) {
                if (addr !is Inet4Address || addr.isLoopbackAddress || addr.isLinkLocalAddress) continue
                val ip = addr.hostAddress ?: continue
                var score = when (kind) {
                    NetworkKind.WIFI -> 0
                    NetworkKind.HOTSPOT -> 1
                    NetworkKind.OTHER -> 3
                }
                if (!addr.isSiteLocalAddress) score += 10
                candidates += LocalAddress(ip, ni.name, kind) to score
            }
        }
        return candidates.minByOrNull { it.second }?.first
    }

    fun kindFor(name: String): NetworkKind = when {
        name.startsWith("ap") || name.startsWith("swlan") || name.startsWith("softap") ||
            name.contains("hotspot") -> NetworkKind.HOTSPOT
        name.startsWith("wlan") || name.startsWith("wifi") || name.startsWith("eth") -> NetworkKind.WIFI
        else -> NetworkKind.OTHER
    }
}

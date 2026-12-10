package com.offlinegpt.app.standalone.utils

import okhttp3.Interceptor
import java.io.IOException
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
import java.net.URL

/**
 * Central transport security guards for outbound HTTP(S) connections.
 *
 * - Public internet hosts MUST use HTTPS (cleartext HTTP is blocked on initial requests and redirects).
 * - Cleartext HTTP is permitted ONLY for explicitly verified loopback / RFC-1918 LAN / `.local`
 *   hosts (e.g. Ollama, LM Studio, llama-server) where the caller opts into LAN support.
 * - Redirect hops for public fetches (web search, link previews) are validated manually against
 *   both HTTPS and SSRF/private-IP rules.
 */
object NetworkTransportPolicy {

    /**
     * Strict check for loopback or RFC-1918 private LAN / mDNS `.local` hostnames.
     *
     * Parses IPv4 octets strictly so hostnames like `192.168.evil.com` are NEVER misclassified
     * as private LAN addresses. Cloud metadata (`169.254.x.x`) and `0.0.0.0` are excluded.
     */
    fun isLoopbackOrPrivateLanHost(rawHost: String?): Boolean {
        val host = rawHost
            ?.trim()
            ?.removePrefix("[")
            ?.removeSuffix("]")
            ?.lowercase()
            .orEmpty()
        if (host.isEmpty()) return false
        if (host == "localhost" || host == "::1" || host.endsWith(".local")) return true

        val ipv4 = parseStrictIpv4(host)
        if (ipv4 != null) {
            val a = ipv4[0]
            val b = ipv4[1]
            return when {
                a == 127 -> true // 127.0.0.0/8 loopback
                a == 10 -> true // 10.0.0.0/8 RFC-1918
                a == 172 && b in 16..31 -> true // 172.16.0.0/12 RFC-1918
                a == 192 && b == 168 -> true // 192.168.0.0/16 RFC-1918
                else -> false
            }
        }

        // IPv6 literals (unique-local fc00::/7, link-local fe80::/10)
        if (host.contains(':')) {
            if (host.startsWith("fc") || host.startsWith("fd") || host.startsWith("fe80:")) {
                return true
            }
            if (host == "0:0:0:0:0:0:0:1") return true
        }
        return false
    }

    /**
     * True when [rawHost] is a non-private, non-loopback hostname AND (when [resolveDns] is true)
     * none of its resolved IP addresses fall into loopback, RFC-1918, link-local, CGNAT, or
     * IPv6 unique-local ranges.
     */
    fun isPublicRoutableHost(rawHost: String?, resolveDns: Boolean = true): Boolean {
        val host = rawHost
            ?.trim()
            ?.removePrefix("[")
            ?.removeSuffix("]")
            ?.lowercase()
            .orEmpty()
        if (host.isEmpty()) return false
        if (host == "localhost" || host.endsWith(".localhost") || host.endsWith(".local")) return false
        if (host == "0.0.0.0" || host == "::" || host == "::1") return false
        if (isLoopbackOrPrivateLanHost(host)) return false

        val ipv4 = parseStrictIpv4(host)
        if (ipv4 != null) {
            return !isNonPublicIpv4(ipv4[0], ipv4[1])
        }
        if (!resolveDns) return true

        val addresses = try {
            InetAddress.getAllByName(host)
        } catch (_: Exception) {
            return false
        }
        if (addresses.isEmpty()) return false
        return addresses.none { isNonPublicAddress(it) }
    }

    fun isPublicHttpsUrl(rawUrl: String?, resolveDns: Boolean = true): Boolean {
        val trimmed = rawUrl?.trim().orEmpty()
        if (trimmed.isEmpty()) return false
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return false
        if (!uri.scheme.equals("https", ignoreCase = true)) return false
        if (!uri.userInfo.isNullOrEmpty()) return false
        return isPublicRoutableHost(uri.host, resolveDns = resolveDns)
    }

    /**
     * OkHttp interceptor that strictly requires HTTPS on every request (and every redirect hop
     * when attached as both application and network interceptor).
     */
    fun httpsOnlyInterceptor(): Interceptor = Interceptor { chain ->
        val request = chain.request()
        if (!request.url.isHttps) {
            throw IOException("Cleartext HTTP blocked by transport policy for ${request.url.host}")
        }
        chain.proceed(request)
    }

    /**
     * OkHttp interceptor that requires HTTPS for all public internet hosts while permitting
     * cleartext HTTP strictly for verified loopback / RFC-1918 LAN / `.local` hosts
     * (e.g. local Ollama, LM Studio, llama-server).
     */
    fun httpsOrPrivateLanInterceptor(): Interceptor = Interceptor { chain ->
        val request = chain.request()
        if (!request.url.isHttps && !isLoopbackOrPrivateLanHost(request.url.host)) {
            throw IOException(
                "Cleartext HTTP is only allowed for localhost or private LAN servers; " +
                    "use HTTPS for ${request.url.host}",
            )
        }
        chain.proceed(request)
    }

    /**
     * Opens an [HttpURLConnection] for a public HTTPS URL with manual redirect validation.
     *
     * Every initial URL and every redirect target is verified to be HTTPS and publicly routable
     * (blocking HTTP downgrades and SSRF redirects to `127.0.0.1` / private LAN).
     */
    fun openValidatedPublicHttpsConnection(
        initialUrl: String,
        connectTimeoutMs: Int = 5_000,
        readTimeoutMs: Int = 5_000,
        headers: Map<String, String> = emptyMap(),
        maxRedirects: Int = 3,
    ): HttpURLConnection? {
        var currentUrl = initialUrl.trim()
        repeat(maxRedirects + 1) { hop ->
            if (!isPublicHttpsUrl(currentUrl, resolveDns = true)) return null
            val connection = (URL(currentUrl).openConnection() as? HttpURLConnection) ?: return null
            connection.instanceFollowRedirects = false
            connection.connectTimeout = connectTimeoutMs
            connection.readTimeout = readTimeoutMs
            connection.requestMethod = "GET"
            headers.forEach { (k, v) -> connection.setRequestProperty(k, v) }

            val code = connection.responseCode
            if (code in setOf(301, 302, 303, 307, 308)) {
                val location = connection.getHeaderField("Location")?.trim().orEmpty()
                connection.disconnect()
                if (location.isEmpty() || hop >= maxRedirects) return null
                val resolved = runCatching { URI(currentUrl).resolve(location).toString() }.getOrNull()
                    ?: return null
                currentUrl = resolved
            } else {
                return connection
            }
        }
        return null
    }

    internal fun parseStrictIpv4(host: String): IntArray? {
        val parts = host.split('.')
        if (parts.size != 4) return null
        val out = IntArray(4)
        for (i in 0..3) {
            val p = parts[i]
            if (p.isEmpty() || p.length > 3 || !p.all { it.isDigit() }) return null
            val n = p.toIntOrNull() ?: return null
            if (n !in 0..255) return null
            out[i] = n
        }
        return out
    }

    private fun isNonPublicIpv4(a: Int, b: Int): Boolean = when {
        a == 0 -> true // 0.0.0.0/8
        a == 10 -> true // 10.0.0.0/8
        a == 100 && b in 64..127 -> true // 100.64.0.0/10 CGNAT
        a == 127 -> true // 127.0.0.0/8 loopback
        a == 169 && b == 254 -> true // 169.254.0.0/16 link-local / cloud metadata
        a == 172 && b in 16..31 -> true // 172.16.0.0/12
        a == 192 && b == 168 -> true // 192.168.0.0/16
        a >= 224 -> true // multicast / reserved
        else -> false
    }

    private fun isNonPublicAddress(addr: InetAddress): Boolean {
        if (addr.isAnyLocalAddress ||
            addr.isLoopbackAddress ||
            addr.isLinkLocalAddress ||
            addr.isSiteLocalAddress ||
            addr.isMulticastAddress
        ) {
            return true
        }
        if (addr is Inet4Address) {
            val bytes = addr.address
            if (bytes.size == 4) {
                val a = bytes[0].toInt() and 0xFF
                val b = bytes[1].toInt() and 0xFF
                if (isNonPublicIpv4(a, b)) return true
            }
        }
        if (addr is Inet6Address) {
            val bytes = addr.address
            if (bytes.size == 16) {
                val first = bytes[0].toInt() and 0xFF
                // Unique Local Addresses fc00::/7
                if ((first and 0xFE) == 0xFC) return true
                // IPv4-mapped IPv6 ::ffff:a.b.c.d
                val isV4Mapped = (0..9).all { bytes[it] == 0.toByte() } &&
                    bytes[10] == 0xFF.toByte() && bytes[11] == 0xFF.toByte()
                if (isV4Mapped) {
                    val a = bytes[12].toInt() and 0xFF
                    val b = bytes[13].toInt() and 0xFF
                    if (isNonPublicIpv4(a, b)) return true
                }
            }
        }
        return false
    }
}

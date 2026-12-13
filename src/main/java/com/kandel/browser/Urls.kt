package com.kandel.browser

import android.net.Uri

/** Turns what the person typed into a page address or a search address. */
object Urls {
    private val ipv4 = Regex("^\\d{1,3}(\\.\\d{1,3}){3}(:\\d+)?$")
    private val domain = Regex("^([\\p{L}\\p{N}-]+\\.)+([\\p{L}]{2,}|xn--[a-z0-9-]+)(:\\d+)?$")

    fun isWebUrl(value: String): Boolean =
        value.startsWith("http://", ignoreCase = true) || value.startsWith("https://", ignoreCase = true)

    private fun hostPart(text: String): String =
        text.substringBefore('/').substringBefore('?').substringBefore('#')

    private fun looksLikeHost(text: String): Boolean {
        if (text.any { it.isWhitespace() }) return false
        val host = hostPart(text)
        if (host.equals("localhost", ignoreCase = true) || host.startsWith("localhost:", ignoreCase = true)) return true
        return ipv4.matches(host) || domain.matches(host)
    }

    // Addresses on this phone or the home network have no https certificate
    private fun isLocal(text: String): Boolean {
        val host = hostPart(text).substringBefore(':')
        if (host.equals("localhost", ignoreCase = true)) return true
        if (!ipv4.matches(hostPart(text))) return host.endsWith(".local")
        val parts = host.split('.').map { it.toIntOrNull() ?: 0 }
        return parts[0] == 127 || parts[0] == 10 ||
            (parts[0] == 192 && parts[1] == 168) ||
            (parts[0] == 172 && parts[1] in 16..31)
    }

    fun searchUrl(engine: String, server: String, query: String): String {
        val q = Uri.encode(query)
        return when (engine) {
            "google" -> "https://www.google.com/search?q=$q"
            "duck" -> "https://duckduckgo.com/?q=$q"
            else -> server.trimEnd('/') + "/?q=" + q
        }
    }

    fun resolve(input: String, engine: String, server: String): String {
        val text = input.trim()
        if (text.isEmpty()) return server.trimEnd('/') + "/"
        if (isWebUrl(text)) return text
        if (looksLikeHost(text)) return (if (isLocal(text)) "http://" else "https://") + text
        return searchUrl(engine, server, text)
    }
}

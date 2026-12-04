package com.example.data

import android.net.Uri
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

data class ParsedPairingCredentials(
    val serverUrl: String,
    val token: String
)

/**
 * Parses server URL and Bearer Token from:
 * 1. Hash URLs: https://app.example/#url=https%3A%2F%2Fabc.trycloudflare.com&token=xyz
 * 2. Deep links: kikimora://pair?url=https://abc.trycloudflare.com&token=xyz
 * 3. Query URLs: https://abc.trycloudflare.com/?token=xyz
 * 4. Raw key-value or multiline terminal snippets copied from Cloudflare tunnel startup script.
 */
object PairingLinkParser {

    fun parse(rawInput: String?): ParsedPairingCredentials? {
        val text = rawInput?.trim().orEmpty()
        if (text.isBlank()) return null

        var extractedUrl: String? = null
        var extractedToken: String? = null

        // Strategy 1: Parse hash fragment and query string via Uri
        runCatching {
            val uri = Uri.parse(text)
            val fragment = uri.fragment
            if (!fragment.isNullOrBlank()) {
                val fragParams = parseKeyValues(fragment)
                extractedUrl = fragParams["url"] ?: fragParams["server"] ?: fragParams["server_url"]
                extractedToken = fragParams["token"] ?: fragParams["bearer"] ?: fragParams["auth"]
            }
            if (extractedUrl.isNullOrBlank() || extractedToken.isNullOrBlank()) {
                val query = uri.encodedQuery
                if (!query.isNullOrBlank()) {
                    val queryParams = parseKeyValues(query)
                    if (extractedUrl.isNullOrBlank()) {
                        extractedUrl = queryParams["url"] ?: queryParams["server"] ?: queryParams["server_url"]
                    }
                    if (extractedToken.isNullOrBlank()) {
                        extractedToken = queryParams["token"] ?: queryParams["bearer"] ?: queryParams["auth"]
                    }
                }
            }
            // If user pasted https://abc.trycloudflare.com/?token=xxx without explicit url param
            if (extractedUrl.isNullOrBlank() &&
                (uri.scheme.equals("http", ignoreCase = true) || uri.scheme.equals("https", ignoreCase = true)) &&
                !uri.host.isNullOrBlank()
            ) {
                val portPart = if (uri.port != -1) ":${uri.port}" else ""
                extractedUrl = "${uri.scheme}://${uri.host}$portPart"
            }
        }

        // Strategy 2: Bare key=value string like "url=https://...&token=..."
        if (extractedUrl.isNullOrBlank() || extractedToken.isNullOrBlank()) {
            val directParams = parseKeyValues(text.removePrefix("#").removePrefix("?"))
            if (extractedUrl.isNullOrBlank()) {
                extractedUrl = directParams["url"] ?: directParams["server"]
            }
            if (extractedToken.isNullOrBlank()) {
                extractedToken = directParams["token"] ?: directParams["bearer"]
            }
        }

        // Strategy 3: Regex extraction from multiline terminal text
        if (extractedUrl.isNullOrBlank()) {
            val urlRegex = Regex("""https?://[^\s#"'<>]+""")
            extractedUrl = urlRegex.find(text)?.value
        }
        if (extractedToken.isNullOrBlank()) {
            val tokenRegex = Regex("""(?i)(?:token|bearer)\s*[:=]\s*([^\s&#"']+)""")
            extractedToken = tokenRegex.find(text)?.groupValues?.getOrNull(1)
        }

        val normalizedUrl = normalizeServerUrl(extractedUrl ?: return null) ?: return null
        val cleanToken = extractedToken?.trim().orEmpty()
        return ParsedPairingCredentials(
            serverUrl = normalizedUrl,
            token = cleanToken
        )
    }

    fun normalizeServerUrl(raw: String): String? {
        val trimmed = raw.trim().trimEnd('/')
        if (trimmed.isBlank()) return null
        val lower = trimmed.lowercase()
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            return null
        }
        return runCatching {
            val uri = Uri.parse(trimmed)
            if (uri.host.isNullOrBlank()) null else trimmed
        }.getOrNull()
    }

    private fun parseKeyValues(segment: String): Map<String, String> {
        val result = mutableMapOf<String, String>()
        segment.split('&').forEach { pair ->
            val idx = pair.indexOf('=')
            if (idx > 0) {
                val key = decode(pair.substring(0, idx)).trim().lowercase()
                val value = decode(pair.substring(idx + 1)).trim()
                if (key.isNotEmpty() && value.isNotEmpty()) {
                    result[key] = value
                }
            }
        }
        return result
    }

    private fun decode(value: String): String {
        return runCatching {
            URLDecoder.decode(value, StandardCharsets.UTF_8.name())
        }.getOrDefault(value)
    }
}

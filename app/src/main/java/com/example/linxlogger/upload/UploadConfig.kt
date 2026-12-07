package com.example.linxlogger.upload

import java.net.URI
import java.security.MessageDigest

/**
 * What the user entered in Settings. Complete + valid ⇒ upload is on. Server address and user
 * name for now; M12a adds the InfluxDB fields (organisation, bucket, write token).
 */
data class UploadConfig(val serverUrl: String, val userName: String) {
    /** Identifies a config for "stop after a permanent error until the config changes" (hashed). */
    val fingerprint: String
        get() = MessageDigest.getInstance("SHA-256").digest("$serverUrl\n$userName".toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
}

/** Validation and normalisation of the Settings fields (pure, unit-tested). */
object UploadSettings {
    const val MAX_NAME = 32
    private val NAME = Regex("""[\p{L}\p{N} _-]{1,$MAX_NAME}""")

    fun userNameError(name: String): String? = when {
        name.isBlank() -> "Enter a user name"
        name.trim().length > MAX_NAME -> "At most $MAX_NAME characters"
        !NAME.matches(name.trim()) -> "Letters, digits, space, _ and - only"
        else -> null
    }

    /**
     * Normalised URL with a trailing slash, or an error. Without a scheme, `http://` is
     * assumed for home-network addresses and `https://` otherwise. Plain `http://` is
     * only accepted for private addresses — credentials would travel unencrypted.
     */
    fun normaliseUrl(input: String): Result<String> {
        var text = input.trim()
        if (text.isEmpty()) return Result.failure(IllegalArgumentException("Enter the server address"))
        if (!text.contains("://")) {
            val host = text.substringBefore('/').substringBefore(':')
            text = (if (isPrivateHost(host)) "http://" else "https://") + text
        }
        val uri = try { URI(text) } catch (e: Exception) {
            return Result.failure(IllegalArgumentException("Not a valid address"))
        }
        val scheme = uri.scheme?.lowercase()
        val host = uri.host ?: return Result.failure(IllegalArgumentException("Not a valid address"))
        if (scheme != "http" && scheme != "https") return Result.failure(IllegalArgumentException("Use http:// or https://"))
        if (scheme == "http" && !isPrivateHost(host)) {
            return Result.failure(IllegalArgumentException("Plain http:// only on the home network — use https://"))
        }
        if (uri.rawQuery != null || uri.rawFragment != null) {
            return Result.failure(IllegalArgumentException("Enter only the server address"))
        }
        val port = if (uri.port != -1) ":${uri.port}" else ""
        val path = (uri.rawPath ?: "").trimEnd('/')
        return Result.success("$scheme://${host.lowercase()}$port$path/")
    }

    /** Home-network addresses: RFC 1918, Tailscale (100.64/10), loopback, *.local, *.lan. */
    fun isPrivateHost(host: String): Boolean {
        val h = host.lowercase().trim('[', ']')
        if (h == "localhost" || h.endsWith(".local") || h.endsWith(".lan")) return true
        val parts = h.split('.').map { it.toIntOrNull() ?: return false }
        if (parts.size != 4 || parts.any { it !in 0..255 }) return false
        val (a, b) = parts
        return a == 10 || a == 127 || (a == 192 && b == 168) || (a == 172 && b in 16..31) || (a == 100 && b in 64..127)
    }

    /** Valid config or the first error per field (for the form). */
    fun validate(url: String, name: String): Pair<UploadConfig?, Map<String, String>> {
        val errors = mutableMapOf<String, String>()
        val normalised = normaliseUrl(url)
        normalised.exceptionOrNull()?.let { errors["url"] = it.message ?: "Invalid" }
        userNameError(name)?.let { errors["name"] = it }
        val config = if (errors.isEmpty()) UploadConfig(normalised.getOrThrow(), name.trim()) else null
        return config to errors
    }
}

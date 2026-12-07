package com.example.linxlogger.upload

import java.net.URI
import java.security.MessageDigest

/**
 * What the user entered in Settings › Server upload (M12a: InfluxDB 2.x). Complete + valid ⇒ upload is on.
 * [serverUrl] is normalised with a trailing slash; [token] is a bucket-scoped write token (never logged).
 */
data class UploadConfig(
    val serverUrl: String,
    val organisation: String,
    val bucket: String,
    val token: String,
    val userName: String,
) {
    /** Identifies a config for "stop after a permanent error until the config changes" (hashed — holds the token). */
    val fingerprint: String
        get() = MessageDigest.getInstance("SHA-256")
            .digest(listOf(serverUrl, organisation, bucket, token, userName).joinToString("\n").toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    /** Where the data goes: changing it means everything still on the phone is sent again. */
    fun sameTarget(other: UploadConfig?) =
        other != null && other.serverUrl == serverUrl && other.organisation == organisation && other.bucket == bucket

    /** Never print the token (data classes print every field). */
    override fun toString() = "UploadConfig($serverUrl, org=$organisation, bucket=$bucket, user=$userName)"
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

    fun organisationError(org: String): String? = when {
        org.isBlank() -> "Enter the organisation"
        org.trim().length > 64 -> "At most 64 characters"
        else -> null
    }

    fun bucketError(bucket: String): String? = when {
        bucket.isBlank() -> "Enter the bucket"
        bucket.trim().length > 64 -> "At most 64 characters"
        bucket.trim().startsWith("_") -> "Bucket names can't start with _"
        bucket.contains('"') -> "No quotes in the bucket name"
        else -> null
    }

    fun tokenError(token: String): String? = when {
        token.isBlank() -> "Enter the write token"
        token.trim().any { it.isWhitespace() || it.code < 0x21 || it.code > 0x7E } -> "The token contains invalid characters"
        else -> null
    }

    /** Valid config or the first error per field (for the form). Keys: url, org, bucket, token, name. */
    fun validate(url: String, org: String, bucket: String, token: String, name: String): Pair<UploadConfig?, Map<String, String>> {
        val errors = mutableMapOf<String, String>()
        val normalised = normaliseUrl(url)
        normalised.exceptionOrNull()?.let { errors["url"] = it.message ?: "Invalid" }
        organisationError(org)?.let { errors["org"] = it }
        bucketError(bucket)?.let { errors["bucket"] = it }
        tokenError(token)?.let { errors["token"] = it }
        userNameError(name)?.let { errors["name"] = it }
        val config = if (errors.isEmpty())
            UploadConfig(normalised.getOrThrow(), org.trim(), bucket.trim(), token.trim(), name.trim()) else null
        return config to errors
    }
}

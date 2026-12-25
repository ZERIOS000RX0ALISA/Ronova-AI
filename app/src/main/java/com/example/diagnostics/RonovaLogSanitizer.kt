package com.example.diagnostics

/**
 * Sanitizer for diagnostic log entries.
 * Ensures API keys, authorization tokens, personal credentials, and oversized prompts
 * are never written to disk or shown in logs.
 */
object RonovaLogSanitizer {

    private val API_KEY_REGEX = Regex("""sk-[a-zA-Z0-9_\-]{16,}""")
    private val ANTHROPIC_KEY_REGEX = Regex("""sk-ant-[a-zA-Z0-9_\-]{16,}""")
    private val BEARER_REGEX = Regex("""Bearer\s+[a-zA-Z0-9_\-\.]{8,}""", RegexOption.IGNORE_CASE)
    private val AUTH_HEADER_REGEX = Regex("""(authorization|api-key|x-api-key|token)[:=]\s*["']?(?!Bearer\b)[^"',\s]+["']?""", RegexOption.IGNORE_CASE)
    private val URL_QUERY_SECRET_REGEX = Regex("""([?&](key|api_key|token|secret|password)=)[^&\s]+""", RegexOption.IGNORE_CASE)

    /**
     * Sanitizes a log message string by masking secrets and capping length.
     */
    fun sanitize(input: String?): String {
        if (input.isNullOrBlank()) return ""

        var sanitized = input
            .replace(ANTHROPIC_KEY_REGEX, "sk-ant-***")
            .replace(API_KEY_REGEX, "sk-***")
            .replace(BEARER_REGEX, "Bearer ***")
            .replace(AUTH_HEADER_REGEX, "$1=***")
            .replace(URL_QUERY_SECRET_REGEX, "$1***")

        // Cap message length to 400 characters to prevent dumping huge prompts or responses
        if (sanitized.length > 400) {
            sanitized = sanitized.take(397) + "..."
        }

        return sanitized
    }

    /**
     * Sanitizes exception stack traces to safe, concise diagnostic lines.
     */
    fun sanitizeThrowable(throwable: Throwable, maxFrames: Int = 6): String {
        val exName = throwable.javaClass.simpleName
        val exMsg = sanitize(throwable.message ?: "No message")
        val frames = throwable.stackTrace.take(maxFrames).joinToString(" <- ") { frame ->
            "${frame.className.substringAfterLast('.')}.${frame.methodName}:${frame.lineNumber}"
        }
        return "$exName: $exMsg | Stack: $frames"
    }

    /**
     * Masks query parameters and user credentials in URLs for safe logging.
     */
    fun maskUrl(url: String?): String {
        if (url.isNullOrBlank()) return ""
        return try {
            val uri = java.net.URI(url)
            val scheme = uri.scheme ?: "http"
            val host = uri.host ?: "unknown"
            val port = if (uri.port != -1) ":${uri.port}" else ""
            val path = uri.path ?: ""
            "$scheme://$host$port$path"
        } catch (_: Exception) {
            sanitize(url)
        }
    }
}

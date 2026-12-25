package com.example.data.storage

/**
 * Pure-Kotlin JSON codec for persisting lightweight [StoredAttachment] metadata
 * descriptors alongside finalized blobs without external library or Android framework
 * coupling (ensuring identical behavior on Android API 24+ and host JVM tests).
 */
internal object AttachmentMetadataCodec {
    private const val FORMAT_VERSION = 1

    fun encode(metadata: StoredAttachment): String {
        val sb = StringBuilder(256)
        sb.append('{')
        sb.append("\"schemaVersion\":").append(FORMAT_VERSION).append(',')
        sb.append("\"attachmentId\":\"").append(escapeJson(metadata.attachmentId)).append("\",")
        sb.append("\"originalFileName\":\"").append(escapeJson(metadata.originalFileName)).append("\",")
        sb.append("\"mimeType\":\"").append(escapeJson(metadata.mimeType)).append("\",")
        sb.append("\"sizeBytes\":").append(metadata.sizeBytes).append(',')
        sb.append("\"storageRef\":\"").append(escapeJson(metadata.storageRef)).append("\",")
        sb.append("\"sha256\":\"").append(escapeJson(metadata.sha256)).append("\",")
        sb.append("\"createdAtEpochMs\":").append(metadata.createdAtEpochMs)
        sb.append('}')
        return sb.toString()
    }

    fun decode(rawJson: String): StoredAttachment? {
        val trimmed = rawJson.trim()
        if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) return null
        val fields = parseFlatJsonObject(trimmed) ?: return null

        val attachmentId = (fields["attachmentId"] as? String)?.takeIf { it.isNotEmpty() } ?: return null
        val originalFileName = (fields["originalFileName"] as? String)?.takeIf { it.isNotEmpty() } ?: return null
        val mimeType = (fields["mimeType"] as? String)?.takeIf { it.isNotEmpty() } ?: return null
        val sizeBytes = (fields["sizeBytes"] as? Long)?.takeIf { it >= 0L } ?: return null
        val storageRef = (fields["storageRef"] as? String)?.takeIf { it.isNotEmpty() } ?: return null
        val sha256 = (fields["sha256"] as? String)?.takeIf { it.length == 64 } ?: return null
        val createdAtEpochMs = (fields["createdAtEpochMs"] as? Long)?.takeIf { it >= 0L } ?: return null

        return StoredAttachment(
            attachmentId = attachmentId,
            originalFileName = originalFileName,
            mimeType = mimeType,
            sizeBytes = sizeBytes,
            storageRef = storageRef,
            sha256 = sha256,
            createdAtEpochMs = createdAtEpochMs
        )
    }

    private fun escapeJson(value: String): String {
        val sb = StringBuilder(value.length + 16)
        for (ch in value) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> {
                    if (ch.code < 0x20) {
                        sb.append(String.format("\\u%04x", ch.code))
                    } else {
                        sb.append(ch)
                    }
                }
            }
        }
        return sb.toString()
    }

    private fun parseFlatJsonObject(input: String): Map<String, Any>? {
        val result = LinkedHashMap<String, Any>()
        var idx = 0
        val len = input.length

        fun skipWhitespace() {
            while (idx < len && input[idx].isWhitespace()) idx++
        }

        fun readJsonString(): String? {
            if (idx >= len || input[idx] != '"') return null
            idx++ // opening quote
            val sb = StringBuilder()
            while (idx < len) {
                val ch = input[idx++]
                if (ch == '"') return sb.toString()
                if (ch == '\\') {
                    if (idx >= len) return null
                    when (val esc = input[idx++]) {
                        '"' -> sb.append('"')
                        '\\' -> sb.append('\\')
                        '/' -> sb.append('/')
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> {
                            if (idx + 4 > len) return null
                            val hex = input.substring(idx, idx + 4)
                            val code = hex.toIntOrNull(16) ?: return null
                            sb.append(code.toChar())
                            idx += 4
                        }
                        else -> return null
                    }
                } else {
                    sb.append(ch)
                }
            }
            return null
        }

        fun readJsonLong(): Long? {
            val start = idx
            if (idx < len && input[idx] == '-') idx++
            if (idx >= len || !input[idx].isDigit()) return null
            while (idx < len && input[idx].isDigit()) idx++
            return input.substring(start, idx).toLongOrNull()
        }

        skipWhitespace()
        if (idx >= len || input[idx] != '{') return null
        idx++
        skipWhitespace()
        if (idx < len && input[idx] == '}') return result

        while (idx < len) {
            skipWhitespace()
            val key = readJsonString() ?: return null
            skipWhitespace()
            if (idx >= len || input[idx] != ':') return null
            idx++
            skipWhitespace()
            if (idx >= len) return null

            val value: Any = when (input[idx]) {
                '"' -> readJsonString() ?: return null
                '-', in '0'..'9' -> readJsonLong() ?: return null
                else -> return null
            }
            result[key] = value
            skipWhitespace()
            if (idx >= len) return null
            when (input[idx]) {
                ',' -> idx++
                '}' -> {
                    idx++
                    skipWhitespace()
                    return if (idx == len) result else null
                }
                else -> return null
            }
        }
        return null
    }
}

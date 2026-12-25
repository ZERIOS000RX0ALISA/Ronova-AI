package com.example.data.local

import androidx.sqlite.db.SupportSQLiteDatabase
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.io.Reader
import java.io.StringReader
import java.util.UUID

/**
 * Thrown when a legacy Base64 payload contains invalid characters or malformed padding.
 */
internal class InvalidBase64PayloadException(message: String) : IOException(message)

/**
 * Pure-Kotlin streaming Base64 decoder that reads from a [Reader] in bounded chunks and emits
 * decoded binary bytes without ever allocating a full decoded [ByteArray] in memory.
 *
 * Supports optional `data:<mime>;base64,` prefixes, strips ASCII whitespace, accepts both
 * standard (`+`, `/`) and URL-safe (`-`, `_`) Base64 alphabets, and strictly rejects corrupt
 * characters or impossible lengths by throwing [InvalidBase64PayloadException].
 */
internal class StrictBase64InputStream(
    private val source: Reader
) : InputStream() {

    private val charBuf = CharArray(CHAR_BUFFER_SIZE)
    private var charPos = 0
    private var charLimit = 0
    private var sourceEof = false

    private val decodedBuf = ByteArray(DECODED_BUFFER_SIZE)
    private var decodedPos = 0
    private var decodedLimit = 0

    private val quartet = IntArray(4)
    private var quartetLen = 0
    private var paddingSeen = false
    private var headerChecked = false

    override fun read(): Int {
        val single = ByteArray(1)
        val n = read(single, 0, 1)
        return if (n == -1) -1 else single[0].toInt() and 0xFF
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        if (decodedPos >= decodedLimit) {
            if (!refillDecoded()) return -1
        }
        val available = decodedLimit - decodedPos
        val toCopy = minOf(len, available)
        System.arraycopy(decodedBuf, decodedPos, b, off, toCopy)
        decodedPos += toCopy
        return toCopy
    }

    override fun close() {
        source.close()
    }

    private fun refillDecoded(): Boolean {
        decodedPos = 0
        decodedLimit = 0

        if (!headerChecked) {
            stripOptionalDataUriPrefix()
            headerChecked = true
        }

        while (decodedLimit + 3 <= decodedBuf.size) {
            val ch = nextNonWhitespaceChar()
            if (ch == -1) {
                if (quartetLen != 0) {
                    throw InvalidBase64PayloadException(
                        "Truncated Base64 input: $quartetLen trailing characters"
                    )
                }
                break
            }

            if (ch == '='.code) {
                if (quartetLen < 2) {
                    throw InvalidBase64PayloadException("Unexpected '=' padding at quartet position $quartetLen")
                }
                paddingSeen = true
                quartet[quartetLen++] = PAD_SENTINEL
                if (quartetLen == 4) {
                    emitQuartet()
                }
                continue
            }

            if (paddingSeen) {
                throw InvalidBase64PayloadException("Unexpected data character after '=' padding")
            }

            val sextet = decodeChar(ch)
            if (sextet < 0) {
                throw InvalidBase64PayloadException("Invalid Base64 character code: $ch")
            }
            quartet[quartetLen++] = sextet
            if (quartetLen == 4) {
                emitQuartet()
            }
        }

        return decodedLimit > 0
    }

    private fun emitQuartet() {
        val c0 = quartet[0]
        val c1 = quartet[1]
        val c2 = quartet[2]
        val c3 = quartet[3]
        quartetLen = 0

        if (c0 < 0 || c1 < 0) {
            throw InvalidBase64PayloadException("Invalid leading padding in Base64 quartet")
        }

        decodedBuf[decodedLimit++] = ((c0 shl 2) or (c1 shr 4)).toByte()

        if (c2 == PAD_SENTINEL) {
            if (c3 != PAD_SENTINEL) {
                throw InvalidBase64PayloadException("Malformed Base64 double padding")
            }
            return
        }

        decodedBuf[decodedLimit++] = (((c1 and 0x0F) shl 4) or (c2 shr 2)).toByte()

        if (c3 != PAD_SENTINEL) {
            decodedBuf[decodedLimit++] = (((c2 and 0x03) shl 6) or c3).toByte()
        }
    }

    private fun stripOptionalDataUriPrefix() {
        if (!refillChars()) return
        // Skip leading whitespace
        while (charPos < charLimit && isAsciiWhitespace(charBuf[charPos].code)) {
            charPos++
            if (charPos >= charLimit && !refillChars()) return
        }
        // Compact remaining chars to start of charBuf if fewer than 5 remain so "data:" works across boundaries
        if (charLimit - charPos < 5 && !sourceEof) {
            val leftover = charLimit - charPos
            System.arraycopy(charBuf, charPos, charBuf, 0, leftover)
            charPos = 0
            val extra = source.read(charBuf, leftover, charBuf.size - leftover)
            if (extra > 0) {
                charLimit = leftover + extra
            } else {
                charLimit = leftover
                sourceEof = true
            }
        }
        val remaining = charLimit - charPos
        if (remaining >= 5 &&
            charBuf[charPos] == 'd' &&
            charBuf[charPos + 1] == 'a' &&
            charBuf[charPos + 2] == 't' &&
            charBuf[charPos + 3] == 'a' &&
            charBuf[charPos + 4] == ':'
        ) {
            var scanned = 0
            while (scanned < 128) {
                if (charPos >= charLimit && !refillChars()) {
                    throw InvalidBase64PayloadException("Unterminated data URI header in Base64 payload")
                }
                val c = charBuf[charPos++]
                scanned++
                if (c == ',') return
            }
            throw InvalidBase64PayloadException("Data URI prefix exceeded maximum header length")
        }
    }

    private fun nextNonWhitespaceChar(): Int {
        while (true) {
            if (charPos >= charLimit && !refillChars()) return -1
            val ch = charBuf[charPos++].code
            if (!isAsciiWhitespace(ch)) return ch
        }
    }

    private fun refillChars(): Boolean {
        if (sourceEof) return false
        charPos = 0
        val read = source.read(charBuf, 0, charBuf.size)
        if (read <= 0) {
            charLimit = 0
            sourceEof = true
            return false
        }
        charLimit = read
        return true
    }

    private fun isAsciiWhitespace(ch: Int): Boolean {
        return ch == ' '.code || ch == '\n'.code || ch == '\r'.code || ch == '\t'.code
    }

    private fun decodeChar(ch: Int): Int = when (ch) {
        in 'A'.code..'Z'.code -> ch - 'A'.code
        in 'a'.code..'z'.code -> ch - 'a'.code + 26
        in '0'.code..'9'.code -> ch - '0'.code + 52
        '+'.code, '-'.code -> 62
        '/'.code, '_'.code -> 63
        else -> -1
    }

    companion object {
        private const val CHAR_BUFFER_SIZE = 16 * 1024
        private const val DECODED_BUFFER_SIZE = 12 * 1024 // Multiple of 3
        private const val PAD_SENTINEL = -2
    }
}

/**
 * File-backed unescaped JSON text payload created incrementally with a fixed-size streaming buffer.
 * Guarantees that large legacy `base64Data`, `extractedText`, or nested `attachmentsJson` values
 * are NEVER materialized as full-size Strings in JVM heap memory.
 */
internal data class SpooledTextFile(
    val file: File,
    val charCount: Long,
    val hasNonWhitespace: Boolean
) : Closeable {
    override fun close() {
        if (file.exists()) {
            file.delete()
        }
    }
}

/**
 * Legacy Room v5 parsed models used strictly during [Migration5To6] conversion.
 *
 * Note: Binary/text attachment payloads are held strictly as file-backed [SpooledTextFile]
 * references (never as in-memory `String` or `ByteArray` payloads) and deleted deterministically
 * via [close].
 */
internal data class LegacyAttachmentRecord(
    val legacyId: String,
    val name: String,
    val mimeType: String,
    val declaredSizeBytes: Long,
    val uriString: String?,
    val base64Payload: SpooledTextFile? = null,
    val extractedTextPayload: SpooledTextFile? = null,
    val lineCount: Int? = null,
    val parseError: String? = null
) : Closeable {
    override fun close() {
        base64Payload?.close()
        extractedTextPayload?.close()
    }
}

internal data class LegacyAttachmentsParseResult(
    val attachments: List<LegacyAttachmentRecord>,
    val malformedError: String? = null,
    val elementErrors: List<String> = emptyList(),
    val maxMaterializedStringChars: Int = 0
) : Closeable {
    override fun close() {
        attachments.forEach { it.close() }
    }
}

internal data class LegacyQuestionVersionRecord(
    val versionId: String,
    val content: String,
    val createdAt: Long,
    val attachments: List<LegacyAttachmentRecord>,
    val nestedAttachmentsError: String? = null,
    val nestedAttachmentElementErrors: List<String> = emptyList(),
    val hadNestedAttachmentsField: Boolean = false
) : Closeable {
    override fun close() {
        attachments.forEach { it.close() }
    }
}

internal data class LegacyQuestionVersionsParseResult(
    val versions: List<LegacyQuestionVersionRecord>,
    val outerError: String? = null,
    val elementErrors: List<String> = emptyList(),
    val maxMaterializedStringChars: Int = 0
) : Closeable {
    override fun close() {
        versions.forEach { it.close() }
    }
}

internal data class LegacyAnswerVersionRecord(
    val answerId: String,
    val questionVersionId: String,
    val questionContent: String,
    val content: String,
    val reasoningContent: String?,
    val thoughtDurationSeconds: Int?,
    val createdAt: Long
)

internal data class LegacyAnswerHistoryParseResult(
    val answers: List<LegacyAnswerVersionRecord>,
    val outerError: String? = null,
    val elementErrors: List<String> = emptyList()
)

/**
 * Reads potentially oversized SQLite TEXT columns safely without exceeding Android's
 * 2 MiB [android.database.CursorWindow] limit or materializing large columns in heap.
 *
 * Columns up to [DIRECT_READ_THRESHOLD_CHARS] characters are read directly; larger columns
 * are read sequentially via SQLite `SUBSTR(column, offset, SQLITE_SUBSTR_CHUNK_CHARS)` into
 * a temporary file that is streamed via [BoundedJsonScanner] and reliably deleted after parsing.
 */
internal object LegacyColumnStreamReader {

    internal const val DIRECT_READ_THRESHOLD_CHARS = 32_768
    // 128,000 chars * 4 bytes worst-case UTF-8 = 512,000 bytes (<= 0.5 MiB, 4x below 2 MiB CursorWindow)
    internal const val SQLITE_SUBSTR_CHUNK_CHARS = 128_000
    internal const val SAFE_CHUNK_CHARS = SQLITE_SUBSTR_CHUNK_CHARS

    fun <T> readJsonColumn(
        db: SupportSQLiteDatabase,
        tableName: String,
        columnName: String,
        rowId: String,
        tempDir: File?,
        parser: (Reader) -> T
    ): T? {
        val charLength = queryTextLength(db, tableName, columnName, rowId)
        if (charLength == null || charLength <= 0L) return null

        if (charLength <= DIRECT_READ_THRESHOLD_CHARS) {
            val raw = queryDirectString(db, tableName, columnName, rowId)
            if (raw.isNullOrBlank()) return null
            return StringReader(raw).use { parser(it) }
        }

        // Oversized column: stream via bounded SQLite SUBSTR chunks into a temp file
        val scratchFile = createTempScratchFile(tempDir, columnName)
        try {
            BufferedWriter(OutputStreamWriter(FileOutputStream(scratchFile), Charsets.UTF_8), 16 * 1024).use { writer ->
                var offset = 1L // SQLite SUBSTR is 1-indexed
                while (offset <= charLength) {
                    val chunk = querySubstringChunk(db, tableName, columnName, rowId, offset, SQLITE_SUBSTR_CHUNK_CHARS)
                    if (chunk.isNullOrEmpty()) break
                    writer.write(chunk)
                    offset += chunk.length
                }
                writer.flush()
            }
            return BufferedReader(InputStreamReader(FileInputStream(scratchFile), Charsets.UTF_8), 16 * 1024).use { reader ->
                parser(reader)
            }
        } finally {
            scratchFile.delete()
        }
    }

    private fun queryTextLength(
        db: SupportSQLiteDatabase,
        tableName: String,
        columnName: String,
        rowId: String
    ): Long? {
        db.query("SELECT LENGTH($columnName) FROM $tableName WHERE id = ?", arrayOf(rowId)).use { cursor ->
            if (!cursor.moveToFirst() || cursor.isNull(0)) return null
            return cursor.getLong(0)
        }
    }

    private fun queryDirectString(
        db: SupportSQLiteDatabase,
        tableName: String,
        columnName: String,
        rowId: String
    ): String? {
        db.query("SELECT $columnName FROM $tableName WHERE id = ?", arrayOf(rowId)).use { cursor ->
            if (!cursor.moveToFirst() || cursor.isNull(0)) return null
            return cursor.getString(0)
        }
    }

    private fun querySubstringChunk(
        db: SupportSQLiteDatabase,
        tableName: String,
        columnName: String,
        rowId: String,
        startOffset1Based: Long,
        chunkSize: Int
    ): String? {
        db.query(
            "SELECT SUBSTR($columnName, ?, ?) FROM $tableName WHERE id = ?",
            arrayOf<Any>(startOffset1Based, chunkSize, rowId)
        ).use { cursor ->
            if (!cursor.moveToFirst() || cursor.isNull(0)) return null
            return cursor.getString(0)
        }
    }

    internal fun createTempScratchFile(tempDir: File?, prefix: String): File {
        val dir = tempDir?.takeIf { it.exists() || it.mkdirs() }
        return if (dir != null) {
            File(dir, "mig_${prefix}_${UUID.randomUUID()}.tmp")
        } else {
            File.createTempFile("mig_${prefix}_", ".tmp")
        }
    }
}

/**
 * Strict RFC 8259 streaming JSON scanner operating over a fixed-size [CharArray] buffer.
 *
 * Unlike `android.util.JsonReader.nextString()`, [streamNullableStringToFile] unescapes arbitrarily
 * large JSON string values (such as 50 MiB Base64 payloads or nested `attachmentsJson` strings)
 * directly to a temporary scratch file in fixed 16 KiB chunks with O(1) heap usage.
 */
internal class BoundedJsonScanner(
    private val reader: Reader,
    bufferSize: Int = DEFAULT_BUFFER_SIZE
) : Closeable {

    private val buf = CharArray(bufferSize)
    private var pos = 0
    private var limit = 0
    private var eof = false
    var totalCharsRead: Long = 0L
        private set

    /**
     * Maximum length of any String materialized in heap via [readString] during this scan.
     * Used by verification tests to prove large Base64 payloads are never materialized as Strings.
     */
    var maxMaterializedStringChars: Int = 0
        private set

    override fun close() {
        reader.close()
    }

    fun peekNonWhitespace(): Int {
        skipWhitespace()
        return peekChar()
    }

    fun expectChar(expected: Char) {
        skipWhitespace()
        val ch = nextChar()
        if (ch != expected.code) {
            val found = if (ch == -1) "EOF" else "'${ch.toChar()}'"
            throw IOException("Expected '$expected' at char $totalCharsRead but found $found")
        }
    }

    fun tryConsumeChar(expected: Char): Boolean {
        skipWhitespace()
        if (peekChar() == expected.code) {
            nextChar()
            return true
        }
        return false
    }

    fun readString(): String {
        expectChar('"')
        val sb = StringBuilder(64)
        while (true) {
            if (pos >= limit && !refill()) {
                throw IOException("Unterminated JSON string at char $totalCharsRead")
            }
            val start = pos
            while (pos < limit) {
                val c = buf[pos]
                if (c == '"' || c == '\\' || c.code < 0x20) break
                pos++
            }
            if (pos > start) {
                val count = pos - start
                sb.append(buf, start, count)
                totalCharsRead += count
            }
            if (pos >= limit) continue

            val ch = buf[pos++]
            totalCharsRead++
            when {
                ch == '"' -> {
                    if (sb.length > maxMaterializedStringChars) {
                        maxMaterializedStringChars = sb.length
                    }
                    return sb.toString()
                }
                ch == '\\' -> sb.append(readEscapedChar())
                ch.code < 0x20 -> throw IOException("Unescaped control character 0x${ch.code.toString(16)} in JSON string at char $totalCharsRead")
            }
        }
    }

    fun readNullableString(): String? {
        return when (peekNonWhitespace()) {
            'n'.code -> {
                consumeLiteral("null")
                null
            }
            '"'.code -> readString()
            else -> throw IOException("Expected JSON string or null at char $totalCharsRead")
        }
    }

    /**
     * Streams a JSON string value (or `null`) directly into a temporary UTF-8 file using a fixed
     * 16 KiB buffer, unescaping JSON escape sequences on the fly without ever creating an in-memory
     * String of the full value.
     */
    fun streamNullableStringToFile(tempDir: File?, prefix: String): SpooledTextFile? {
        return when (peekNonWhitespace()) {
            'n'.code -> {
                consumeLiteral("null")
                null
            }
            '"'.code -> streamStringToFile(tempDir, prefix)
            else -> throw IOException("Expected JSON string or null at char $totalCharsRead")
        }
    }

    private fun streamStringToFile(tempDir: File?, prefix: String): SpooledTextFile {
        expectChar('"')
        val scratchFile = LegacyColumnStreamReader.createTempScratchFile(tempDir, prefix)
        var charCount = 0L
        var hasNonWhitespace = false
        try {
            BufferedWriter(OutputStreamWriter(FileOutputStream(scratchFile), Charsets.UTF_8), DEFAULT_BUFFER_SIZE).use { writer ->
                while (true) {
                    if (pos >= limit && !refill()) {
                        throw IOException("Unterminated JSON string while streaming '$prefix' at char $totalCharsRead")
                    }
                    val start = pos
                    while (pos < limit) {
                        val c = buf[pos]
                        if (c == '"' || c == '\\' || c.code < 0x20) break
                        if (!hasNonWhitespace && !isAsciiWhitespace(c)) {
                            hasNonWhitespace = true
                        }
                        pos++
                    }
                    val count = pos - start
                    if (count > 0) {
                        writer.write(buf, start, count)
                        charCount += count
                        totalCharsRead += count
                    }
                    if (pos >= limit) continue

                    val ch = buf[pos++]
                    totalCharsRead++
                    when {
                        ch == '"' -> {
                            writer.flush()
                            return SpooledTextFile(
                                file = scratchFile,
                                charCount = charCount,
                                hasNonWhitespace = hasNonWhitespace
                            )
                        }
                        ch == '\\' -> {
                            val unescaped = readEscapedChar()
                            if (!hasNonWhitespace && !isAsciiWhitespace(unescaped)) {
                                hasNonWhitespace = true
                            }
                            writer.write(unescaped.code)
                            charCount++
                        }
                        ch.code < 0x20 -> {
                            throw IOException("Unescaped control character 0x${ch.code.toString(16)} while streaming '$prefix' at char $totalCharsRead")
                        }
                    }
                }
            }
        } catch (t: Throwable) {
            scratchFile.delete()
            throw t
        }
    }

    fun readNullableLong(): Long? {
        return when (peekNonWhitespace()) {
            'n'.code -> {
                consumeLiteral("null")
                null
            }
            else -> {
                val raw = readNumberToken()
                raw.toLongOrNull() ?: raw.toDoubleOrNull()?.toLong()
                    ?: throw IOException("Invalid integer number '$raw' at char $totalCharsRead")
            }
        }
    }

    fun readNullableInt(): Int? {
        return when (peekNonWhitespace()) {
            'n'.code -> {
                consumeLiteral("null")
                null
            }
            else -> {
                val raw = readNumberToken()
                raw.toIntOrNull() ?: raw.toDoubleOrNull()?.toInt()
                    ?: throw IOException("Invalid integer number '$raw' at char $totalCharsRead")
            }
        }
    }

    fun skipValue(depth: Int = 0) {
        if (depth > MAX_SKIP_DEPTH) {
            throw IOException("Exceeded maximum JSON nesting depth ($MAX_SKIP_DEPTH) at char $totalCharsRead")
        }
        when (val ch = peekNonWhitespace()) {
            '"'.code -> skipString()
            '{'.code -> {
                expectChar('{')
                if (tryConsumeChar('}')) return
                while (true) {
                    skipString()
                    expectChar(':')
                    skipValue(depth + 1)
                    if (tryConsumeChar(',')) continue
                    expectChar('}')
                    return
                }
            }
            '['.code -> {
                expectChar('[')
                if (tryConsumeChar(']')) return
                while (true) {
                    skipValue(depth + 1)
                    if (tryConsumeChar(',')) continue
                    expectChar(']')
                    return
                }
            }
            't'.code -> consumeLiteral("true")
            'f'.code -> consumeLiteral("false")
            'n'.code -> consumeLiteral("null")
            '-'.code, in '0'.code..'9'.code -> readNumberToken()
            -1 -> throw IOException("Unexpected EOF while skipping JSON value at char $totalCharsRead")
            else -> throw IOException("Unexpected token '${ch.toChar()}' at char $totalCharsRead")
        }
    }

    private fun skipString() {
        expectChar('"')
        while (true) {
            if (pos >= limit && !refill()) {
                throw IOException("Unterminated JSON string while skipping at char $totalCharsRead")
            }
            val start = pos
            while (pos < limit) {
                val c = buf[pos]
                if (c == '"' || c == '\\' || c.code < 0x20) break
                pos++
            }
            totalCharsRead += (pos - start)
            if (pos >= limit) continue

            val ch = buf[pos++]
            totalCharsRead++
            when {
                ch == '"' -> return
                ch == '\\' -> readEscapedChar()
                ch.code < 0x20 -> throw IOException("Unescaped control character in skipped JSON string at char $totalCharsRead")
            }
        }
    }

    private fun readEscapedChar(): Char {
        val esc = nextChar()
        if (esc == -1) {
            throw IOException("Unterminated escape sequence in JSON string at char $totalCharsRead")
        }
        return when (esc.toChar()) {
            '"' -> '"'
            '\\' -> '\\'
            '/' -> '/'
            'b' -> '\b'
            'f' -> '\u000C'
            'n' -> '\n'
            'r' -> '\r'
            't' -> '\t'
            'u' -> {
                var codePoint = 0
                repeat(4) {
                    val h = nextChar()
                    val digit = hexValue(h)
                    if (digit < 0) {
                        throw IOException("Invalid \\uXXXX hex digit in JSON string at char $totalCharsRead")
                    }
                    codePoint = (codePoint shl 4) or digit
                }
                codePoint.toChar()
            }
            else -> throw IOException("Invalid JSON escape '\\${esc.toChar()}' at char $totalCharsRead")
        }
    }

    private fun readNumberToken(): String {
        skipWhitespace()
        val sb = StringBuilder(24)
        if (peekChar() == '-'.code) {
            sb.append(nextChar().toChar())
        }
        val firstDigit = peekChar()
        if (firstDigit == '0'.code) {
            sb.append(nextChar().toChar())
        } else if (firstDigit in '1'.code..'9'.code) {
            while (peekChar() in '0'.code..'9'.code) {
                sb.append(nextChar().toChar())
            }
        } else {
            throw IOException("Invalid JSON number at char $totalCharsRead")
        }
        if (peekChar() == '.'.code) {
            sb.append(nextChar().toChar())
            if (peekChar() !in '0'.code..'9'.code) {
                throw IOException("Expected digit after decimal point in JSON number at char $totalCharsRead")
            }
            while (peekChar() in '0'.code..'9'.code) {
                sb.append(nextChar().toChar())
            }
        }
        if (peekChar() == 'e'.code || peekChar() == 'E'.code) {
            sb.append(nextChar().toChar())
            if (peekChar() == '+'.code || peekChar() == '-'.code) {
                sb.append(nextChar().toChar())
            }
            if (peekChar() !in '0'.code..'9'.code) {
                throw IOException("Expected digit in JSON number exponent at char $totalCharsRead")
            }
            while (peekChar() in '0'.code..'9'.code) {
                sb.append(nextChar().toChar())
            }
        }
        return sb.toString()
    }

    private fun consumeLiteral(literal: String) {
        skipWhitespace()
        for (i in literal.indices) {
            val ch = nextChar()
            if (ch != literal[i].code) {
                throw IOException("Expected literal '$literal' at char $totalCharsRead")
            }
        }
    }

    private fun skipWhitespace() {
        while (true) {
            val ch = peekChar()
            if (ch == ' '.code || ch == '\t'.code || ch == '\n'.code || ch == '\r'.code) {
                nextChar()
            } else {
                return
            }
        }
    }

    private fun peekChar(): Int {
        if (pos >= limit && !refill()) return -1
        return buf[pos].code
    }

    private fun nextChar(): Int {
        if (pos >= limit && !refill()) return -1
        totalCharsRead++
        return buf[pos++].code
    }

    private fun refill(): Boolean {
        if (eof) return false
        pos = 0
        val read = reader.read(buf, 0, buf.size)
        if (read <= 0) {
            limit = 0
            eof = true
            return false
        }
        limit = read
        return true
    }

    private fun hexValue(ch: Int): Int = when (ch) {
        in '0'.code..'9'.code -> ch - '0'.code
        in 'a'.code..'f'.code -> ch - 'a'.code + 10
        in 'A'.code..'F'.code -> ch - 'A'.code + 10
        else -> -1
    }

    private fun isAsciiWhitespace(c: Char): Boolean {
        return c == ' ' || c == '\n' || c == '\r' || c == '\t'
    }

    companion object {
        internal const val DEFAULT_BUFFER_SIZE = 16 * 1024
        private const val MAX_SKIP_DEPTH = 64
    }
}

/**
 * Bounded-memory, fault-isolating streaming parsers for Room v5 legacy JSON columns.
 *
 * Guarantees:
 * - Never materializes legacy `base64Data`, `extractedText`, or nested `attachmentsJson` values
 *   as full-size heap Strings (streams them to temporary files via [BoundedJsonScanner]).
 * - Isolates malformed nested `attachmentsJson` per question version so historical versions and
 *   unaffected versions' attachments are preserved intact.
 * - Recovers all valid preceding records when outer `questionVersionsJson`, `attachmentsJson`,
 *   or `answerHistoryJson` is truncated or contains invalid elements.
 */
internal object LegacyJsonParsers {

    fun parseAttachmentsWithRecovery(
        reader: Reader,
        tempDir: File?
    ): LegacyAttachmentsParseResult {
        val results = mutableListOf<LegacyAttachmentRecord>()
        val elementErrors = mutableListOf<String>()
        var malformedError: String? = null
        var maxSmallChars = 0

        BoundedJsonScanner(reader).use { scanner ->
            try {
                if (scanner.peekNonWhitespace() != '['.code) {
                    return LegacyAttachmentsParseResult(
                        attachments = emptyList(),
                        malformedError = "Expected JSON array '[' for legacy attachments",
                        maxMaterializedStringChars = scanner.maxMaterializedStringChars
                    )
                }
                scanner.expectChar('[')
                if (scanner.tryConsumeChar(']')) {
                    return LegacyAttachmentsParseResult(
                        attachments = emptyList(),
                        maxMaterializedStringChars = scanner.maxMaterializedStringChars
                    )
                }

                var index = 0
                while (true) {
                    val nextToken = scanner.peekNonWhitespace()
                    if (nextToken == '{'.code) {
                        val (record, fatalSyntaxError) = readAttachmentObjectSafely(scanner, tempDir, index)
                        if (record != null) {
                            results.add(record)
                        }
                        if (fatalSyntaxError != null) {
                            malformedError = fatalSyntaxError
                            break
                        }
                    } else {
                        // Non-object entry inside array: skip cleanly if structurally valid JSON and keep going
                        try {
                            scanner.skipValue()
                            elementErrors.add("Skipped non-object legacy attachment entry at index $index")
                        } catch (e: IOException) {
                            malformedError = "Malformed legacy attachment entry at index $index (recovered ${results.size} attachment(s)): ${e.message}"
                            break
                        }
                    }
                    index++
                    if (scanner.tryConsumeChar(',')) continue
                    scanner.expectChar(']')
                    break
                }
            } catch (e: IOException) {
                malformedError = "Malformed legacy attachments JSON (recovered ${results.size} attachment(s)): ${e.message}"
            } finally {
                maxSmallChars = scanner.maxMaterializedStringChars
            }
        }

        return LegacyAttachmentsParseResult(
            attachments = results,
            malformedError = malformedError,
            elementErrors = elementErrors,
            maxMaterializedStringChars = maxSmallChars
        )
    }

    fun parseQuestionVersionsWithRecovery(
        reader: Reader,
        tempDir: File?
    ): LegacyQuestionVersionsParseResult {
        val results = mutableListOf<LegacyQuestionVersionRecord>()
        val elementErrors = mutableListOf<String>()
        var outerError: String? = null
        var maxSmallChars = 0

        BoundedJsonScanner(reader).use { scanner ->
            try {
                if (scanner.peekNonWhitespace() != '['.code) {
                    return LegacyQuestionVersionsParseResult(
                        versions = emptyList(),
                        outerError = "Expected JSON array '[' for legacy questionVersionsJson",
                        maxMaterializedStringChars = scanner.maxMaterializedStringChars
                    )
                }
                scanner.expectChar('[')
                if (scanner.tryConsumeChar(']')) {
                    return LegacyQuestionVersionsParseResult(
                        versions = emptyList(),
                        maxMaterializedStringChars = scanner.maxMaterializedStringChars
                    )
                }

                var index = 0
                while (true) {
                    val nextToken = scanner.peekNonWhitespace()
                    if (nextToken == '{'.code) {
                        val versionResult = readQuestionVersionObject(scanner, tempDir, index)
                        versionResult.record?.let { results.add(it) }
                        if (versionResult.maxNestedSmallChars > maxSmallChars) {
                            maxSmallChars = versionResult.maxNestedSmallChars
                        }
                        if (versionResult.fatalOuterError != null) {
                            outerError = versionResult.fatalOuterError
                            break
                        }
                    } else {
                        try {
                            scanner.skipValue()
                            elementErrors.add("Skipped non-object question version entry at index $index")
                        } catch (e: IOException) {
                            outerError = "Malformed outer questionVersionsJson at index $index (recovered ${results.size} version(s)): ${e.message}"
                            break
                        }
                    }
                    index++
                    if (scanner.tryConsumeChar(',')) continue
                    scanner.expectChar(']')
                    break
                }
            } catch (e: IOException) {
                outerError = "Malformed outer questionVersionsJson (recovered ${results.size} version(s) before error): ${e.message}"
            } finally {
                if (scanner.maxMaterializedStringChars > maxSmallChars) {
                    maxSmallChars = scanner.maxMaterializedStringChars
                }
            }
        }

        return LegacyQuestionVersionsParseResult(
            versions = results,
            outerError = outerError,
            elementErrors = elementErrors,
            maxMaterializedStringChars = maxSmallChars
        )
    }

    fun parseAnswerHistoryWithRecovery(reader: Reader): LegacyAnswerHistoryParseResult {
        val results = mutableListOf<LegacyAnswerVersionRecord>()
        val elementErrors = mutableListOf<String>()
        var outerError: String? = null

        BoundedJsonScanner(reader).use { scanner ->
            try {
                if (scanner.peekNonWhitespace() != '['.code) {
                    return LegacyAnswerHistoryParseResult(
                        answers = emptyList(),
                        outerError = "Expected JSON array '[' for legacy answerHistoryJson"
                    )
                }
                scanner.expectChar('[')
                if (scanner.tryConsumeChar(']')) {
                    return LegacyAnswerHistoryParseResult(answers = emptyList())
                }

                var index = 0
                while (true) {
                    if (scanner.peekNonWhitespace() == '{'.code) {
                        results.add(readAnswerVersionObject(scanner))
                    } else {
                        try {
                            scanner.skipValue()
                            elementErrors.add("Skipped non-object answer history entry at index $index")
                        } catch (e: IOException) {
                            outerError = "Malformed answerHistoryJson at index $index (recovered ${results.size} answer(s)): ${e.message}"
                            break
                        }
                    }
                    index++
                    if (scanner.tryConsumeChar(',')) continue
                    scanner.expectChar(']')
                    break
                }
            } catch (e: IOException) {
                outerError = "Malformed answerHistoryJson (recovered ${results.size} answer(s) before error): ${e.message}"
            }
        }

        return LegacyAnswerHistoryParseResult(
            answers = results,
            outerError = outerError,
            elementErrors = elementErrors
        )
    }

    private data class ParsedQuestionVersionStep(
        val record: LegacyQuestionVersionRecord?,
        val maxNestedSmallChars: Int,
        val fatalOuterError: String? = null
    )

    private fun readQuestionVersionObject(
        scanner: BoundedJsonScanner,
        tempDir: File?,
        index: Int
    ): ParsedQuestionVersionStep {
        var versionId: String? = null
        var content = ""
        var hasContent = false
        var createdAt = 0L
        var nestedAttachmentsFile: SpooledTextFile? = null
        var nestedTypeError: String? = null
        var hadNestedField = false
        var readingNestedField = false

        try {
            scanner.expectChar('{')
            if (!scanner.tryConsumeChar('}')) {
                while (true) {
                    val key = scanner.readString()
                    scanner.expectChar(':')
                    when (key) {
                        "versionId" -> versionId = readNullableStringLenientType(scanner)
                        "content" -> {
                            val parsed = readNullableStringLenientType(scanner)
                            if (parsed != null) {
                                content = parsed
                                hasContent = true
                            }
                        }
                        "createdAt" -> createdAt = readNullableLongLenientType(scanner) ?: 0L
                        "attachmentsJson" -> {
                            hadNestedField = true
                            readingNestedField = true
                            val tok = scanner.peekNonWhitespace()
                            if (tok == '"'.code || tok == 'n'.code) {
                                nestedAttachmentsFile?.close()
                                nestedAttachmentsFile = scanner.streamNullableStringToFile(tempDir, "nested_att_json")
                            } else {
                                // Malformed field type for attachmentsJson (e.g. number/object/array) -> isolate!
                                scanner.skipValue()
                                nestedTypeError = "Unexpected non-string JSON token for nested attachmentsJson"
                            }
                            readingNestedField = false
                        }
                        else -> scanner.skipValue()
                    }
                    if (scanner.tryConsumeChar(',')) continue
                    scanner.expectChar('}')
                    break
                }
            }

            var parsedAttachments: List<LegacyAttachmentRecord> = emptyList()
            var nestedError: String? = nestedTypeError
            var nestedElementErrors: List<String> = emptyList()
            var nestedMaxSmallChars = 0

            val spooledNested = nestedAttachmentsFile
            if (nestedError == null && spooledNested != null && spooledNested.hasNonWhitespace) {
                val nestedResult = BufferedReader(
                    InputStreamReader(FileInputStream(spooledNested.file), Charsets.UTF_8),
                    BoundedJsonScanner.DEFAULT_BUFFER_SIZE
                ).use { nestedReader ->
                    parseAttachmentsWithRecovery(nestedReader, tempDir)
                }
                parsedAttachments = nestedResult.attachments
                nestedError = nestedResult.malformedError
                nestedElementErrors = nestedResult.elementErrors
                nestedMaxSmallChars = nestedResult.maxMaterializedStringChars
            }

            return ParsedQuestionVersionStep(
                record = LegacyQuestionVersionRecord(
                    versionId = versionId?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString(),
                    content = content,
                    createdAt = createdAt,
                    attachments = parsedAttachments,
                    nestedAttachmentsError = nestedError,
                    nestedAttachmentElementErrors = nestedElementErrors,
                    hadNestedAttachmentsField = hadNestedField
                ),
                maxNestedSmallChars = nestedMaxSmallChars,
                fatalOuterError = null
            )
        } catch (e: IOException) {
            // Outer syntax error or truncation inside this version object.
            // Preserve it ONLY if genuine content was completely parsed (never fabricate missing content).
            val outerErr = "Malformed outer questionVersionsJson entry at index $index: ${e.message}"
            val partialRecord = if (hasContent) {
                var parsedAttachments: List<LegacyAttachmentRecord> = emptyList()
                var nestedError: String? = nestedTypeError
                var nestedElementErrors: List<String> = emptyList()
                var nestedMaxSmallChars = 0

                val spooledNested = nestedAttachmentsFile
                if (readingNestedField) {
                    nestedError = appendError(nestedError, "Truncated or malformed nested attachmentsJson in outer JSON: ${e.message}")
                } else if (nestedError == null && spooledNested != null && spooledNested.hasNonWhitespace) {
                    val nestedResult = BufferedReader(
                        InputStreamReader(FileInputStream(spooledNested.file), Charsets.UTF_8),
                        BoundedJsonScanner.DEFAULT_BUFFER_SIZE
                    ).use { nestedReader ->
                        parseAttachmentsWithRecovery(nestedReader, tempDir)
                    }
                    parsedAttachments = nestedResult.attachments
                    nestedError = nestedResult.malformedError
                    nestedElementErrors = nestedResult.elementErrors
                    nestedMaxSmallChars = nestedResult.maxMaterializedStringChars
                }
                return ParsedQuestionVersionStep(
                    record = LegacyQuestionVersionRecord(
                        versionId = versionId?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString(),
                        content = content,
                        createdAt = createdAt,
                        attachments = parsedAttachments,
                        nestedAttachmentsError = nestedError,
                        nestedAttachmentElementErrors = nestedElementErrors,
                        hadNestedAttachmentsField = hadNestedField
                    ),
                    maxNestedSmallChars = nestedMaxSmallChars,
                    fatalOuterError = outerErr
                )
            } else {
                null
            }
            return ParsedQuestionVersionStep(
                record = partialRecord,
                maxNestedSmallChars = 0,
                fatalOuterError = outerErr
            )
        } finally {
            nestedAttachmentsFile?.close()
        }
    }

    private fun readAttachmentObjectSafely(
        scanner: BoundedJsonScanner,
        tempDir: File?,
        index: Int
    ): Pair<LegacyAttachmentRecord?, String?> {
        var legacyId: String? = null
        var name: String? = null
        var mimeType = "application/octet-stream"
        var sizeBytes = 0L
        var uriString: String? = null
        var base64Payload: SpooledTextFile? = null
        var extractedTextPayload: SpooledTextFile? = null
        var lineCount: Int? = null
        var fieldError: String? = null

        try {
            scanner.expectChar('{')
            if (!scanner.tryConsumeChar('}')) {
                while (true) {
                    val key = scanner.readString()
                    scanner.expectChar(':')
                    when (key) {
                        "id" -> legacyId = readNullableStringLenientType(scanner)
                        "name" -> name = readNullableStringLenientType(scanner)
                        "mimeType" -> mimeType = readNullableStringLenientType(scanner)?.ifBlank { "application/octet-stream" } ?: "application/octet-stream"
                        "sizeBytes" -> sizeBytes = readNullableLongLenientType(scanner) ?: 0L
                        "uriString" -> uriString = readNullableStringLenientType(scanner)
                        "base64Data" -> {
                            val tok = scanner.peekNonWhitespace()
                            if (tok == '"'.code || tok == 'n'.code) {
                                base64Payload?.close()
                                base64Payload = scanner.streamNullableStringToFile(tempDir, "att_b64")
                            } else {
                                scanner.skipValue()
                                fieldError = appendError(fieldError, "Malformed non-string base64Data field")
                            }
                        }
                        "extractedText" -> {
                            val tok = scanner.peekNonWhitespace()
                            if (tok == '"'.code || tok == 'n'.code) {
                                extractedTextPayload?.close()
                                extractedTextPayload = scanner.streamNullableStringToFile(tempDir, "att_txt")
                            } else {
                                scanner.skipValue()
                                fieldError = appendError(fieldError, "Malformed non-string extractedText field")
                            }
                        }
                        "lineCount" -> lineCount = readNullableIntLenientType(scanner)
                        else -> scanner.skipValue()
                    }
                    if (scanner.tryConsumeChar(',')) continue
                    scanner.expectChar('}')
                    break
                }
            }

            if (fieldError != null) {
                base64Payload?.close()
                extractedTextPayload?.close()
                base64Payload = null
                extractedTextPayload = null
            }

            val record = LegacyAttachmentRecord(
                legacyId = legacyId?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString(),
                name = name?.ifBlank { "attachment" } ?: "attachment",
                mimeType = mimeType,
                declaredSizeBytes = sizeBytes.coerceAtLeast(0L),
                uriString = uriString,
                base64Payload = base64Payload,
                extractedTextPayload = extractedTextPayload,
                lineCount = lineCount,
                parseError = fieldError
            )
            return record to null
        } catch (e: IOException) {
            // Syntax error / premature EOF inside this attachment object.
            // Clean up any partial payload files immediately.
            base64Payload?.close()
            extractedTextPayload?.close()
            val errorMsg = "Malformed attachment object at index $index: ${e.message}"

            // If genuine metadata (id or name) was parsed before corruption, preserve it as CORRUPTED
            // without fabricating missing fields; otherwise report only the diagnostic error.
            val partialRecord = if (!legacyId.isNullOrBlank() || !name.isNullOrBlank()) {
                LegacyAttachmentRecord(
                    legacyId = legacyId?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString(),
                    name = name?.ifBlank { "attachment" } ?: "attachment",
                    mimeType = mimeType,
                    declaredSizeBytes = sizeBytes.coerceAtLeast(0L),
                    uriString = uriString,
                    base64Payload = null,
                    extractedTextPayload = null,
                    lineCount = lineCount,
                    parseError = errorMsg
                )
            } else {
                null
            }
            return partialRecord to errorMsg
        }
    }

    private fun readAnswerVersionObject(scanner: BoundedJsonScanner): LegacyAnswerVersionRecord {
        var answerId: String? = null
        var questionVersionId = ""
        var questionContent = ""
        var content = ""
        var reasoningContent: String? = null
        var thoughtDurationSeconds: Int? = null
        var createdAt = 0L

        scanner.expectChar('{')
        if (!scanner.tryConsumeChar('}')) {
            while (true) {
                val key = scanner.readString()
                scanner.expectChar(':')
                when (key) {
                    "answerId" -> answerId = readNullableStringLenientType(scanner)
                    "questionVersionId" -> questionVersionId = readNullableStringLenientType(scanner) ?: ""
                    "questionContent" -> questionContent = readNullableStringLenientType(scanner) ?: ""
                    "content" -> content = readNullableStringLenientType(scanner) ?: ""
                    "reasoningContent" -> reasoningContent = readNullableStringLenientType(scanner)
                    "thoughtDurationSeconds" -> thoughtDurationSeconds = readNullableIntLenientType(scanner)
                    "createdAt" -> createdAt = readNullableLongLenientType(scanner) ?: 0L
                    else -> scanner.skipValue()
                }
                if (scanner.tryConsumeChar(',')) continue
                scanner.expectChar('}')
                break
            }
        }

        return LegacyAnswerVersionRecord(
            answerId = answerId?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString(),
            questionVersionId = questionVersionId,
            questionContent = questionContent,
            content = content,
            reasoningContent = reasoningContent,
            thoughtDurationSeconds = thoughtDurationSeconds,
            createdAt = createdAt
        )
    }

    private fun readNullableStringLenientType(scanner: BoundedJsonScanner): String? {
        return when (scanner.peekNonWhitespace()) {
            '"'.code, 'n'.code -> scanner.readNullableString()
            else -> {
                scanner.skipValue()
                null
            }
        }
    }

    private fun readNullableLongLenientType(scanner: BoundedJsonScanner): Long? {
        return when (scanner.peekNonWhitespace()) {
            'n'.code, '-'.code, in '0'.code..'9'.code -> scanner.readNullableLong()
            '"'.code -> scanner.readString().toLongOrNull()
            else -> {
                scanner.skipValue()
                null
            }
        }
    }

    private fun readNullableIntLenientType(scanner: BoundedJsonScanner): Int? {
        return when (scanner.peekNonWhitespace()) {
            'n'.code, '-'.code, in '0'.code..'9'.code -> scanner.readNullableInt()
            '"'.code -> scanner.readString().toIntOrNull()
            else -> {
                scanner.skipValue()
                null
            }
        }
    }

    private fun appendError(existing: String?, next: String): String {
        return if (existing == null) next else "$existing; $next"
    }
}

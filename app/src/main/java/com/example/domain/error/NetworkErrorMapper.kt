package com.example.domain.error

import org.json.JSONObject
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import com.example.diagnostics.LogCategory
import com.example.diagnostics.LogLevel
import com.example.diagnostics.RonovaLogManager

object NetworkErrorMapper {

    /**
     * Extracts structured error messages returned by AI providers and servers
     * (e.g. OpenAI, llama-server, Ollama, vLLM, LM Studio, Anthropic, Gemini).
     * Returns null if non-JSON, empty, or HTML.
     */
    fun extractServerErrorMessage(responseBody: String?): String? {
        if (responseBody.isNullOrBlank()) return null
        return try {
            val trimmed = responseBody.trim()
            if (trimmed.startsWith("{")) {
                val json = JSONObject(trimmed)

                // 1. "error" object with "message" (OpenAI, llama-server, Anthropic)
                val errorObj = json.optJSONObject("error")
                val msgInError = errorObj?.optString("message")?.takeIf { it.isNotBlank() && it != "null" }
                if (msgInError != null) return sanitize(msgInError)

                // 2. "error" as a direct string
                val errorStr = json.optString("error").takeIf { it.isNotBlank() && it != "null" }
                if (errorStr != null) return sanitize(errorStr)

                // 3. "message" at root
                val rootMsg = json.optString("message").takeIf { it.isNotBlank() && it != "null" }
                if (rootMsg != null) return sanitize(rootMsg)

                // 4. "detail" at root (FastAPI, vLLM)
                val rootDetail = json.optString("detail").takeIf { it.isNotBlank() && it != "null" }
                if (rootDetail != null) return sanitize(rootDetail)

                // 5. "error_description" (OAuth/Token endpoints)
                val errDesc = json.optString("error_description").takeIf { it.isNotBlank() && it != "null" }
                if (errDesc != null) return sanitize(errDesc)

                null
            } else {
                // Short plaintext error (not HTML error pages)
                if (trimmed.length < 250 && !trimmed.contains("<html", ignoreCase = true) && !trimmed.contains("<!doctype", ignoreCase = true)) {
                    sanitize(trimmed)
                } else {
                    null
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Maps HTTP status codes and optional server error bodies to actionable, user-friendly messages.
     */
    fun mapHttpError(code: Int, baseUrl: String, path: String, responseBody: String? = null): String {
        val serverMessage = extractServerErrorMessage(responseBody)
        val serverDetail = if (!serverMessage.isNullOrBlank()) " $serverMessage" else ""

        if (RonovaLogManager.isInitialized()) {
            RonovaLogManager.getInstance().log(
                level = LogLevel.ERROR,
                category = LogCategory.NETWORK,
                eventName = "NETWORK_REQUEST_FAILED",
                message = "HTTP $code from $baseUrl$path: ${serverMessage ?: "No server message"}",
                component = "NetworkErrorMapper"
            )
        }

        return when (code) {
            400 -> {
                if (serverMessage != null) {
                    "Invalid Request (400):$serverDetail"
                } else {
                    "Bad Request (400): The server rejected the request at '$baseUrl$path'. Check parameters or model configuration."
                }
            }
            401 -> {
                "Unauthorized (401): Invalid, expired, or missing API key.$serverDetail Please verify your credentials in Model Settings."
            }
            403 -> {
                "Access Denied (403): Your API key or account lacks permission for this model or feature.$serverDetail"
            }
            404 -> {
                "Endpoint or Model Not Found (404): '$baseUrl$path' was not found.$serverDetail Verify the base URL and model ID."
            }
            408 -> {
                "Request Timeout (408): The server took too long to begin responding.$serverDetail Try again or check server load."
            }
            413 -> {
                "Payload Too Large (413): The prompt or attachments exceed the server's upload size limit.$serverDetail Reduce attachment size or text length."
            }
            429 -> {
                "Rate Limit / Quota Exceeded (429): You have exceeded the rate limit or token quota for this model.$serverDetail Please wait before retrying or check your billing tier."
            }
            500 -> {
                "Internal Server Error (500): The model server encountered an error while processing.$serverDetail Check server logs or try again."
            }
            502 -> {
                "Bad Gateway (502): The gateway or reverse proxy received an invalid response from the model backend.$serverDetail"
            }
            503 -> {
                "Service Unavailable (503): The model server is currently overloaded or undergoing maintenance.$serverDetail Please retry in a few moments."
            }
            504 -> {
                "Gateway Timeout (504): The upstream inference engine did not finish processing before the timeout.$serverDetail"
            }
            else -> {
                if (serverMessage != null) {
                    "Server Error ($code):$serverDetail"
                } else {
                    "HTTP Request failed with status $code ($baseUrl$path)."
                }
            }
        }
    }

    /**
     * Maps client/network level exceptions with specific diagnoses and actionable advice.
     */
    fun mapException(e: Exception, baseUrl: String): Exception {
        return when (e) {
            is UnknownHostException -> IOException(
                "DNS / Host Resolution Failure: Unable to resolve host '${e.message ?: baseUrl}'. Check network connection and URL spelling.",
                e
            )
            is ConnectException -> IOException(
                "Connection Refused: Unable to connect to '$baseUrl'. Ensure the local server (e.g. Ollama, LM Studio, vLLM) is running and accessible on this network.",
                e
            )
            is SocketTimeoutException -> IOException(
                "Connection Timed Out: The endpoint at '$baseUrl' did not respond within the timeout limit. Check if the IP is correct and the server is responsive.",
                e
            )
            is IOException -> e
            else -> IOException("Network error: ${e.localizedMessage ?: "Unknown connection failure"}", e)
        }
    }

    private fun sanitize(text: String): String {
        // Redact potential API keys (e.g. sk-..., AIzaSy...)
        return text
            .replace(Regex("""sk-[a-zA-Z0-9_-]{20,}"""), "sk-***")
            .replace(Regex("""AIzaSy[a-zA-Z0-9_-]{25,}"""), "AIzaSy***")
            .trim()
    }
}

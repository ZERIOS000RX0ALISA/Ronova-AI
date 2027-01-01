package com.example.domain.ronova

import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException

enum class ServerUrlSlot(
    val wireValue: String,
    val label: String
) {
    LOCAL("local", "Local"),
    REMOTE("remote", "Remote");

    companion object {
        fun fromRaw(raw: String?): ServerUrlSlot {
            return entries.firstOrNull { it.wireValue.equals(raw?.trim(), ignoreCase = true) } ?: LOCAL
        }
    }
}

data class ServerEndpointPreset(
    val id: String,
    val label: String,
    val url: String,
    val slot: ServerUrlSlot = ServerUrlSlot.LOCAL
)

data class RonovaAuthChallenge(
    val normalizedServerUrl: String,
    val requestPath: String = "",
    val reason: String = "Server Password Required",
    val isStalePassword: Boolean = false,
    val createdAtMs: Long = System.currentTimeMillis()
)

object RonovaServerAuthCoordinator {
    @Volatile
    var currentStore: RonovaServerStore? = null
        private set

    fun attachStore(store: RonovaServerStore) {
        currentStore = store
    }

    fun detachStore(store: RonovaServerStore) {
        if (currentStore === store) {
            currentStore = null
        }
    }
}

class RonovaAuthInterceptor(
    private val alwaysTreatAsRonovaServer: Boolean = true,
    private val storeProvider: () -> RonovaServerStore? = { RonovaServerAuthCoordinator.currentStore }
) : Interceptor {

    @Throws(IOException::class)
    override fun intercept(chain: Interceptor.Chain): Response {
        val originalRequest = chain.request()
        val requestUrl = originalRequest.url.toString()
        val requestPath = originalRequest.url.encodedPath
        val store = storeProvider()

        val appliesToRonova = store != null && (
            alwaysTreatAsRonovaServer || store.isRonovaRequestUrl(requestUrl)
            )

        if (!appliesToRonova || store == null) {
            return chain.proceed(originalRequest)
        }

        val savedPassword = store.getPasswordForRequestUrl(requestUrl)?.takeIf { it.isNotBlank() }
        val existingAuthHeader = originalRequest.header("Authorization")?.trim().orEmpty()
        val requestToSend = if (savedPassword != null && existingAuthHeader.isEmpty()) {
            originalRequest.newBuilder()
                .header("Authorization", "Bearer $savedPassword")
                .build()
        } else {
            originalRequest
        }

        val response = chain.proceed(requestToSend)
        if (response.code == 401 && shouldTriggerServerPasswordChallenge(requestPath, response)) {
            store.reportUnauthorized(
                requestUrl = requestUrl,
                requestPath = requestPath,
                isStalePassword = savedPassword != null
            )
        }
        return response
    }

    companion object {
        fun shouldTriggerServerPasswordChallenge(
            requestPath: String,
            response: Response
        ): Boolean {
            val cleanPath = requestPath.trim().lowercase()
            if (cleanPath == "/api/safety/pin" || cleanPath == "/api/safety/mode") {
                val wwwAuth = response.header("WWW-Authenticate").orEmpty()
                if (wwwAuth.contains("bearer", ignoreCase = true)) {
                    return true
                }
                val peekText = runCatching { response.peekBody(512L).string() }.getOrDefault("")
                if (peekText.contains("bearer", ignoreCase = true) ||
                    peekText.contains("server password", ignoreCase = true)
                ) {
                    return true
                }
                return false
            }
            return true
        }
    }
}

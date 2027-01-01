package com.example.domain.adapter

import com.example.data.model.EndpointProfile
import com.example.data.model.ProviderType
import com.example.domain.ronova.RonovaServerClient
import com.example.domain.ronova.RonovaServerStore
import okhttp3.OkHttpClient
import java.io.IOException

object ModelAdapterFactory {
    fun create(
        profile: EndpointProfile,
        ronovaServerStore: RonovaServerStore? = null
    ): ModelAdapter {
        return when (profile.providerType.lowercase()) {
            ProviderType.GEMINI -> GeminiAdapter(profile)
            ProviderType.ANTHROPIC -> AnthropicAdapter(profile)
            ProviderType.OPENAI_COMPATIBLE -> {
                if (ronovaServerStore?.isRonovaServerProfile(profile) == true) {
                    OpenAICompatibleAdapter(
                        endpointProfile = profile,
                        client = buildRonovaServerOkHttpClient(ronovaServerStore),
                        isRonovaServer = true
                    )
                } else {
                    OpenAICompatibleAdapter(profile)
                }
            }
            else -> OpenAICompatibleAdapter(profile)
        }
    }

    internal fun buildRonovaServerOkHttpClient(
        ronovaServerStore: RonovaServerStore
    ): OkHttpClient {
        return OpenAICompatibleAdapter.defaultClient.newBuilder()
            .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
            .addInterceptor { chain ->
                val serverState = ronovaServerStore.state.value
                val cleanUser = RonovaServerClient.sanitizeUsername(serverState.username)
                val cleanPin = RonovaServerClient.sanitizePin(serverState.pin)
                val origRequest = chain.request()
                val reqUrl = origRequest.url.toString()
                val savedPassword = ronovaServerStore.getPasswordForRequestUrl(reqUrl)

                val requestBuilder = origRequest.newBuilder()
                if (cleanUser.isNotEmpty()) {
                    requestBuilder.header(RonovaServerClient.HEADER_RONOVA_USER, cleanUser)
                }
                if (cleanPin.isNotEmpty()) {
                    requestBuilder.header(RonovaServerClient.HEADER_RONOVA_PIN, cleanPin)
                }
                if (!savedPassword.isNullOrBlank() && origRequest.header("Authorization").isNullOrBlank()) {
                    requestBuilder.header("Authorization", "Bearer $savedPassword")
                }

                val response = chain.proceed(requestBuilder.build())
                if (response.code == 401) {
                    ronovaServerStore.reportUnauthorized(
                        requestUrl = reqUrl,
                        requestPath = origRequest.url.encodedPath,
                        isStalePassword = !savedPassword.isNullOrBlank()
                    )
                    response.close()
                    throw IOException(RonovaServerClient.INVALID_CREDENTIALS_MESSAGE)
                }
                response
            }
            .build()
    }
}

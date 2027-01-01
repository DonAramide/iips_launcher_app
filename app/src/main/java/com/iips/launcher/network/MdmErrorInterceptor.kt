package com.iips.launcher.network

import android.content.Context
import com.iips.launcher.storage.SecurePreferences
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException

class DeviceNotActivatedException(message: String) : IOException(message)
class RateLimitExceededException(message: String, val retryAfter: String?) : IOException(message)
class NetworkFailureException(message: String, cause: Throwable) : IOException(message, cause)

/**
 * Intercepts HTTP responses and maps specific MDM errors to strongly typed Exceptions.
 * A launcher 401 regenerates the device token once, then retries the original call.
 */
class MdmErrorInterceptor(
    private val context: Context? = null,
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val response: Response

        try {
            response = chain.proceed(request)
        } catch (e: IOException) {
            throw NetworkFailureException("Network failure while calling ${request.url}", e)
        }

        when (response.code) {
            401 -> {
                if (!request.url.encodedPath.contains("manager/login")) {
                    val regenerated = regenerateAndRetry(chain, request, response)
                    if (regenerated != null) return regenerated
                    val detail = enrollmentFailureDetail(response)
                    throw DeviceNotActivatedException(
                        detail ?: "Device is not activated or token is invalid. (401)",
                    )
                }
            }
            429 -> {
                val retryAfter = response.header("Retry-After")
                throw RateLimitExceededException("Rate limit exceeded. (429)", retryAfter)
            }
        }

        return response
    }

    private fun regenerateAndRetry(
        chain: Interceptor.Chain,
        request: Request,
        unauthorized: Response,
    ): Response? {
        val appContext = context ?: return null
        val path = request.url.encodedPath
        if (path.endsWith("/device/token/refresh") || path.endsWith("/device/register")) return null
        if (request.header(RETRY_HEADER) == "1") return null
        val current = SecurePreferences.getDeviceToken(appContext) ?: return null

        unauthorized.close()
        val refreshUrl = refreshUrl(request)
        val refreshRequest = Request.Builder()
            .url(refreshUrl)
            .post(ByteArray(0).toRequestBody("application/json".toMediaType()))
            .header("Authorization", "Bearer $current")
            .header(RETRY_HEADER, "1")
            .build()
        val refreshResponse = try {
            chain.proceed(refreshRequest)
        } catch (_: Exception) {
            throw DeviceNotActivatedException("Device is not activated or token is invalid. (401)")
        }
        val renewed = try {
            if (!refreshResponse.isSuccessful) {
                null
            } else {
                val text = refreshResponse.body?.string().orEmpty()
                runCatching { JSONObject(text).optString("access_token") }.getOrNull()
                    ?.takeIf { it.isNotBlank() }
            }
        } finally {
            refreshResponse.close()
        } ?: throw DeviceNotActivatedException("Device is not activated or token is invalid. (401)")

        SecurePreferences.setDeviceToken(appContext, renewed)
        val retry = request.newBuilder()
            .header("Authorization", "Bearer $renewed")
            .header(RETRY_HEADER, "1")
            .build()
        val retried = chain.proceed(retry)
        if (retried.code == 401) {
            retried.close()
            throw DeviceNotActivatedException("Device is not activated or token is invalid. (401)")
        }
        return retried
    }

    private fun refreshUrl(request: Request): okhttp3.HttpUrl {
        val path = request.url.encodedPath
        val marker = "/device/"
        val index = path.indexOf(marker)
        val prefix = if (index >= 0) path.substring(0, index) else ""
        return request.url.newBuilder()
            .encodedPath("$prefix/device/token/refresh")
            .query(null)
            .build()
    }

    private fun enrollmentFailureDetail(response: Response): String? {
        val path = response.request.url.encodedPath
        if (!path.contains("/pds/enroll") && !path.contains("/device/register")) return null
        val body = try {
            response.peekBody(2048).string()
        } catch (_: Exception) {
            return null
        }
        val message = Regex(""""(?:message|error_code|responseMessage)"\s*:\s*"([^"]+)"""")
            .find(body)
            ?.groupValues
            ?.get(1)
            ?.trim()
            .orEmpty()
        return message.takeIf { it.isNotEmpty() && !it.contains("enrollment_token", ignoreCase = true) }
    }

    companion object {
        private const val RETRY_HEADER = "X-Dotroid-Token-Refresh"
    }
}

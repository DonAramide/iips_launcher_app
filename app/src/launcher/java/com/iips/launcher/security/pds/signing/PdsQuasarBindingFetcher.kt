package com.iips.launcher.security.pds.signing

import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets

/** Device-signed Quasar fetch used only by the PDS signing service. */
class PdsQuasarBindingFetcher(
    private val baseUrl: String,
) : PdsEnrollmentBindingCore.QuasarBindingFetcher {
    override fun fetch(
        path: String,
        body: ByteArray,
        deviceId: String,
        signatureHeader: String,
    ): PdsEnrollmentBindingCore.FetchResult {
        val origin = baseUrl.trim().trimEnd('/')
        val url = URL(origin + path)
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 5_000
            readTimeout = 10_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("x-dotroid-device-id", deviceId)
            setRequestProperty("x-dotroid-signature", signatureHeader)
        }
        return try {
            conn.outputStream.use { it.write(body) }
            val status = conn.responseCode
            val stream = if (status in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.use { input ->
                BufferedReader(InputStreamReader(input, StandardCharsets.UTF_8)).readText()
            }
            PdsEnrollmentBindingCore.FetchResult(status, text)
        } finally {
            conn.disconnect()
        }
    }
}

package com.iips.launcher.security

import android.content.Context
import java.io.File

/**
 * Utility class for security checks like root detection.
 */
object SecurityUtils {

    /**
     * Checks if the device is likely rooted.
     */
    fun isDeviceRooted(): Boolean {
        return checkRootMethod1() || checkRootMethod2() || checkRootMethod3()
    }

    private fun checkRootMethod1(): Boolean {
        val buildTags = android.os.Build.TAGS
        return buildTags != null && buildTags.contains("test-keys")
    }

    private fun checkRootMethod2(): Boolean {
        val paths = arrayOf(
            "/system/app/Superuser.apk",
            "/sbin/su",
            "/system/bin/su",
            "/system/xbin/su",
            "/data/local/xbin/su",
            "/data/local/bin/su",
            "/system/sd/xbin/su",
            "/system/bin/failsafe/su",
            "/data/local/su",
            "/su/bin/su"
        )
        for (path in paths) {
            if (File(path).exists()) return true
        }
        return false
    }

    private fun checkRootMethod3(): Boolean {
        var process: Process? = null
        return try {
            process = Runtime.getRuntime().exec(arrayOf("/system/xbin/which", "su"))
            val reader = process.inputStream.bufferedReader()
            reader.readLine() != null
        } catch (t: Throwable) {
            false
        } finally {
            process?.destroy()
        }
    }

    /**
     * Verifies an HMAC-SHA256 signature for the given data using constant-time comparison.
     */
    fun verifyHmacSignature(data: String, signature: String?, secret: String): Boolean {
        if (signature == null) return false
        return try {
            val hmacKey = javax.crypto.spec.SecretKeySpec(secret.toByteArray(), "HmacSHA256")
            val mac = javax.crypto.Mac.getInstance("HmacSHA256")
            mac.init(hmacKey)
            val computedHash = mac.doFinal(data.toByteArray())
            // Convert to base64 or hex? The user suggested Base64 for X-Signature: <base64_hmac>
            val expectedBase64 = android.util.Base64.encodeToString(computedHash, android.util.Base64.NO_WRAP)
            
            // Fallback to hex if backend uses hex
            val hexString = computedHash.joinToString("") { "%02x".format(it) }
            
            secureCompare(expectedBase64, signature) || secureCompare(hexString, signature)
        } catch (e: Exception) {
            false
        }
    }

    /**
     * Advanced HMAC verification with Replay Protection (Timestamp & Nonce) and Key Derivation.
     */
    fun verifyHmac(
        context: Context,
        payload: String,
        signature: String?,
        secret: String,
        timestamp: String?,
        nonce: String?
    ): Boolean {
        if (signature == null || timestamp == null || nonce == null) {
            android.util.Log.e("SecurityUtils", "Missing signature headers")
            return false
        }
        
        // 1. Replay Protection: Timestamp Window (5 minutes)
        val tsLong = timestamp.toLongOrNull() ?: return false
        val now = System.currentTimeMillis()
        val ALLOWED_WINDOW = 5 * 60 * 1000 
        if (Math.abs(now - tsLong) > ALLOWED_WINDOW) {
            android.util.Log.e("SecurityUtils", "Replay protection: Timestamp outside allowed window")
            return false
        }
        
        // 2. Replay Protection: Nonce Cache
        if (com.iips.launcher.storage.SecurePreferences.isNonceReplayed(context, nonce)) {
            android.util.Log.e("SecurityUtils", "Replay protection: Nonce already used")
            return false
        }
        
        if (secret.isBlank()) {
            android.util.Log.e("SecurityUtils", "Empty secret supplied to verifyHmac; failing closed")
            return false
        }
        val derivedKey = sha256(secret)
        
        // 4. HMAC Verification over payload + timestamp + nonce
        val dataToHash = payload + timestamp + nonce
        return verifyHmacSignature(dataToHash, signature, derivedKey)
    }

    /**
     * Secure constant-time string comparison to prevent timing attacks.
     */
    fun secureCompare(a: String, b: String): Boolean {
        if (a.length != b.length) return false
        var result = 0
        for (i in a.indices) {
            result = result or (a[i].toInt() xor b[i].toInt())
        }
        return result == 0
    }

    /**
     * Calculates SHA-256 hash of a string payload.
     */
    fun sha256(data: String): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        val hash = digest.digest(data.toByteArray())
        return hash.joinToString("") { "%02x".format(it) }
    }

    /**
     * Calculates the SHA-256 checksum of a file.
     */
    fun calculateFileSha256(file: File): String {
        return file.inputStream().use { input ->
            val digest = java.security.MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(8192)
            var bytesRead = input.read(buffer)
            while (bytesRead != -1) {
                digest.update(buffer, 0, bytesRead)
                bytesRead = input.read(buffer)
            }
            digest.digest().joinToString("") { "%02x".format(it) }
        }
    }
    /**
     * Retrieves the hardware serial number of the device, with fallback options.
     */
    fun getSerialNumber(context: Context): String {
        getHardwareSerialNumber(context)?.let { return it }

        try {
            val androidId = android.provider.Settings.Secure.getString(
                context.contentResolver,
                android.provider.Settings.Secure.ANDROID_ID
            )
            if (!androidId.isNullOrBlank() && !androidId.equals("unknown", ignoreCase = true)) {
                return androidId
            }
        } catch (e: Exception) {
            // Ignore
        }

        return "unknown_serial"
    }

    /**
     * Retrieves only the hardware serial number of the device, returning null if it's not available.
     * The Settings About serial and `ro.serialno` are preferred over `Build.getSerial()`, because
     * some POS firmware reports a 16-hex identifier from `Build.getSerial()` while About shows the
     * real serial.
     */
    fun getHardwareSerialNumber(context: Context): String? {
        // ANFU's `ro.serialno` is the board ID; the terminal SN comes from the vendor SDK.
        if (AnfuSerialReader.isAnfuDevice()) return AnfuSerialReader.read(context)
        // Nexgo's `ro.serialno` is the board ID; the terminal SN is published separately.
        if (isNexgoDevice(android.os.Build.BRAND, android.os.Build.MANUFACTURER)) {
            nexgoSerial(readSystemProperty("ro.sys.xgd.dsn"), readSystemProperty("ro.ums.manufacturer.info"))
                ?.let { return it }
        }
        // Dspread hides `ro.serialno` from apps and publishes the terminal SN separately.
        if (isDspreadDevice(android.os.Build.BRAND, android.os.Build.MANUFACTURER)) {
            firstUsableHardwareSerial(
                listOf(
                    readSystemProperty("ro.product.serial"),
                    readSystemProperty("ro.boot.serialno"),
                    readSystemProperty("vendor.gsm.serial")?.trim()?.substringBefore(' '),
                ),
            )?.let { return it }
        }
        // NEWPOS's `ro.serialno` is the board ID; the terminal SN comes from the vendor SDK.
        if (NewposSerialReader.isNewposDevice()) return NewposSerialReader.read(context)
        return firstUsableHardwareSerial(hardwareSerialCandidates())
    }

    internal fun isDspreadDevice(brand: String?, manufacturer: String?): Boolean =
        listOf(brand, manufacturer).any { it?.contains("dspread", ignoreCase = true) == true }

    internal fun isNexgoDevice(brand: String?, manufacturer: String?): Boolean =
        listOf(brand, manufacturer).any {
            it?.contains("nexgo", ignoreCase = true) == true || it?.contains("xinguodu", ignoreCase = true) == true
        }

    internal fun nexgoSerial(dsn: String?, manufacturerInfo: String?): String? {
        val listed = manufacturerInfo?.split('|')?.takeIf { it.size >= 3 && it[0].equals("XGD", true) }?.get(2)
        return listOf(dsn, listed)
            .map { it?.trim().orEmpty() }
            .firstOrNull { it.matches(Regex("^[A-Za-z0-9_-]{4,64}$")) && !it.equals("unknown", ignoreCase = true) }
    }

    internal fun firstUsableHardwareSerial(candidates: List<String?>): String? {
        for (candidate in candidates) {
            val value = candidate?.trim().orEmpty()
            if (value.isEmpty()) continue
            if (value.equals("unknown", ignoreCase = true) || value.equals("unknown_serial", ignoreCase = true)) continue
            if (value.equals("0123456789ABCDEF", ignoreCase = true)) continue
            if (value.matches(Regex("^[0-9a-fA-F]{16}$"))) continue
            return value
        }
        return null
    }

    private fun hardwareSerialCandidates(): List<String?> {
        return listOf(
            readSystemProperty("ro.serialno"),
            readSystemProperty("dev.serialno"),
            readSystemProperty("ril.serialnumber"),
            readBuildSerial(),
            readLegacyBuildSerial(),
        )
    }

    private fun readSystemProperty(key: String): String? {
        return try {
            val c = Class.forName("android.os.SystemProperties")
            val get = c.getMethod("get", String::class.java)
            get.invoke(c, key) as? String
        } catch (_: Exception) {
            null
        }
    }

    private fun readBuildSerial(): String? {
        return try {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                android.os.Build.getSerial()
            } else {
                readLegacyBuildSerial()
            }
        } catch (_: SecurityException) {
            readLegacyBuildSerial()
        } catch (_: Exception) {
            null
        }
    }

    private fun readLegacyBuildSerial(): String? {
        return try {
            @Suppress("DEPRECATION")
            android.os.Build.SERIAL
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Retrieves the hardware serial number of the device, retrying briefly if unavailable.
     * Must not loop forever — indefinite retry blocks PDS enrollment on OEM terminals
     * where hardware serial is delayed or permanently unavailable without DO grants.
     */
    suspend fun getHardwareSerialNumberWithRetry(context: Context): String {
        repeat(SERIAL_RETRY_ATTEMPTS) { attempt ->
            val serial = if (AnfuSerialReader.isAnfuDevice() || NewposSerialReader.isNewposDevice()) {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { getHardwareSerialNumber(context) }
            } else {
                getHardwareSerialNumber(context)
            }
            if (!serial.isNullOrBlank()) {
                return serial
            }
            android.util.Log.w(
                "SecurityUtils",
                "Device hardware serial number not available (attempt ${attempt + 1}/$SERIAL_RETRY_ATTEMPTS)",
            )
            kotlinx.coroutines.delay(SERIAL_RETRY_DELAY_MS)
        }
        val fallback = getSerialNumber(context)
        android.util.Log.w(
            "SecurityUtils",
            "Hardware serial unavailable after retries; using fallback identity source",
        )
        return fallback
    }

    private const val SERIAL_RETRY_ATTEMPTS = 5
    private const val SERIAL_RETRY_DELAY_MS = 1_000L

    /**
     * Calculates the Dotoid fingerprint_hash (§4).
     * Format: SHA256Hex(manufacturer | model | (serial ?: "no_serial"))
     */
    fun calculateFingerprintHash(context: Context, serialNumber: String? = null): String {
        val manufacturer = android.os.Build.MANUFACTURER
        val model = android.os.Build.MODEL
        val serial = serialNumber ?: getSerialNumber(context)
        val raw = "$manufacturer|$model|$serial"
        return sha256(raw)
    }
}

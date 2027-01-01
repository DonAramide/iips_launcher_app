package com.iips.launcher.security

import android.content.Context
import android.os.Build
import android.os.Looper
import android.util.Log
import java.io.File
import java.lang.reflect.Proxy
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit

/** Reads the NEWPOS terminal SN from the firmware `com.pos.device` library. */
internal object NewposSerialReader {
    private const val TAG = "NewposSerial"
    private const val TIMEOUT_MS = 4_000L
    private const val CACHE_FILE = "newpos_serial"

    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, TAG).apply { isDaemon = true } }
    @Volatile private var cached: String? = null
    private var pending: Future<String?>? = null

    fun isNewposDevice(brand: String? = Build.BRAND, manufacturer: String? = Build.MANUFACTURER): Boolean =
        listOf(brand, manufacturer).any { it?.contains("newpos", ignoreCase = true) == true }

    internal fun normalize(raw: String?): String? {
        val value = raw?.trim { it.isWhitespace() || it == '\u0000' }.orEmpty()
        return value.takeIf { it.matches(Regex("^[A-Za-z0-9_-]{4,64}$")) && !it.equals("unknown", true) }
    }

    fun read(context: Context): String? {
        cached?.let { return it }
        val app = context.applicationContext ?: context
        val store = File(app.noBackupFilesDir, CACHE_FILE)
        normalize(runCatching { store.readText() }.getOrNull())?.let {
            cached = it
            return it
        }
        val task = synchronized(this) {
            pending?.takeUnless { it.isDone } ?: worker.submit<String?> {
                val serial = runCatching { fetch(app) }
                    .onFailure { Log.w(TAG, "NEWPOS SN read failed: ${it.javaClass.simpleName}") }
                    .getOrNull()
                if (serial != null) {
                    cached = serial
                    runCatching { store.writeText(serial) }
                }
                serial
            }.also { pending = it }
        }
        // The firmware SDK connects on the main looper, so never wait for it there.
        if (Looper.myLooper() == Looper.getMainLooper()) return cached
        return runCatching { task.get(TIMEOUT_MS + 1_000L, TimeUnit.MILLISECONDS) }.getOrNull()
    }

    private fun fetch(app: Context): String? {
        val manager = Class.forName("com.pos.device.SDKManager")
        val callbackType = Class.forName("com.pos.device.SDKManagerCallback")
        val ready = CountDownLatch(1)
        val callback = Proxy.newProxyInstance(callbackType.classLoader, arrayOf(callbackType)) { proxy, method, args ->
            when (method.name) {
                "onFinish" -> { ready.countDown(); null }
                "hashCode" -> System.identityHashCode(proxy)
                "equals" -> proxy === args?.firstOrNull()
                "toString" -> TAG
                else -> null
            }
        }
        manager.getMethod("init", Context::class.java, callbackType).invoke(null, app, callback)
        if (!ready.await(TIMEOUT_MS, TimeUnit.MILLISECONDS)) return null
        val config = Class.forName("com.pos.device.config.DevConfig")
        return normalize(config.getMethod("getSN").invoke(null) as? String)
    }
}

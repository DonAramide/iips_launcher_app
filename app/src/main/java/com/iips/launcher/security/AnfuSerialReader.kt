package com.iips.launcher.security

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Build
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import android.util.Log
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit

/** Reads the ANFU terminal SN from the vendor SDK service. */
internal object AnfuSerialReader {
    private const val TAG = "AnfuSerial"
    private const val SERVICE_PACKAGE = "com.szanfu.sdk.service"
    private const val SERVICE_ACTION = "com.szanfu.sdk.service.SDK_SERVICE"
    private const val MANAGER = "com.szanfu.sdk.api.ISdkServiceManager"
    private const val SYSTEM = "com.szanfu.sdk.api.system.ISystemBinderService"
    private const val TRANSACTION_GET_SERVICE = IBinder.FIRST_CALL_TRANSACTION
    private const val TRANSACTION_GET_SN = IBinder.FIRST_CALL_TRANSACTION + 9
    private const val SERVICE_ID_SYSTEM = 1
    private const val TIMEOUT_MS = 4_000L
    private const val CACHE_FILE = "anfu_serial"

    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, TAG).apply { isDaemon = true } }
    private val callbacks = Executors.newSingleThreadExecutor { r -> Thread(r, "$TAG-cb").apply { isDaemon = true } }
    @Volatile private var cached: String? = null
    private var pending: Future<String?>? = null

    fun isAnfuDevice(brand: String? = Build.BRAND, manufacturer: String? = Build.MANUFACTURER): Boolean =
        listOf(brand, manufacturer).any { it?.contains("anfu", ignoreCase = true) == true }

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
                    .onFailure { Log.w(TAG, "ANFU SN read failed: ${it.javaClass.simpleName}") }
                    .getOrNull()
                if (serial != null) {
                    cached = serial
                    runCatching { store.writeText(serial) }
                }
                serial
            }.also { pending = it }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) return cached
        return runCatching { task.get(TIMEOUT_MS + 1_000L, TimeUnit.MILLISECONDS) }.getOrNull()
    }

    private fun fetch(app: Context): String? {
        val latch = CountDownLatch(1)
        var binder: IBinder? = null
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                binder = service
                latch.countDown()
            }
            override fun onServiceDisconnected(name: ComponentName?) = Unit
            override fun onNullBinding(name: ComponentName?) = latch.countDown()
            override fun onBindingDied(name: ComponentName?) = latch.countDown()
        }
        val intent = Intent(SERVICE_ACTION).setPackage(SERVICE_PACKAGE)
        val flags = Context.BIND_AUTO_CREATE or Context.BIND_NOT_FOREGROUND
        try {
            val bound = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                app.bindService(intent, flags, callbacks, connection)
            } else {
                app.bindService(intent, connection, flags)
            }
            if (!bound || !latch.await(TIMEOUT_MS, TimeUnit.MILLISECONDS)) return null
            val manager = binder ?: return null
            val system = transact(manager, MANAGER, TRANSACTION_GET_SERVICE, { writeInt(SERVICE_ID_SYSTEM) }) {
                readStrongBinder()
            } ?: return null
            return normalize(transact(system, SYSTEM, TRANSACTION_GET_SN, {}) { readString() })
        } finally {
            runCatching { app.unbindService(connection) }
        }
    }

    private fun <T> transact(
        binder: IBinder,
        descriptor: String,
        code: Int,
        write: Parcel.() -> Unit,
        read: Parcel.() -> T,
    ): T? {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(descriptor)
            data.write()
            if (!binder.transact(code, data, reply, 0)) return null
            reply.readException()
            return reply.read()
        } finally {
            reply.recycle()
            data.recycle()
        }
    }
}

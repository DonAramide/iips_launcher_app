package com.iips.launcher.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.util.Log
import android.util.Size
import android.view.View
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.barcode.BarcodeScanner
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import com.iips.launcher.R
import com.iips.launcher.security.UrovoDevice
import com.iips.launcher.security.pds.QrProvisioningPayloadParser
import java.util.concurrent.Executors

/**
 * Full-screen QR scanner.
 *
 * Decodes QR codes. If the payload is JSON it extracts:
 *   - "enrollment_token"
 *   - "backend_url"
 *   - "tenant_id"
 *   - "institute_code" / "institution_code"
 * Otherwise the raw string is returned as the token.
 *
 * RESULT_OK extras:
 *   [EXTRA_TOKEN]       — enrollment token
 *   [EXTRA_BACKEND_URL] — backend URL (may be empty)
 *   [EXTRA_TENANT_ID]   — tenant UUID (may be empty)
 */
class QrScannerActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_TOKEN       = "scanned_value"
        const val EXTRA_BACKEND_URL = "scanned_backend_url"
        const val EXTRA_TENANT_ID   = "scanned_tenant_id"
        const val EXTRA_INSTITUTE_CODE = "scanned_institute_code"
        private const val TAG = "QrScanner"
        private const val REQUEST_CAMERA = 1001
    }

    private lateinit var previewView: PreviewView
    private lateinit var tvStatus: TextView
    private val cameraExecutor = Executors.newSingleThreadExecutor()
    private var resultDelivered = false
    private var debugScanReceiver: android.content.BroadcastReceiver? = null

    // Target specific format for better performance on dense codes
    private val scannerOptions = BarcodeScannerOptions.Builder()
        .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
        .build()
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_qr_scanner)

        previewView = findViewById(R.id.preview_view)
        tvStatus    = findViewById(R.id.tv_scan_hint)

        findViewById<Button>(R.id.btn_cancel).setOnClickListener {
            setResult(RESULT_CANCELED)
            finish()
        }

        checkPermissionAndStart()

        if (com.iips.launcher.BuildConfig.DEBUG) {
            debugScanReceiver = object : android.content.BroadcastReceiver() {
                override fun onReceive(context: android.content.Context?, intent: Intent?) {
                    val token = intent?.getStringExtra("token")
                    val backendUrl = intent?.getStringExtra("backend_url")
                    val tenantId = intent?.getStringExtra("tenant_id")
                    Log.i(TAG, "Simulating QR Scan via Debug Broadcast: token=$token, backendUrl=$backendUrl, tenant=${!tenantId.isNullOrBlank()}")
                    if (!resultDelivered && !token.isNullOrBlank()) {
                        resultDelivered = true
                        setResult(RESULT_OK, Intent().apply {
                            putExtra(EXTRA_TOKEN, token)
                            putExtra(EXTRA_BACKEND_URL, backendUrl ?: "")
                            putExtra(EXTRA_TENANT_ID, tenantId ?: "")
                        })
                        finish()
                    }
                }
            }
            registerReceiver(debugScanReceiver, android.content.IntentFilter("com.iips.launcher.DEBUG_SCAN"))
        }
    }

    private fun checkPermissionAndStart() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
            == PackageManager.PERMISSION_GRANTED
        ) {
            startCamera()
        } else {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), REQUEST_CAMERA)
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_CAMERA &&
            grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED
        ) {
            startCamera()
        } else {
            showStatus("Camera permission denied — cannot scan QR code", error = true)
            Toast.makeText(this, "Camera permission required", Toast.LENGTH_LONG).show()
        }
    }

    // ── Camera ───────────────────────────────────────────────────────────────

    private fun startCamera() {
        showStatus("Point camera at QR code", error = false)

        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)
        cameraProviderFuture.addListener({
            try {
                val cameraProvider = cameraProviderFuture.get()

                // Set target resolution to match ImageAnalysis aspect ratio
                val preview = Preview.Builder()
                    .setTargetResolution(Size(1280, 720))
                    .build().also {
                        it.setSurfaceProvider(previewView.surfaceProvider)
                    }

                val imageAnalysis = ImageAnalysis.Builder()
                    .setTargetResolution(Size(1280, 720))
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()

                var frameCount = 0
                val scanner = BarcodeScanning.getClient(scannerOptions)
                imageAnalysis.setAnalyzer(cameraExecutor, BarcodeAnalyzer(scanner) { rawValue ->
                    if (!resultDelivered) {
                        resultDelivered = true
                        handleScannedValue(rawValue)
                    }
                }.apply {
                    onFrameAnalyzed = {
                        frameCount++
                        if (frameCount % 10 == 0) {
                            runOnUiThread {
                                tvStatus.text = "Scanning... ($frameCount frames)"
                            }
                        }
                    }
                })

                cameraProvider.unbindAll()
                val cameraSelector = enrollmentCameraSelector(cameraProvider)
                val camera = cameraProvider.bindToLifecycle(
                    this,
                    cameraSelector,
                    preview,
                    imageAnalysis
                )

                // Set up touch listener on previewView to perform tap-to-focus
                previewView.setOnTouchListener { _, event ->
                    if (event.action == android.view.MotionEvent.ACTION_DOWN) {
                        try {
                            val factory = previewView.meteringPointFactory
                            val point = factory.createPoint(event.x, event.y)
                            val action = androidx.camera.core.FocusMeteringAction.Builder(point, androidx.camera.core.FocusMeteringAction.FLAG_AF)
                                .setAutoCancelDuration(3, java.util.concurrent.TimeUnit.SECONDS)
                                .build()
                            camera.cameraControl.startFocusAndMetering(action)
                        } catch (e: Exception) {
                            Log.e(TAG, "Failed to trigger tap-to-focus", e)
                        }
                    }
                    true
                }

                Log.i(TAG, "Camera bound successfully with matching aspect ratios and tap-to-focus")

            } catch (e: Exception) {
                Log.e(TAG, "Camera start failed", e)
                showStatus("Camera failed: ${e.message}", error = true)
            }
        }, ContextCompat.getMainExecutor(this))
    }

    // ── Parsing ──────────────────────────────────────────────────────────────

    private fun handleScannedValue(rawValue: String) {
        Log.i(TAG, "Scanned raw length=${rawValue.length}")
        val parsed = QrProvisioningPayloadParser.parse(rawValue)
        val token = parsed.enrollmentToken
        if (token.isBlank()) {
            Log.w(TAG, "Empty token after parse — allowing rescan")
            resultDelivered = false
            showStatus("Could not read token. Try again.", error = true)
            return
        }
        Log.i(TAG, "JSON QR — token=true, backend=${parsed.backendUrl != null}, tenant=${parsed.tenantId != null}, institute=${parsed.instituteCode != null}")
        setResult(RESULT_OK, Intent().apply {
            putExtra(EXTRA_TOKEN, token)
            putExtra(EXTRA_BACKEND_URL, parsed.backendUrl ?: "")
            putExtra(EXTRA_TENANT_ID, parsed.tenantId ?: "")
            putExtra(EXTRA_INSTITUTE_CODE, parsed.instituteCode ?: "")
        })
        finish()
    }

    private fun enrollmentCameraSelector(cameraProvider: ProcessCameraProvider): CameraSelector {
        val hasBack = cameraProvider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)
        val hasFront = cameraProvider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA)
        val useFront = UrovoDevice.isUrovoDevice() &&
            UrovoDevice.preferFrontCamera(hasBackCamera = hasBack, hasFrontCamera = hasFront)
        Log.i(TAG, "Enrollment camera urovo=${UrovoDevice.isUrovoDevice()} back=$hasBack front=$hasFront useFront=$useFront")
        return if (useFront) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
    }

    private fun showStatus(message: String, error: Boolean) {
        runOnUiThread {
            tvStatus.text = message
            tvStatus.setTextColor(
                ContextCompat.getColor(
                    this,
                    if (error) android.R.color.holo_red_light else android.R.color.white
                )
            )
            tvStatus.visibility = View.VISIBLE
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        cameraExecutor.shutdown()
        if (com.iips.launcher.BuildConfig.DEBUG && debugScanReceiver != null) {
            try {
                unregisterReceiver(debugScanReceiver)
            } catch (e: Exception) {
                Log.w(TAG, "Failed to unregister debugScanReceiver", e)
            }
        }
    }

    // ── Analyser ─────────────────────────────────────────────────────────────

    private class BarcodeAnalyzer(
        private val scanner: BarcodeScanner,
        private val onDetected: (String) -> Unit
    ) : ImageAnalysis.Analyzer {

        var onFrameAnalyzed: (() -> Unit)? = null

        @androidx.camera.core.ExperimentalGetImage
        override fun analyze(imageProxy: ImageProxy) {
            val mediaImage = imageProxy.image
            if (mediaImage == null) {
                Log.w("BarcodeAnalyzer", "analyze: mediaImage is null")
                imageProxy.close()
                return
            }

            val rotation = imageProxy.imageInfo.rotationDegrees

            try {
                val image = InputImage.fromMediaImage(mediaImage, rotation)
                scanner.process(image)
                    .addOnSuccessListener { barcodes ->
                        for (barcode in barcodes) {
                            val raw = barcode.rawValue
                            if (!raw.isNullOrBlank()) {
                                Log.d("BarcodeAnalyzer", "detected QR payload length=${raw.length}")
                                onDetected(raw)
                                return@addOnSuccessListener
                            }
                        }
                    }
                    .addOnFailureListener { e ->
                        Log.e("BarcodeAnalyzer", "process failure: ${e.message}", e)
                    }
                    .addOnCompleteListener {
                        onFrameAnalyzed?.invoke()
                        imageProxy.close()
                    }
            } catch (e: Exception) {
                Log.e("BarcodeAnalyzer", "Error during frame analysis", e)
                imageProxy.close()
            }
        }
    }
}

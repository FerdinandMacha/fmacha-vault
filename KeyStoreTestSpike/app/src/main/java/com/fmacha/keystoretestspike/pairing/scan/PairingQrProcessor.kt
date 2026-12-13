package com.fmacha.keystoretestspike.pairing.scan

import android.graphics.Bitmap
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.BarcodeScanner
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.common.InputImage
import java.util.concurrent.atomic.AtomicBoolean

/** Decodes a QR payload and hands its text to the pairing flow without logging it. */
class PairingQrProcessor(
    private val onScannedText: (String) -> Unit,
    private val onFailure: () -> Unit,
) : AutoCloseable {
    private val completed = AtomicBoolean(false)
    private val closed = AtomicBoolean(false)
    private val options = BarcodeScannerOptions.Builder()
        .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
        .build()

    val barcodeScanner: BarcodeScanner = BarcodeScanning.getClient(options)

    /** Supports callers that already have a bitmap, such as a captured or selected QR image. */
    fun processScannedQrCode(bitmap: Bitmap) {
        if (closed.get() || completed.get()) return
        barcodeScanner.process(InputImage.fromBitmap(bitmap, 0))
            .addOnSuccessListener { barcodes -> processScannedQrCode(barcodes) }
            .addOnFailureListener { reportFailure() }
    }

    fun processScannedQrCode(barcodes: List<Barcode>?) {
        val rawText = barcodes?.firstNotNullOfOrNull { it.rawValue } ?: return
        if (!closed.get() && completed.compareAndSet(false, true)) {
            onScannedText(rawText)
        }
    }

    fun reportFailure() {
        if (!closed.get() && completed.compareAndSet(false, true)) onFailure()
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) barcodeScanner.close()
    }
}

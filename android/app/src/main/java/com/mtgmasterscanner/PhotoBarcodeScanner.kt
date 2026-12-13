package com.mtgmasterscanner

import android.graphics.Bitmap
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * Runs ML Kit barcode detection over a still [Bitmap] — used for photos
 * captured from the Meta glasses (GlassesCameraSource), where there is no
 * CameraX frame stream to analyze.
 *
 * The format set intentionally matches [BarcodeAnalyzer] exactly (UPC-A/E,
 * EAN-8/13, Code 128/39) so a product that scans with the phone camera
 * scans identically from a glasses photo. Keep the two lists in sync.
 * The returned raw value feeds the same ScannerApp.handleUpc flow as the
 * live camera path.
 */
object PhotoBarcodeScanner {

    private val scanner = BarcodeScanning.getClient(
        BarcodeScannerOptions.Builder()
            .setBarcodeFormats(
                Barcode.FORMAT_UPC_A,
                Barcode.FORMAT_UPC_E,
                Barcode.FORMAT_EAN_8,
                Barcode.FORMAT_EAN_13,
                Barcode.FORMAT_CODE_128,
                Barcode.FORMAT_CODE_39,
            )
            .build()
    )

    /** First barcode value found in [bitmap], or null when there is none
     *  (or detection fails). Glasses captures are already upright, so no
     *  rotation is applied. */
    suspend fun scan(bitmap: Bitmap): String? = suspendCancellableCoroutine { cont ->
        val input = InputImage.fromBitmap(bitmap, 0)
        scanner.process(input)
            .addOnSuccessListener { barcodes ->
                if (cont.isActive) cont.resume(barcodes.firstOrNull()?.rawValue)
            }
            .addOnFailureListener {
                if (cont.isActive) cont.resume(null)
            }
    }
}

package com.mtgmasterscanner

import androidx.annotation.OptIn
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage

/**
 * CameraX analyzer backed by ML Kit's bundled barcode model (fully offline).
 * Restricted to the retail formats found on sealed product (UPC-A/E, EAN-8/13)
 * plus Code 128/39, which some distributors use on case labels.
 *
 * The [gate] callback decides whether a detection is acted on: the UI closes
 * the gate while an add sheet is open so one box doesn't trigger repeatedly.
 */
class BarcodeAnalyzer(
    private val gate: () -> Boolean,
    private val onBarcode: (String) -> Unit,
) : ImageAnalysis.Analyzer {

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

    private var lastValue: String? = null
    private var lastTime: Long = 0

    @OptIn(ExperimentalGetImage::class)
    override fun analyze(imageProxy: ImageProxy) {
        val mediaImage = imageProxy.image
        if (mediaImage == null) {
            imageProxy.close()
            return
        }
        val input = InputImage.fromMediaImage(mediaImage, imageProxy.imageInfo.rotationDegrees)
        scanner.process(input)
            .addOnSuccessListener { barcodes ->
                val value = barcodes.firstOrNull()?.rawValue
                if (value != null && gate()) {
                    val now = System.currentTimeMillis()
                    // Debounce: same code re-reported at most once per 2 s.
                    if (value != lastValue || now - lastTime > 2_000) {
                        lastValue = value
                        lastTime = now
                        onBarcode(value)
                    }
                }
            }
            .addOnCompleteListener { imageProxy.close() }
    }
}

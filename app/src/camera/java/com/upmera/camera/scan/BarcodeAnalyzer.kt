package com.upmera.camera.scan

import androidx.annotation.OptIn
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage

/**
 * Reads QR codes and barcodes (all formats) from camera frames. Stops reporting
 * after the first hit until [resume] is called.
 */
class BarcodeAnalyzer(private val onFound: (Barcode) -> Unit) : ImageAnalysis.Analyzer {

    private val scanner = BarcodeScanning.getClient()

    @Volatile
    private var paused = false

    fun resume() {
        paused = false
    }

    @OptIn(ExperimentalGetImage::class)
    override fun analyze(proxy: ImageProxy) {
        val image = proxy.image
        if (paused || image == null) {
            proxy.close()
            return
        }
        val input = InputImage.fromMediaImage(image, proxy.imageInfo.rotationDegrees)
        scanner.process(input)
            .addOnSuccessListener { barcodes ->
                val hit = barcodes.firstOrNull { !it.rawValue.isNullOrEmpty() }
                if (hit != null && !paused) {
                    paused = true
                    onFound(hit)
                }
            }
            .addOnCompleteListener { proxy.close() }
    }

    fun close() = scanner.close()
}

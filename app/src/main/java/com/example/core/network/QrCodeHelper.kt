package com.example.core.network

import android.graphics.Bitmap
import android.graphics.Color
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeWriter

/**
 * Fully offline QR generation & decoding powered by ZXing core (no Play Services).
 */
object QrCodeHelper {

    fun generateQrBitmap(content: String, sizePx: Int = 512): Bitmap? {
        if (content.isBlank()) return null
        return runCatching {
            val bitMatrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx)
            val width = bitMatrix.width
            val height = bitMatrix.height
            val pixels = IntArray(width * height)
            for (y in 0 until height) {
                val offset = y * width
                for (x in 0 until width) {
                    pixels[offset + x] = if (bitMatrix[x, y]) Color.BLACK else Color.WHITE
                }
            }
            Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
                setPixels(pixels, 0, width, 0, 0, width, height)
            }
        }.getOrNull()
    }

    fun decodeYuvFrame(
        yPlane: ByteArray,
        width: Int,
        height: Int,
        rowStride: Int,
    ): String? {
        return runCatching {
            val packed = if (rowStride == width) {
                yPlane
            } else {
                ByteArray(width * height).also { out ->
                    for (row in 0 until height) {
                        val srcStart = row * rowStride
                        val length = minOf(width, yPlane.size - srcStart)
                        if (length > 0) {
                            System.arraycopy(yPlane, srcStart, out, row * width, length)
                        }
                    }
                }
            }
            val source = PlanarYUVLuminanceSource(
                packed,
                width,
                height,
                0,
                0,
                width,
                height,
                false,
            )
            val bitmap = BinaryBitmap(HybridBinarizer(source))
            val hints = mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE))
            MultiFormatReader().decode(bitmap, hints).text
        }.getOrNull()
    }
}

package com.meudisco.app

import android.graphics.Bitmap
import android.graphics.Color
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/** Transforma o link que o TDLib manda no quadrado que a camera le. */
object Qr {

  fun desenhar(texto: String, lado: Int = 640): Bitmap? = try {
    val matriz = QRCodeWriter().encode(
      texto,
      BarcodeFormat.QR_CODE,
      lado,
      lado,
      mapOf(
        EncodeHintType.MARGIN to 1,
        EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
        EncodeHintType.CHARACTER_SET to "UTF-8",
      ),
    )
    val l = matriz.width
    val a = matriz.height
    val pontos = IntArray(l * a)
    for (y in 0 until a) {
      val linha = y * l
      for (x in 0 until l) {
        pontos[linha + x] = if (matriz[x, y]) Color.BLACK else Color.WHITE
      }
    }
    Bitmap.createBitmap(l, a, Bitmap.Config.ARGB_8888).apply {
      setPixels(pontos, 0, l, 0, 0, l, a)
    }
  } catch (_: Throwable) {
    null
  }
}

package com.meudisco.app

import android.content.Intent
import android.net.Uri
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * O que chegou pelo botao Compartilhar do Android. A Activity larga aqui;
 * a tela pega e manda para a fila de envio.
 */
object Recebidos {

  val chegando = MutableStateFlow<List<Uri>>(emptyList())

  fun pegarDe(intent: Intent?) {
    if (intent == null) return
    val novos: List<Uri> = when (intent.action) {
      Intent.ACTION_SEND -> listOfNotNull(umaUri(intent, Intent.EXTRA_STREAM))
      Intent.ACTION_SEND_MULTIPLE -> varias(intent)
      else -> emptyList()
    }
    if (novos.isNotEmpty()) chegando.value = chegando.value + novos
  }

  fun limpar() {
    chegando.value = emptyList()
  }

  @Suppress("DEPRECATION")
  private fun umaUri(intent: Intent, chave: String): Uri? =
    if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(chave, Uri::class.java)
    else intent.getParcelableExtra(chave)

  @Suppress("DEPRECATION")
  private fun varias(intent: Intent): List<Uri> =
    (if (Build.VERSION.SDK_INT >= 33)
      intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
    else
      intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)) ?: emptyList()
}

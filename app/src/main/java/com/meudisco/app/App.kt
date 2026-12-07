package com.meudisco.app

import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

class App : Application() {

  override fun onCreate() {
    super.onCreate()
    atual = this
    Td.iniciar(this)

    // Internet de volta e fila com coisa parada: retomar sozinho.
    CoroutineScope(Dispatchers.Default).launch {
      Td.linha.collect { como ->
        if (como == Linha.BOA && Fila.esperando.value.isNotEmpty()) {
          ServicoTransferencia.acordar(this@App)
        }
      }
    }
  }

  companion object {
    @Volatile private var atual: App? = null

    /** O disco do app. Existe desde o onCreate, inclusive para o DocumentsProvider. */
    val disco: Disco by lazy { Disco(requireNotNull(atual) { "App ainda nao subiu" }) }
  }
}

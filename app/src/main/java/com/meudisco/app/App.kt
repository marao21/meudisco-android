package com.meudisco.app

import android.app.Application

class App : Application() {

  override fun onCreate() {
    super.onCreate()
    atual = this
    Td.iniciar(this)
  }

  companion object {
    @Volatile private var atual: App? = null

    /** O disco do app. Existe desde o onCreate, inclusive para o DocumentsProvider. */
    val disco: Disco by lazy { Disco(requireNotNull(atual) { "App ainda nao subiu" }) }
  }
}

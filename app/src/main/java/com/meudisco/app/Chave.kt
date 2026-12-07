package com.meudisco.app

import android.content.Context

/**
 * O apiId/apiHash do Telegram. Pode vir de duas portas:
 * do local.properties, na hora de compilar, ou digitado no proprio app.
 * O que foi digitado manda, para ninguem precisar recompilar nada.
 */
object Chave {

  private const val ARQ = "chave"
  private const val ID = "apiId"
  private const val HASH = "apiHash"

  private fun prefs(ctx: Context) = ctx.getSharedPreferences(ARQ, Context.MODE_PRIVATE)

  fun id(ctx: Context): Int {
    val guardado = prefs(ctx).getInt(ID, 0)
    return if (guardado != 0) guardado else BuildConfig.TG_API_ID
  }

  fun hash(ctx: Context): String {
    val guardado = prefs(ctx).getString(HASH, "") ?: ""
    return if (guardado.isNotBlank()) guardado else BuildConfig.TG_API_HASH
  }

  fun tem(ctx: Context): Boolean = id(ctx) != 0 && hash(ctx).isNotBlank()

  fun salvar(ctx: Context, id: Int, hash: String) {
    prefs(ctx).edit().putInt(ID, id).putString(HASH, hash.trim()).apply()
  }

  fun esquecer(ctx: Context) {
    prefs(ctx).edit().clear().apply()
  }
}

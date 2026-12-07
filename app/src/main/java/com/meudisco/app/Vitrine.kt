package com.meudisco.app

import android.content.Context

/**
 * O canal publico que serve de vitrine: so entra ali o que voce mandar
 * virar link. O disco em si continua nas Mensagens Salvas, privado.
 */
object Vitrine {

  private const val ARQ = "vitrine"
  private const val CHAT = "chatId"
  private const val USUARIO = "usuario"

  private fun prefs(ctx: Context) = ctx.getSharedPreferences(ARQ, Context.MODE_PRIVATE)

  fun chatId(ctx: Context): Long = prefs(ctx).getLong(CHAT, 0L)

  fun usuario(ctx: Context): String = prefs(ctx).getString(USUARIO, "") ?: ""

  fun existe(ctx: Context): Boolean = chatId(ctx) != 0L && usuario(ctx).isNotEmpty()

  fun guardar(ctx: Context, chatId: Long, usuario: String) {
    prefs(ctx).edit().putLong(CHAT, chatId).putString(USUARIO, usuario).apply()
  }

  fun esquecer(ctx: Context) {
    prefs(ctx).edit().clear().apply()
  }
}

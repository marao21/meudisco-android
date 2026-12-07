package com.meudisco.app

import java.net.HttpURLConnection
import java.net.URL

/**
 * O endereco do arquivo em si, terminando em .mp4 ou .jpg, que qualquer
 * navegador abre sem passar por pagina nenhuma.
 *
 * O Telegram serve a midia de canal publico pela CDN dele. A pagina de
 * incorporacao do post (`t.me/canal/123?embed=1`) traz esse endereco no
 * `<video src>` ou no fundo da foto; e so ler de la. O endereco e assinado,
 * mas a assinatura nao muda entre visitas: o link dura.
 */
object LinkDireto {

  private const val AGENTE = "Mozilla/5.0 (Android) MeuDisco"

  /** Devolve o .mp4/.jpg do post, ou null se a pagina nao expuser. */
  fun de(linkDoPost: String): String? {
    val html = baixarPagina(semParametros(linkDoPost) + "?embed=1") ?: return null
    return doVideo(html) ?: daFoto(html)
  }

  private fun semParametros(url: String) = url.substringBefore('?')

  private fun baixarPagina(url: String): String? = try {
    val c = (URL(url).openConnection() as HttpURLConnection).apply {
      requestMethod = "GET"
      setRequestProperty("User-Agent", AGENTE)
      connectTimeout = 15_000
      readTimeout = 15_000
      instanceFollowRedirects = true
    }
    if (c.responseCode in 200..299) c.inputStream.bufferedReader().use { it.readText() }
    else null
  } catch (_: Throwable) {
    null
  }

  private val VIDEO = Regex("""<video[^>]+src="(https://cdn\d*\.telesco\.pe/file/[^"]+)"""")

  private val FUNDO = Regex("""background-image:\s*url\('(https://cdn\d*\.telesco\.pe/file/[^']+)'\)""")

  private fun doVideo(html: String): String? =
    VIDEO.find(html)?.groupValues?.get(1)

  /**
   * A foto do post vem como fundo de um elemento. O retrato do canal tambem,
   * entao as que vierem logo depois de um "user_photo"/"author_photo" ficam
   * de fora.
   */
  private fun daFoto(html: String): String? {
    for (achado in FUNDO.findAll(html)) {
      val antes = html.substring(maxOf(0, achado.range.first - 180), achado.range.first)
      if ("user_photo" in antes || "author_photo" in antes) continue
      return achado.groupValues[1]
    }
    return null
  }
}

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
 *
 * Nem todo post expoe o arquivo. Acima de um certo tamanho a pagina diz
 * "Media is too big" e mostra so um borrao da capa -- que tambem e um
 * endereco da CDN. Confundir esse borrao com o video e o erro que esta
 * funcao precisa nao cometer: por isso, no fim, o endereco escolhido e
 * conferido no proprio servidor antes de valer.
 */
object LinkDireto {

  private const val AGENTE = "Mozilla/5.0 (Android) CloudBox"

  /** O que se espera achar, para nao devolver capa no lugar de filme. */
  enum class Quero { VIDEO, FOTO }

  /** Devolve o .mp4/.jpg do post, ou null se a pagina nao expuser. */
  fun de(linkDoPost: String, quero: Quero = Quero.VIDEO): String? {
    val html = baixarPagina(semParametros(linkDoPost) + "?embed=1") ?: return null

    // Nao da para olhar o aviso "media not supported" da pagina: ele vem
    // tambem em post que funciona, como texto reserva dentro do <video>.
    // O que separa um do outro e haver ou nao um <video src>.

    val achado = when (quero) {
      Quero.VIDEO -> doVideo(html)
      Quero.FOTO -> daFoto(html)
    } ?: return null

    return if (confere(achado, quero)) achado else null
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

  /** O servidor diz o que o endereco e. Video tem de ser video. */
  private fun confere(url: String, quero: Quero): Boolean = try {
    val c = (URL(url).openConnection() as HttpURLConnection).apply {
      requestMethod = "HEAD"
      setRequestProperty("User-Agent", AGENTE)
      connectTimeout = 15_000
      readTimeout = 15_000
      instanceFollowRedirects = true
    }
    val tipo = c.contentType.orEmpty().lowercase()
    val tamanho = c.getHeaderField("Content-Length")?.toLongOrNull() ?: 0L
    c.disconnect()
    when (quero) {
      // Um video de verdade nunca tem 20 kB: isso e capa.
      Quero.VIDEO -> tipo.startsWith("video/") && tamanho > 200_000L
      Quero.FOTO -> tipo.startsWith("image/")
    }
  } catch (_: Throwable) {
    false
  }

  private val VIDEO = Regex("""<video[^>]+src="(https://cdn\d*\.telesco\.pe/file/[^"]+)"""")

  private val FUNDO = Regex("""background-image:\s*url\('(https://cdn\d*\.telesco\.pe/file/[^']+)'\)""")

  private fun doVideo(html: String): String? = VIDEO.find(html)?.groupValues?.get(1)

  /**
   * A foto do post vem como fundo de um elemento. O retrato do canal e a
   * capa de video tambem, entao essas ficam de fora.
   */
  private fun daFoto(html: String): String? {
    for (achado in FUNDO.findAll(html)) {
      val antes = html.substring(maxOf(0, achado.range.first - 220), achado.range.first)
      if ("user_photo" in antes || "author_photo" in antes) continue
      if ("video_thumb" in antes || "video_wrap" in antes || "video_player" in antes) continue
      return achado.groupValues[1]
    }
    return null
  }
}

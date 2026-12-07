package com.meudisco.app

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.drinkless.tdlib.TdApi
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.UUID

/**
 * O disco: por cima do Telegram, arquivos entram e saem.
 *
 * Cada arquivo e uma ou mais mensagens nas Mensagens Salvas. A legenda de
 * cada mensagem leva a ficha do arquivo, entao o disco se reconstroi sozinho
 * depois de reinstalar o app.
 */
class Disco(private val ctx: Context) {

  val indice = Indice(ctx)

  companion object {
    /** Marca que separa nossas mensagens das outras no chat. */
    const val MARCA = "#meudisco"

    /**
     * Tamanho de cada parte. O Telegram aceita 2 GB por mensagem (4 GB com
     * Premium), mas a parte e copiada para o cache antes de subir: pedaco
     * menor pede menos espaco livre no celular.
     */
    const val PEDACO = 512L * 1024 * 1024

    private const val ESPERA_ENVIO_MS = 6L * 60 * 60 * 1000
  }

  // ---- ficha na legenda ----

  private fun ficha(a: Guardado, parte: Int): String {
    val j = JSONObject().apply {
      put("v", 1)
      put("id", a.id)
      put("n", a.nome)
      put("t", a.tamanho)
      put("m", a.mime)
      put("p", parte)
      put("de", a.partes)
      put("c", a.caminho)
    }
    return "$MARCA\n$j"
  }

  private fun lerFicha(legenda: String?): Pair<Guardado, Int>? {
    if (legenda == null || !legenda.startsWith(MARCA)) return null
    val corpo = legenda.removePrefix(MARCA).trim()
    return try {
      val j = JSONObject(corpo)
      val a = Guardado(
        id = j.getString("id"),
        nome = j.getString("n"),
        tamanho = j.getLong("t"),
        mime = j.optString("m", "application/octet-stream"),
        partes = j.getInt("de"),
        criado = 0,
        caminho = j.optString("c", ""),
      )
      a to j.getInt("p")
    } catch (_: Throwable) {
      null
    }
  }

  // ---- enviar ----

  data class Passo(val feito: Long, val total: Long, val parte: Int, val partes: Int)

  /**
   * Sobe um arquivo escolhido pelo seletor do Android. Devolve o id no indice.
   * O [andamento] e chamado conforme os bytes sobem.
   */
  suspend fun enviar(uri: Uri, caminho: String = "", andamento: (Passo) -> Unit = {}): String {
    val chat = Td.discoChatId()
    val nome = nomeDe(uri)
    val tamanho = tamanhoDe(uri)
    val mime = ctx.contentResolver.getType(uri) ?: "application/octet-stream"

    val partes = if (tamanho <= 0) 1 else ((tamanho + PEDACO - 1) / PEDACO).toInt().coerceAtLeast(1)
    val a = Guardado(
      id = UUID.randomUUID().toString(),
      nome = nome,
      tamanho = tamanho,
      mime = mime,
      partes = partes,
      criado = System.currentTimeMillis(),
      caminho = caminho,
    )
    indice.guardar(a)

    var subiu = 0L
    ctx.contentResolver.openInputStream(uri)?.use { entrada ->
      for (p in 0 until partes) {
        val pedaco = recortar(entrada, nome, p, PEDACO)
        try {
          val msg = subirUm(chat, pedaco, a, p) { bytesDoPedaco ->
            andamento(Passo(subiu + bytesDoPedaco, tamanho, p + 1, partes))
          }
          indice.guardarParte(Parte(a.id, p, msg.id, pedaco.length()))
          subiu += pedaco.length()
          andamento(Passo(subiu, tamanho, p + 1, partes))
        } finally {
          pedaco.delete()
        }
      }
    } ?: throw IllegalStateException("nao consegui abrir $uri")

    return a.id
  }

  /** Copia PEDACO bytes do stream para um arquivo de cache. */
  private fun recortar(entrada: InputStream, nome: String, parte: Int, quanto: Long): File {
    val fora = File(cacheEnvio(), "$parte-${seguro(nome)}")
    fora.parentFile?.mkdirs()
    FileOutputStream(fora).use { saida ->
      val buf = ByteArray(1 shl 16)
      var resta = quanto
      while (resta > 0) {
        val quer = minOf(buf.size.toLong(), resta).toInt()
        val lido = entrada.read(buf, 0, quer)
        if (lido <= 0) break
        saida.write(buf, 0, lido)
        resta -= lido
      }
    }
    return fora
  }

  private suspend fun subirUm(
    chat: Long,
    arquivo: File,
    a: Guardado,
    parte: Int,
    andamento: (Long) -> Unit,
  ): TdApi.Message {
    val conteudo = TdApi.InputMessageDocument().apply {
      document = TdApi.InputFileLocal().apply { path = arquivo.absolutePath }
      disableContentTypeDetection = true
      caption = TdApi.FormattedText().apply {
        text = ficha(a, parte)
        entities = emptyArray()
      }
    }
    val pedido = TdApi.SendMessage().apply {
      chatId = chat
      inputMessageContent = conteudo
      options = TdApi.MessageSendOptions().apply { disableNotification = true }
    }

    val provisoria = Td.pedir(pedido)
    val fileId = (provisoria.content as? TdApi.MessageDocument)?.document?.document?.id

    // O envio e assincrono: a mensagem so ganha id definitivo no fim.
    val pronta = withTimeoutOrNull(ESPERA_ENVIO_MS) {
      var resposta: TdApi.Message? = null
      Td.avisos.filterIsInstance<TdApi.Object>().first { aviso ->
        when (aviso) {
          is TdApi.UpdateFile -> {
            if (fileId != null && aviso.file.id == fileId) {
              andamento(aviso.file.remote?.uploadedSize ?: 0L)
            }
            false
          }
          is TdApi.UpdateMessageSendSucceeded -> {
            if (aviso.oldMessageId == provisoria.id) { resposta = aviso.message; true } else false
          }
          is TdApi.UpdateMessageSendFailed -> {
            if (aviso.oldMessageId == provisoria.id)
              throw ErroTd(aviso.error?.code ?: 0, aviso.error?.message ?: "o envio falhou")
            else false
          }
          else -> false
        }
      }
      resposta
    }
    return pronta ?: throw ErroTd(0, "o envio de ${arquivo.name} nao terminou")
  }

  // ---- baixar ----

  /**
   * Junta todas as partes num arquivo unico no cache e devolve ele.
   * Se ja estiver pronto do download anterior, devolve na hora.
   */
  suspend fun baixar(
    id: String,
    guardarDeVez: Boolean = false,
    andamento: (Passo) -> Unit = {},
  ): File {
    val a = indice.pegar(id) ?: throw IllegalArgumentException("arquivo $id nao esta no indice")
    jaNoAparelho(a)?.let { pronto ->
      // Se ja esta no cache e agora e para guardar de vez, so muda de lugar.
      if (guardarDeVez && pronto.parentFile != pastaOffline()) {
        val firme = File(pastaOffline(), "${a.id}-${a.nome}")
        firme.parentFile?.mkdirs()
        if (pronto.renameTo(firme)) return firme
      }
      return pronto
    }
    val destino = File(if (guardarDeVez) pastaOffline() else cacheLeitura(), "${a.id}-${a.nome}")
    destino.parentFile?.mkdirs()

    val partes = indice.partes(a.id)
    if (partes.size != a.partes) throw IllegalStateException("faltam partes de ${a.nome}")

    val chat = Td.discoChatId()
    var feito = 0L
    FileOutputStream(destino).use { saida ->
      for (p in partes) {
        val msg = Td.pedir(TdApi.GetMessage().apply { chatId = chat; messageId = p.msgId })
        val doc = (msg.content as? TdApi.MessageDocument)?.document
          ?: throw IllegalStateException("a parte ${p.indice} de ${a.nome} nao e mais um arquivo")

        val baixado = baixarDeVez(doc.document.id) { bytes ->
          andamento(Passo(feito + bytes, a.tamanho, p.indice + 1, a.partes))
        }
        File(baixado).inputStream().use { it.copyTo(saida) }
        feito += p.tamanho
        andamento(Passo(feito, a.tamanho, p.indice + 1, a.partes))
      }
    }
    return destino
  }

  private suspend fun baixarDeVez(fileId: Int, andamento: (Long) -> Unit): String {
    val f = Td.pedir(
      TdApi.DownloadFile().apply {
        this.fileId = fileId
        priority = 32
        offset = 0
        limit = 0
        synchronous = true
      }
    )
    andamento(f.size)
    return f.local?.path ?: throw IllegalStateException("o TDLib nao deu o caminho do arquivo")
  }

  // ---- varrer o Telegram ----

  /**
   * Reconstroi o indice lendo as legendas das nossas mensagens. E isto que
   * faz o disco aparecer inteiro depois de reinstalar o app ou trocar de
   * aparelho.
   */
  suspend fun sincronizar(): Int {
    val chat = Td.discoChatId()
    val eramFixados = indice.fixados().map { it.id }.toSet()
    indice.limpar()

    val fichas = HashMap<String, Guardado>()
    var de = 0L
    var achados = 0
    while (true) {
      val lote = Td.pedir(
        TdApi.SearchChatMessages().apply {
          chatId = chat
          query = MARCA
          fromMessageId = de
          offset = 0
          limit = 100
          filter = TdApi.SearchMessagesFilterDocument()
        }
      )
      if (lote.messages.isEmpty()) break

      for (m in lote.messages) {
        val doc = (m.content as? TdApi.MessageDocument) ?: continue
        val (a, parte) = lerFicha(doc.caption?.text) ?: continue
        val antes = fichas[a.id]
        if (antes == null) {
          val comData = a.copy(criado = m.date * 1000L)
          if (comData.caminho.isNotEmpty()) indice.criarPasta(comData.caminho)
          fichas[a.id] = comData
          indice.guardar(comData)
        }
        indice.guardarParte(Parte(a.id, parte, m.id, doc.document.document.size))
        achados++
      }

      if (lote.nextFromMessageId == 0L) break
      de = lote.nextFromMessageId
    }
    for (id in eramFixados) if (indice.pegar(id) != null) indice.marcarFixado(id, true)
    return achados
  }

  // ---- apagar ----

  suspend fun apagar(id: String) {
    val a = indice.pegar(id) ?: return
    tirarLink(id)
    val chat = Td.discoChatId()
    val ids = indice.partes(id).map { it.msgId }.toLongArray()
    if (ids.isNotEmpty()) {
      Td.pedir(TdApi.DeleteMessages().apply { chatId = chat; messageIds = ids; revoke = true })
    }
    File(cacheLeitura(), "${a.id}-${a.nome}").delete()
    File(pastaOffline(), "${a.id}-${a.nome}").delete()
    indice.apagar(id)
  }

  // ---- link publico ----

  /**
   * Cria (ou reusa) o canal publico que serve de vitrine. So vai para la o
   * que voce mandar virar link; o disco continua nas Mensagens Salvas.
   */
  suspend fun garantirVitrine(): Long {
    val jaTem = Vitrine.chatId(ctx)
    if (jaTem != 0L && Vitrine.usuario(ctx).isNotEmpty()) return jaTem

    val chat = Td.pedir(
      TdApi.CreateNewSupergroupChat().apply {
        title = "Meu Disco"
        isChannel = true
        description = "Arquivos compartilhados por link"
      }
    )
    val supergrupo = (chat.type as? TdApi.ChatTypeSupergroup)?.supergroupId
      ?: throw IllegalStateException("o Telegram nao devolveu um canal")

    // O endereco e sorteado: o dono do disco nao tem que inventar nome.
    var ultimoErro: String? = null
    repeat(8) {
      val tentativa = sortearEndereco()
      try {
        Td.pedir(
          TdApi.SetSupergroupUsername().apply {
            supergroupId = supergrupo
            username = tentativa
          }
        )
        Vitrine.guardar(ctx, chat.id, tentativa)
        return chat.id
      } catch (e: ErroTd) {
        ultimoErro = e.message
        val recado = e.message ?: ""
        val vaiAdiantarTentarDeNovo =
          "OCCUPIED" in recado || "INVALID" in recado || "PURCHASE" in recado
        if (!vaiAdiantarTentarDeNovo) throw e
      }
    }
    throw IllegalStateException(
      "nao consegui um endereco livre para o canal" + (ultimoErro?.let { ": $it" } ?: "")
    )
  }

  /** Letra na frente, depois letras e numeros: o formato que o Telegram aceita. */
  private fun sortearEndereco(): String {
    val letras = "abcdefghijklmnopqrstuvwxyz"
    val tudo = letras + "0123456789"
    val r = java.security.SecureRandom()
    val sb = StringBuilder("d")
    repeat(11) { sb.append(tudo[r.nextInt(tudo.length)]) }
    return sb.toString()
  }

  /**
   * Devolve um endereco que abre em qualquer navegador. Uma copia do arquivo
   * vai para o canal publico; o link aponta para ela.
   */
  suspend fun criarLink(id: String): String {
    val a = indice.pegar(id) ?: throw IllegalArgumentException("arquivo nao esta no indice")
    indice.link(id)?.let { return it.second }

    if (a.partes > 1) throw IllegalStateException(
      "${a.nome} foi fatiado em ${a.partes} partes; link so para arquivo que coube " +
        "em uma mensagem (ate ${Tamanho.humano(PEDACO)})"
    )

    val vitrine = garantirVitrine()
    val parte = indice.partes(id).first()

    val nova = publicarNaVitrine(vitrine, a, parte.msgId)
    val firme = esperarFirmar(nova)

    val doPost = Td.pedir(
      TdApi.GetMessageLink().apply { chatId = vitrine; messageId = firme }
    ).link

    // O que o dono quer e o endereco do arquivo em si. Se a pagina do post
    // nao expuser, o link do post ainda abre no navegador.
    // O Telegram leva um instante para montar a pagina do post recem-criado.
    var direto: String? = null
    repeat(4) { volta ->
      if (direto == null) {
        if (volta > 0) kotlinx.coroutines.delay(1500)
        direto = withContext(Dispatchers.IO) { LinkDireto.de(doPost) }
      }
    }
    val url = direto ?: doPost

    indice.guardarLink(id, firme, url)
    return url
  }

  /**
   * Poe uma copia no canal publico. Video vai como video e imagem como
   * imagem, nao como documento: so assim o Telegram serve o arquivo pela
   * CDN dele, com endereco terminando em .mp4 ou .jpg. O resto vai como
   * documento mesmo, e fica com o link da pagina do post.
   *
   * Nada sobe de novo: o arquivo ja esta no Telegram, e o que viaja e a
   * referencia a ele.
   */
  private suspend fun publicarNaVitrine(
    vitrine: Long,
    a: Guardado,
    msgNaOrigem: Long,
  ): TdApi.Message {
    val remoto = runCatching {
      val fileId = fileIdDaParte(a.id, 0)
      Td.pedir(TdApi.GetFile().apply { this.fileId = fileId }).remote?.id
    }.getOrNull()

    val comoMidia: TdApi.InputMessageContent? = when {
      remoto.isNullOrEmpty() -> null
      a.tipo == Tipo.VIDEO -> TdApi.InputMessageVideo().apply {
        video = TdApi.InputFileRemote(remoto)
        supportsStreaming = true
      }
      a.tipo == Tipo.IMAGEM -> TdApi.InputMessagePhoto().apply {
        photo = TdApi.InputFileRemote(remoto)
      }
      else -> null
    }

    if (comoMidia != null) {
      try {
        return Td.pedir(
          TdApi.SendMessage().apply {
            chatId = vitrine
            inputMessageContent = comoMidia
            options = TdApi.MessageSendOptions().apply { disableNotification = true }
          }
        )
      } catch (_: Throwable) {
        // O Telegram recusou tratar como midia: segue como documento.
      }
    }

    val mandadas = Td.pedir(
      TdApi.ForwardMessages().apply {
        chatId = vitrine
        fromChatId = Td.discoChatId()
        messageIds = longArrayOf(msgNaOrigem)
        sendCopy = true
        removeCaption = true
        options = TdApi.MessageSendOptions().apply { disableNotification = true }
      }
    )
    return mandadas.messages?.firstOrNull()
      ?: throw IllegalStateException("o Telegram nao copiou o arquivo para o canal")
  }

  private suspend fun esperarFirmar(m: TdApi.Message): Long {
    if (m.sendingState == null) return m.id
    val pronto = withTimeoutOrNull(60_000L) {
      var fim = 0L
      Td.avisos.first { aviso ->
        when (aviso) {
          is TdApi.UpdateMessageSendSucceeded ->
            if (aviso.oldMessageId == m.id) { fim = aviso.message.id; true } else false
          is TdApi.UpdateMessageSendFailed ->
            if (aviso.oldMessageId == m.id)
              throw ErroTd(aviso.error?.code ?: 0, aviso.error?.message ?: "a copia falhou")
            else false
          else -> false
        }
      }
      fim
    }
    return pronto ?: m.id
  }

  /** Tira o arquivo do canal publico: o link para de funcionar. */
  suspend fun tirarLink(id: String) {
    val guardado = indice.link(id) ?: return
    val vitrine = Vitrine.chatId(ctx)
    if (vitrine != 0L) {
      try {
        Td.pedir(
          TdApi.DeleteMessages().apply {
            chatId = vitrine
            messageIds = longArrayOf(guardado.first)
            revoke = true
          }
        )
      } catch (_: Throwable) {
      }
    }
    indice.apagarLink(id)
  }

  /**
   * Muda o arquivo de pasta. Reescreve a legenda de cada parte no Telegram,
   * senao o proximo "Reler o disco" traria ele de volta para a pasta antiga.
   */
  suspend fun mover(id: String, destino: String) {
    val a = indice.pegar(id) ?: throw IllegalArgumentException("arquivo nao esta no indice")
    if (a.caminho == destino) return
    val chat = Td.discoChatId()
    val novo = a.copy(caminho = destino)
    for (p in indice.partes(id)) {
      Td.pedir(
        TdApi.EditMessageCaption().apply {
          chatId = chat
          messageId = p.msgId
          caption = TdApi.FormattedText().apply {
            text = ficha(novo, p.indice)
            entities = emptyArray()
          }
        }
      )
    }
    indice.mover(id, destino)
  }

  /** Apaga a pasta e tudo que esta dentro dela, inclusive no Telegram. */
  suspend fun apagarPasta(caminho: String) {
    for (a in indice.arquivosAbaixo(caminho)) apagar(a.id)
    indice.apagarPasta(caminho)
  }

  /**
   * O id que o TDLib da para a parte [parte] do arquivo. E por ele que o
   * player pede pedaco por pedaco, sem baixar o arquivo inteiro antes.
   */
  suspend fun fileIdDaParte(id: String, parte: Int = 0): Int {
    val p = indice.partes(id).firstOrNull { it.indice == parte }
      ?: throw IllegalStateException("parte $parte nao esta no indice")
    val chat = Td.discoChatId()
    val msg = Td.pedir(TdApi.GetMessage().apply { chatId = chat; messageId = p.msgId })
    return (msg.content as? TdApi.MessageDocument)?.document?.document?.id
      ?: throw IllegalStateException("a parte $parte nao e mais um arquivo")
  }

  /**
   * O arquivo inteiro ja esta no aparelho? Procura primeiro no que foi
   * guardado de proposito, depois no cache.
   */
  fun jaNoAparelho(a: Guardado): File? {
    for (pasta in listOf(pastaOffline(), cacheLeitura())) {
      val f = File(pasta, "${a.id}-${a.nome}")
      if (f.exists() && a.tamanho > 0 && f.length() == a.tamanho) return f
    }
    return null
  }

  /**
   * Guarda o arquivo no aparelho de vez: fica fora do cache, entao o Android
   * nao apaga, e abre sem internet.
   */
  suspend fun fixar(id: String, andamento: (Passo) -> Unit = {}) {
    baixar(id, guardarDeVez = true, andamento = andamento)
    indice.marcarFixado(id, true)
  }

  /** Para de guardar no aparelho. O arquivo continua no Telegram. */
  fun desfixar(id: String) {
    val a = indice.pegar(id) ?: return
    File(pastaOffline(), "${a.id}-${a.nome}").delete()
    indice.marcarFixado(id, false)
  }

  /** Quanto o disco esta ocupando no aparelho. */
  fun pesoNoAparelho(): Long =
    (pastaOffline().listFiles()?.sumOf { it.length() } ?: 0L) +
      (cacheLeitura().listFiles()?.sumOf { it.length() } ?: 0L)

  // ---- utilidades ----

  fun cacheEnvio(): File = File(ctx.cacheDir, "subindo").apply { mkdirs() }
  /** Fora do cache: o Android nao limpa isto sozinho. */
  fun pastaOffline(): File = File(ctx.filesDir, "offline").apply { mkdirs() }
  fun cacheLeitura(): File = File(ctx.cacheDir, "lendo").apply { mkdirs() }

  /** Nome que pode virar arquivo no cache sem brigar com o sistema. */
  private fun seguro(nome: String): String =
    nome.replace(Regex("""[^A-Za-z0-9._-]"""), "_").take(80).ifEmpty { "arquivo" }

  private fun nomeDe(uri: Uri): String {
    ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
      val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
      if (i >= 0 && c.moveToFirst()) {
        val n = c.getString(i)
        if (!n.isNullOrBlank()) return n
      }
    }
    return uri.lastPathSegment?.substringAfterLast('/') ?: "arquivo"
  }

  private fun tamanhoDe(uri: Uri): Long {
    ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
      val i = c.getColumnIndex(OpenableColumns.SIZE)
      if (i >= 0 && c.moveToFirst() && !c.isNull(i)) return c.getLong(i)
    }
    return ctx.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: 0L
  }
}

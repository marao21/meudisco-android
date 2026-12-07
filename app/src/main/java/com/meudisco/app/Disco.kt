package com.meudisco.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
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

    /** A pagina que mostra o arquivo no navegador de quem recebe o link. */
    const val PAGINA = "https://marao21.github.io/meudisco-android/ver/"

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

  /** O arquivo e a legenda de uma mensagem nossa, seja ela documento ou video. */
  private fun conteudoDe(m: TdApi.Message): Pair<TdApi.File, String?>? =
    when (val c = m.content) {
      is TdApi.MessageDocument -> c.document.document to c.caption?.text
      is TdApi.MessageVideo -> c.video.video to c.caption?.text
      is TdApi.MessagePhoto ->
        c.photo.sizes.maxByOrNull { it.photo.size }?.photo?.let { it to c.caption?.text }
      else -> null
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
        val pedaco = recortar(entrada, nome, p, partes, PEDACO)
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
  private fun recortar(
    entrada: InputStream,
    nome: String,
    parte: Int,
    partes: Int,
    quanto: Long,
  ): File {
    // O nome do arquivo no cache e o nome que o Telegram vai mostrar: para
    // arquivo inteiro, o nome de verdade, sem enfeite.
    val comoChamar =
      if (partes == 1) seguro(nome) else "${seguro(nome)}.parte${parte + 1}de$partes"
    val fora = File(cacheEnvio(), comoChamar)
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
    val legenda = TdApi.FormattedText().apply {
      text = ficha(a, parte)
      entities = emptyArray()
    }
    val local = TdApi.InputFileLocal().apply { path = arquivo.absolutePath }

    // Video que coube numa mensagem vai como video: assim ele toca no
    // Telegram, ganha endereco proprio na CDN quando virar link, e continua
    // sendo o mesmo arquivo (nao ha recodificacao). Pedaco de arquivo
    // fatiado nao e video que toque: esse vai como documento.
    val conteudo: TdApi.InputMessageContent =
      if (a.partes == 1 && a.tipo == Tipo.VIDEO) {
        videoDaqui(arquivo, legenda)
      } else {
        TdApi.InputMessageDocument().apply {
          document = local
          disableContentTypeDetection = true
          caption = legenda
        }
      }
    val pedido = TdApi.SendMessage().apply {
      chatId = chat
      inputMessageContent = conteudo
      options = TdApi.MessageSendOptions().apply { disableNotification = true }
    }

    val provisoria = Td.pedir(pedido)
    val fileId = conteudoDe(provisoria)?.first?.id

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
        val arq = conteudoDe(msg)?.first
          ?: throw IllegalStateException("a parte ${p.indice} de ${a.nome} nao e mais um arquivo")

        val baixado = baixarDeVez(arq.id) { bytes ->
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
          // Sem filtro: as nossas mensagens podem ser documento ou video.
          filter = null
        }
      )
      if (lote.messages.isEmpty()) break

      for (m in lote.messages) {
        val (arq, legenda) = conteudoDe(m) ?: continue
        val (a, parte) = lerFicha(legenda) ?: continue
        val antes = fichas[a.id]
        if (antes == null) {
          val comData = a.copy(criado = m.date * 1000L)
          if (comData.caminho.isNotEmpty()) indice.criarPasta(comData.caminho)
          fichas[a.id] = comData
          indice.guardar(comData)
        }
        indice.guardarParte(Parte(a.id, parte, m.id, arq.size))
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
    File(pastaCapas(), "$id.jpg").delete()
    indice.apagar(id)
  }

  // ---- link publico ----

  /**
   * Cria (ou reusa) o canal publico que serve de vitrine. So vai para la o
   * que voce mandar virar link; o disco continua nas Mensagens Salvas.
   */
  suspend fun garantirVitrine(): Long {
    val jaTem = Vitrine.chatId(ctx)
    val usuario = Vitrine.usuario(ctx)
    if (jaTem != 0L && usuario.isNotEmpty()) {
      // O TDLib so aceita mandar para um chat que ele carregou nesta sessao.
      // Guardar o numero nao basta: e por isso que dava "chat not found".
      runCatching { Td.pedir(TdApi.GetChat().apply { chatId = jaTem }) }
        .onSuccess { return jaTem }

      // Nao carregou pelo numero: procurar pelo endereco publico, que e
      // nosso e esta guardado. Serve tambem se o id tiver mudado.
      runCatching { Td.pedir(TdApi.SearchPublicChat().apply { username = usuario }) }
        .onSuccess { achado ->
          Vitrine.guardar(ctx, achado.id, usuario)
          return achado.id
        }
    }

    val chat = Td.pedir(
      TdApi.CreateNewSupergroupChat().apply {
        title = "CloudBox"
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
        // Garante que o canal recem-criado esta carregado antes de usar.
        runCatching { Td.pedir(TdApi.GetChat().apply { chatId = chat.id }) }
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
  @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
  suspend fun criarLink(id: String, aviso: (String) -> Unit = {}): String {
    val a = indice.pegar(id) ?: throw IllegalArgumentException("arquivo nao esta no indice")

    indice.link(id)?.let { (_, url) ->
      val mereceDireto = a.tipo == Tipo.VIDEO || a.tipo == Tipo.IMAGEM
      // So vale o link que ja carrega o endereco do arquivo ("&u="). O que
      // tem so o numero do post abre no Telegram, e era guardado como se
      // estivesse pronto: por isso o video grande dava sempre o mesmo link,
      // sem nunca tentar de novo.
      val serve = !mereceDireto || "&u=" in url
      if (serve) return url
      tirarLink(id)
    }

    if (a.partes > 1) throw IllegalStateException(
      "${a.nome} foi fatiado em ${a.partes} partes; link so para arquivo que coube " +
        "em uma mensagem (ate ${Tamanho.humano(PEDACO)})"
    )

    val vitrine = garantirVitrine()
    val parte = indice.partes(id).first()

    var firme = esperarFirmar(publicarNaVitrine(vitrine, a, parte.msgId))

    suspend fun enderecoDo(msg: Long): Pair<String, String?> {
      val post = Td.pedir(
        TdApi.GetMessageLink().apply { chatId = vitrine; messageId = msg }
      ).link
      // O Telegram leva um instante para montar a pagina do post novo.
      var achado: String? = null
      repeat(4) { volta ->
        if (achado == null) {
          if (volta > 0) kotlinx.coroutines.delay(1500)
          achado = withContext(Dispatchers.IO) {
            LinkDireto.de(
              post,
              if (a.tipo == Tipo.IMAGEM) LinkDireto.Quero.FOTO else LinkDireto.Quero.VIDEO,
            )
          }
        }
      }
      return post to achado
    }

    var (doPost, direto) = enderecoDo(firme)

    // Video grande o Telegram se recusa a mostrar na web: a pagina do post
    // diz "Media is too big" e nao serve o arquivo. Nesse caso fazemos uma
    // copia menor, que cabe no limite, e o link aponta para ela. O original
    // continua inteiro no disco; so a copia do canal e que e leve.
    if (direto == null && a.tipo == Tipo.VIDEO) {
      val leve = runCatching {
        aviso("trazendo ${a.nome} para converter")
        val original = baixar(a.id) { p ->
          if (p.total > 0) aviso("trazendo ${(p.feito * 100 / p.total)}%")
        }
        CopiaLeve.fazer(ctx, original) { quanto ->
          aviso("preparando para o navegador ${(quanto * 100).toInt()}%")
        }
      }.getOrNull()

      if (leve != null && leve.exists() && leve.length() > 0L) {
        val mandada = runCatching {
          Td.pedir(
            TdApi.SendMessage().apply {
              chatId = vitrine
              inputMessageContent = videoDaqui(leve)
              options = TdApi.MessageSendOptions().apply { disableNotification = true }
            }
          )
        }.getOrNull()

        if (mandada != null) {
          val novoFirme = esperarFirmar(mandada)
          val (novoPost, novoDireto) = enderecoDo(novoFirme)
          if (novoDireto != null) {
            // Deu certo: o post pesado nao serve para nada, sai do canal.
            runCatching {
              Td.pedir(
                TdApi.DeleteMessages().apply {
                  chatId = vitrine
                  messageIds = longArrayOf(firme)
                  revoke = true
                }
              )
            }
            firme = novoFirme
            doPost = novoPost
            direto = novoDireto
          }
        }
        leve.delete()
      }
    }

    // O arquivo do Telegram vem com uma regra que impede o navegador de
    // toca-lo quando a pessoa abre o endereco dele direto na barra. Dentro
    // de uma pagina ele toca. Entao o link aponta para uma pagina nossa,
    // que recebe o endereco do arquivo depois do # e mostra o video ou a
    // imagem em tela cheia. Se o endereco do arquivo vencer, a pagina cai
    // sozinha no tocador do proprio Telegram.
    val post = doPost.substringAfter("t.me/").substringBefore("?")
    val url =
      if (a.tipo != Tipo.VIDEO && a.tipo != Tipo.IMAGEM) doPost
      else buildString {
        append(PAGINA)
        append('#')
        append(post)
        direto?.let {
          append("&u=")
          append(java.net.URLEncoder.encode(it, "UTF-8"))
          append("&t=")
          append(if (a.tipo == Tipo.IMAGEM) "i" else "v")
        }
      }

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
    val opcoes = TdApi.MessageSendOptions().apply { disableNotification = true }

    fun comoMidia(arquivo: TdApi.InputFile): TdApi.InputMessageContent? = when (a.tipo) {
      Tipo.VIDEO -> TdApi.InputMessageVideo().apply {
        video = arquivo
        supportsStreaming = true
        addedStickerFileIds = IntArray(0)
      }
      Tipo.IMAGEM -> TdApi.InputMessagePhoto().apply {
        photo = arquivo
        addedStickerFileIds = IntArray(0)
      }
      else -> null
    }

    var ultimaFalha: Throwable? = null

    suspend fun tentar(conteudo: TdApi.InputMessageContent): TdApi.Message? = try {
      Td.pedir(
        TdApi.SendMessage().apply {
          chatId = vitrine
          inputMessageContent = conteudo
          options = opcoes
        }
      )
    } catch (e: Throwable) {
      ultimaFalha = e
      null
    }

    // 1) De graca: apontar para o arquivo que ja esta no Telegram.
    val remoto = runCatching {
      Td.pedir(TdApi.GetFile().apply { fileId = fileIdDaParte(a.id, 0) }).remote?.id
    }.getOrNull()
    if (!remoto.isNullOrEmpty()) {
      comoMidia(TdApi.InputFileRemote(remoto))?.let { conteudo ->
        tentar(conteudo)?.let { return it }
      }
    }

    // 2) O Telegram recusou mudar o tipo pelo id: mandar o arquivo mesmo,
    //    a partir da copia no aparelho. E o caso do que ja estava guardado
    //    como documento antes desta versao.
    if (a.tipo == Tipo.VIDEO || a.tipo == Tipo.IMAGEM) {
      val local = runCatching { baixar(a.id) }.getOrNull()
      if (local != null) {
        val conteudo =
          if (a.tipo == Tipo.VIDEO) videoDaqui(local)
          else comoMidia(TdApi.InputFileLocal().apply { path = local.absolutePath })
        conteudo?.let { c -> tentar(c)?.let { return it } }
      }
    }

    // Video e imagem tem que sair como midia: so assim o endereco termina
    // em .mp4 ou .jpg e abre fora do Telegram. Virar documento aqui daria
    // um link que leva de volta para o Telegram, que nao serve. Melhor
    // dizer o que deu errado.
    if (a.tipo == Tipo.VIDEO || a.tipo == Tipo.IMAGEM) {
      throw ultimaFalha
        ?: IllegalStateException("o Telegram nao aceitou ${a.nome} como midia")
    }

    // 3) Nem midia e: vai como documento e o link fica sendo o da pagina.
    val mandadas = try {
      Td.pedir(
        TdApi.ForwardMessages().apply {
          chatId = vitrine
          fromChatId = Td.discoChatId()
          messageIds = longArrayOf(msgNaOrigem)
          sendCopy = true
          removeCaption = true
          options = opcoes
        }
      )
    } catch (e: Throwable) {
      // O recado do encaminhamento costuma esconder o motivo real, que
      // apareceu nas tentativas de mandar como midia.
      throw ultimaFalha ?: e
    }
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
  /**
   * A previa de um arquivo: a miniatura que o proprio Telegram ja guarda
   * junto da mensagem. Sao poucos kB, entao da para mostrar na lista sem
   * baixar o arquivo. Fica no cache do aparelho: da segunda vez em diante
   * aparece na hora, ate sem internet.
   */
  suspend fun capa(id: String): File? {
    val pronta = File(pastaCapas(), "$id.jpg")
    if (pronta.exists() && pronta.length() > 0L) return pronta

    val a = indice.pegar(id) ?: return null
    if (a.tipo != Tipo.VIDEO && a.tipo != Tipo.IMAGEM) return null
    val p = indice.partes(id).firstOrNull { it.indice == 0 } ?: return null

    val msg = runCatching {
      Td.pedir(TdApi.GetMessage().apply { chatId = Td.discoChatId(); messageId = p.msgId })
    }.getOrNull() ?: return null

    val miniatura: TdApi.File? = when (val c = msg.content) {
      is TdApi.MessageDocument -> c.document.thumbnail?.file
      is TdApi.MessageVideo -> c.video.thumbnail?.file
      is TdApi.MessagePhoto -> c.photo.sizes.minByOrNull { it.photo.size }?.photo
      else -> null
    }
    if (miniatura != null) {
      val caminho = runCatching { baixarDeVez(miniatura.id) {} }.getOrNull()
      if (caminho != null) {
        val deu = runCatching {
          pronta.parentFile?.mkdirs()
          File(caminho).copyTo(pronta, overwrite = true)
        }.isSuccess
        if (deu) return pronta
      }
    }

    // Sem miniatura propria: o Telegram ainda manda um borrao de poucos
    // bytes junto da mensagem. Melhor um borrao do que so o icone.
    val borrao: ByteArray? = when (val c = msg.content) {
      is TdApi.MessageDocument -> c.document.minithumbnail?.data
      is TdApi.MessageVideo -> c.video.minithumbnail?.data
      is TdApi.MessagePhoto -> c.photo.minithumbnail?.data
      else -> null
    }
    if (borrao != null && borrao.isNotEmpty()) {
      val deu = runCatching {
        pronta.parentFile?.mkdirs()
        pronta.writeBytes(borrao)
      }.isSuccess
      if (deu) return pronta
    }

    // O Telegram so faz miniatura do que ele reconhece como video ou foto.
    // O que foi guardado como documento (tudo que entrou antes da versao
    // 1.3, e todo arquivo grande) nao tem nenhuma. Entao fazemos a nossa.
    return capaFeitaAqui(a)
  }

  /**
   * Faz a previa no proprio aparelho, quando o Telegram nao tem nenhuma.
   * De video basta o comeco do arquivo: o quadro inicial mora ali, entao
   * baixamos so alguns MB em vez do filme inteiro.
   */
  private suspend fun capaFeitaAqui(a: Guardado): File? {
    val destino = File(pastaCapas(), "${a.id}.jpg")
    val inteiro = jaNoAparelho(a)

    val caminho: String =
      if (inteiro != null) {
        inteiro.absolutePath
      } else {
        // Imagem precisa vir inteira, entao so vale a pena se for pequena.
        if (a.tipo == Tipo.IMAGEM && a.tamanho > 12L * 1024 * 1024) return null
        val fid = runCatching { fileIdDaParte(a.id, 0) }.getOrNull() ?: return null
        val quanto = if (a.tipo == Tipo.IMAGEM) 0 else 4 * 1024 * 1024
        val baixado = runCatching {
          Td.pedir(
            TdApi.DownloadFile().apply {
              fileId = fid
              priority = 1
              offset = 0
              limit = quanto.toLong()
              synchronous = true
            }
          )
        }.getOrNull() ?: return null
        baixado.local?.path.orEmpty()
      }

    if (caminho.isEmpty() || !File(caminho).exists()) return null

    val quadro: Bitmap = withContext(Dispatchers.IO) {
      runCatching {
        if (a.tipo == Tipo.IMAGEM) {
          val medida = BitmapFactory.Options().apply { inJustDecodeBounds = true }
          BitmapFactory.decodeFile(caminho, medida)
          val maior = maxOf(medida.outWidth, medida.outHeight)
          val passo = if (maior > 320) maior / 320 else 1
          BitmapFactory.decodeFile(
            caminho,
            BitmapFactory.Options().apply { inSampleSize = passo }
          )
        } else {
          val leitor = MediaMetadataRetriever()
          try {
            leitor.setDataSource(caminho)
            leitor.frameAtTime
          } finally {
            runCatching { leitor.release() }
          }
        }
      }.getOrNull()
    } ?: return null

    val menor = runCatching {
      val maior = maxOf(quadro.width, quadro.height)
      if (maior <= 320) quadro
      else Bitmap.createScaledBitmap(
        quadro,
        quadro.width * 320 / maior,
        quadro.height * 320 / maior,
        true,
      )
    }.getOrDefault(quadro)

    return runCatching {
      destino.parentFile?.mkdirs()
      FileOutputStream(destino).use { menor.compress(Bitmap.CompressFormat.JPEG, 82, it) }
      destino
    }.getOrNull()
  }

  private fun pastaCapas(): File = File(ctx.cacheDir, "capas").apply { mkdirs() }

  /** Tempo e tamanho da tela de um video que esta aqui no aparelho. */
  private data class FichaVideo(val segundos: Int, val largura: Int, val altura: Int)

  private fun lerVideo(arquivo: File): FichaVideo {
    val leitor = MediaMetadataRetriever()
    return try {
      leitor.setDataSource(arquivo.absolutePath)
      fun n(chave: Int) =
        leitor.extractMetadata(chave)?.toIntOrNull() ?: 0
      val giro = n(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
      val l = n(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
      val a = n(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
      val deitado = giro == 90 || giro == 270
      FichaVideo(
        segundos = (n(MediaMetadataRetriever.METADATA_KEY_DURATION) + 999) / 1000,
        largura = if (deitado) a else l,
        altura = if (deitado) l else a,
      )
    } catch (_: Throwable) {
      FichaVideo(0, 0, 0)
    } finally {
      runCatching { leitor.release() }
    }
  }

  /** Primeiro quadro em JPEG, para o Telegram ter a capa do video. */
  private fun quadroDe(arquivo: File): File? {
    val leitor = MediaMetadataRetriever()
    val bmp = try {
      leitor.setDataSource(arquivo.absolutePath)
      leitor.frameAtTime
    } catch (_: Throwable) {
      null
    } finally {
      runCatching { leitor.release() }
    } ?: return null

    val maior = maxOf(bmp.width, bmp.height)
    val menor =
      if (maior <= 320) bmp
      else Bitmap.createScaledBitmap(
        bmp, bmp.width * 320 / maior, bmp.height * 320 / maior, true
      )
    val destino = File(pastaCapas(), "quadro-${arquivo.name}.jpg")
    return runCatching {
      destino.parentFile?.mkdirs()
      FileOutputStream(destino).use { menor.compress(Bitmap.CompressFormat.JPEG, 80, it) }
      destino
    }.getOrNull()
  }

  /**
   * Monta a mensagem de video com tempo, tamanho de tela e capa.
   *
   * Sem esses dados o Telegram fica sem saber o que recebeu, nao monta a
   * previa do post e a pagina da web responde "Media is too big" mesmo em
   * arquivo pequeno. Com eles, o arquivo ganha endereco proprio na CDN.
   */
  private fun videoDaqui(arquivo: File, legenda: TdApi.FormattedText? = null): TdApi.InputMessageVideo {
    val ficha = lerVideo(arquivo)
    val capa = quadroDe(arquivo)
    return TdApi.InputMessageVideo().apply {
      video = TdApi.InputFileLocal().apply { path = arquivo.absolutePath }
      supportsStreaming = true
      addedStickerFileIds = IntArray(0)
      duration = ficha.segundos
      width = ficha.largura
      height = ficha.altura
      caption = legenda
      if (capa != null) {
        thumbnail = TdApi.InputThumbnail().apply {
          thumbnail = TdApi.InputFileLocal().apply { path = capa.absolutePath }
          this.width = ficha.largura
          this.height = ficha.altura
        }
      }
    }
  }

  suspend fun fileIdDaParte(id: String, parte: Int = 0): Int {
    val p = indice.partes(id).firstOrNull { it.indice == parte }
      ?: throw IllegalStateException("parte $parte nao esta no indice")
    val chat = Td.discoChatId()
    val msg = Td.pedir(TdApi.GetMessage().apply { chatId = chat; messageId = p.msgId })
    return conteudoDe(msg)?.first?.id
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

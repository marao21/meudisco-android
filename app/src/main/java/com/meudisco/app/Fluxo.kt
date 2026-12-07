package com.meudisco.app

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import kotlinx.coroutines.runBlocking
import org.drinkless.tdlib.TdApi
import java.io.IOException
import java.io.RandomAccessFile

/**
 * Deixa o player ler o arquivo direto do Telegram, pedaco por pedaco, sem
 * baixar tudo antes. O TDLib baixa a partir de um ponto e vai avisando quanto
 * ja chegou; esta classe espera o pedaco que o player quer e entrega.
 *
 * Endereco: tdfile://<fileId>?tamanho=<bytes>
 */
@UnstableApi
class FluxoTd : BaseDataSource(true) {

  private var fileId = 0
  private var tamanho = 0L
  private var posicao = 0L
  private var falta = 0L
  private var endereco: Uri? = null
  private var leitor: RandomAccessFile? = null
  private var caminho: String? = null

  override fun open(dataSpec: DataSpec): Long {
    endereco = dataSpec.uri
    fileId = dataSpec.uri.host?.toIntOrNull()
      ?: throw IOException("endereco sem fileId: ${dataSpec.uri}")
    tamanho = dataSpec.uri.getQueryParameter("tamanho")?.toLongOrNull() ?: 0L
    posicao = dataSpec.position
    falta = if (dataSpec.length == C.LENGTH_UNSET.toLong()) {
      if (tamanho > 0) tamanho - posicao else C.LENGTH_UNSET.toLong()
    } else {
      dataSpec.length
    }

    transferInitializing(dataSpec)
    pedirDe(posicao)
    transferStarted(dataSpec)
    return falta
  }

  override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
    if (length == 0) return 0
    if (falta == 0L) return C.RESULT_END_OF_INPUT
    if (tamanho > 0 && posicao >= tamanho) return C.RESULT_END_OF_INPUT

    val quer = if (falta == C.LENGTH_UNSET.toLong()) length.toLong()
    else minOf(length.toLong(), falta)

    val pronto = esperarChegar(posicao)
    if (pronto <= 0L) return C.RESULT_END_OF_INPUT

    val quanto = minOf(quer, pronto).toInt()
    val f = leitor ?: throw IOException("arquivo do TDLib sumiu")
    synchronized(f) {
      f.seek(posicao)
      var lido = 0
      while (lido < quanto) {
        val n = f.read(buffer, offset + lido, quanto - lido)
        if (n <= 0) break
        lido += n
      }
      if (lido <= 0) return C.RESULT_END_OF_INPUT
      posicao += lido
      if (falta != C.LENGTH_UNSET.toLong()) falta -= lido
      bytesTransferred(lido)
      return lido
    }
  }

  override fun getUri(): Uri? = endereco

  override fun close() {
    try {
      leitor?.close()
    } catch (_: Throwable) {
    }
    leitor = null
    caminho = null
    if (fileId != 0) {
      try {
        runBlocking {
          Td.pedir(TdApi.CancelDownloadFile().apply { fileId = this@FluxoTd.fileId; onlyIfPending = false })
        }
      } catch (_: Throwable) {
      }
    }
    transferEnded()
  }

  /** Manda o TDLib comecar a baixar a partir daqui. */
  private fun pedirDe(onde: Long) = runBlocking {
    val f = Td.pedir(
      TdApi.DownloadFile().apply {
        fileId = this@FluxoTd.fileId
        priority = 32
        offset = onde
        limit = 0
        synchronous = false
      }
    )
    if (tamanho <= 0) tamanho = f.size
  }

  /**
   * Espera ate ter byte disponivel em [onde] e devolve quantos ha dali para
   * a frente. Se o TDLib estiver baixando de outro ponto, pede de novo.
   */
  private fun esperarChegar(onde: Long): Long {
    val limite = System.currentTimeMillis() + ESPERA_MS
    var repedido = false
    while (System.currentTimeMillis() < limite) {
      val f = runBlocking { Td.pedir(TdApi.GetFile().apply { fileId = this@FluxoTd.fileId }) }
      val local = f.local
      if (local != null) {
        if (local.isDownloadingCompleted) {
          abrir(local.path)
          val total = if (f.size > 0) f.size else local.downloadedSize
          return (total - onde).coerceAtLeast(0)
        }
        val inicio = local.downloadOffset
        val fim = inicio + local.downloadedPrefixSize
        if (onde in inicio until fim) {
          abrir(local.path)
          return fim - onde
        }
        if (!repedido && (onde < inicio || onde >= fim)) {
          repedido = true
          pedirDe(onde)
        }
      }
      Thread.sleep(80)
    }
    throw IOException("o Telegram nao mandou o pedaco a tempo")
  }

  private fun abrir(novo: String?) {
    if (novo.isNullOrEmpty()) throw IOException("o TDLib nao deu o caminho do arquivo")
    if (caminho != novo || leitor == null) {
      leitor?.close()
      leitor = RandomAccessFile(novo, "r")
      caminho = novo
    }
  }

  companion object {
    private const val ESPERA_MS = 90_000L

    fun endereco(fileId: Int, tamanho: Long): Uri =
      Uri.parse("tdfile://$fileId?tamanho=$tamanho")
  }

  @UnstableApi
  class Fabrica : DataSource.Factory {
    override fun createDataSource(): DataSource = FluxoTd()
  }
}

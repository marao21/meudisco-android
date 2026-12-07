package com.meudisco.app

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * A copia leve de um video, para o link do navegador.
 *
 * O Telegram so mostra o arquivo na web ate um certo tamanho; acima disso
 * a pagina do post diz "Media is too big" e nao serve o arquivo. Entao,
 * para video grande, fazemos aqui uma copia menor que cabe nesse limite e
 * e ela que vai para o canal de links. O original fica intacto no disco.
 */
@UnstableApi
object CopiaLeve {

  /** O teto da web, com folga. */
  const val TETO = 18L * 1024 * 1024

  /** Quanto tempo tem o video, em milissegundos. Zero se nao der para ler. */
  fun duracao(arquivo: File): Long {
    val leitor = MediaMetadataRetriever()
    return try {
      leitor.setDataSource(arquivo.absolutePath)
      leitor.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
    } catch (_: Throwable) {
      0L
    } finally {
      runCatching { leitor.release() }
    }
  }

  /**
   * Converte [origem] numa copia que cabe no teto da web. [andamento] vem
   * de 0 a 1. Roda na linha principal porque o conversor precisa dela.
   */
  /**
   * Faz a copia e confere o tamanho. Se o aparelho ignorar a taxa pedida e
   * a copia sair maior que o teto, refaz com a taxa corrigida pelo que
   * realmente saiu. Duas correcoes bastam.
   */
  suspend fun fazer(
    ctx: Context,
    origem: File,
    andamento: (Float) -> Unit,
  ): File {
    var taxa = taxaPara(origem)
    var saida = uma(ctx, origem, taxa, andamento)
    var voltas = 0
    while (saida.length() > TETO && voltas < 2) {
      voltas++
      val fator = TETO.toDouble() / saida.length().toDouble()
      taxa = (taxa * fator * 0.9).toInt().coerceAtLeast(120_000)
      saida.delete()
      andamento(0f)
      saida = uma(ctx, origem, taxa, andamento)
    }
    return saida
  }

  /** A taxa que faz a copia caber no teto, pelo tempo do video. */
  private fun taxaPara(origem: File): Int {
    val segundos = (duracao(origem) / 1000.0).coerceAtLeast(1.0)
    val cabe = ((TETO * 8) / segundos).toInt() - 64_000
    return cabe.coerceIn(200_000, 2_500_000)
  }

  private suspend fun uma(
    ctx: Context,
    origem: File,
    taxa: Int,
    andamento: (Float) -> Unit,
  ): File = withContext(Dispatchers.Main) {
    val saida = File(ctx.cacheDir, "web-${origem.name.substringBeforeLast('.')}.mp4")
    saida.delete()
    saida.parentFile?.mkdirs()

    val altura = if (taxa < 500_000) 360 else 480

    suspendCancellableCoroutine { espera ->
      val mao = Handler(Looper.getMainLooper())
      val relogio = ProgressHolder()
      var conversor: Transformer? = null

      val bater = object : Runnable {
        override fun run() {
          val t = conversor ?: return
          if (t.getProgress(relogio) == Transformer.PROGRESS_STATE_AVAILABLE) {
            andamento(relogio.progress / 100f)
          }
          mao.postDelayed(this, 600)
        }
      }

      val t = Transformer.Builder(ctx)
        .setVideoMimeType(MimeTypes.VIDEO_H264)
        .setAudioMimeType(MimeTypes.AUDIO_AAC)
        .setEncoderFactory(
          DefaultEncoderFactory.Builder(ctx)
            .setRequestedVideoEncoderSettings(
              VideoEncoderSettings.Builder().setBitrate(taxa).build()
            )
            .setEnableFallback(true)
            .build()
        )
        .addListener(object : Transformer.Listener {
          override fun onCompleted(c: Composition, r: ExportResult) {
            mao.removeCallbacks(bater)
            if (espera.isActive) espera.resume(saida)
          }

          override fun onError(c: Composition, r: ExportResult, e: ExportException) {
            mao.removeCallbacks(bater)
            if (espera.isActive) espera.resumeWithException(e)
          }
        })
        .build()
      conversor = t

      espera.invokeOnCancellation {
        mao.removeCallbacks(bater)
        runCatching { t.cancel() }
      }

      val pedaco = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(origem)))
        .setEffects(Effects(emptyList(), listOf(Presentation.createForHeight(altura))))
        .build()

      runCatching { t.start(pedaco, saida.absolutePath) }
        .onFailure { if (espera.isActive) espera.resumeWithException(it) }

      mao.postDelayed(bater, 600)
    }
  }
}

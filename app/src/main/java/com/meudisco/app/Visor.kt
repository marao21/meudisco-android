package com.meudisco.app

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Abre o arquivo sem sair do app: video e audio tocam, imagem aparece.
 *
 * Video e audio de uma parte so tocam **em fluxo** — o player pede ao Telegram
 * os pedacos conforme precisa, entao comeca quase na hora. Imagem e arquivo
 * fatiado em varias partes sao baixados antes.
 */
@OptIn(UnstableApi::class, ExperimentalMaterial3Api::class)
@Composable
fun Visor(a: Guardado, fechar: () -> Unit) {
  val ctx = LocalContext.current
  val disco = App.disco

  var erro by remember { mutableStateOf<String?>(null) }
  var baixando by remember { mutableStateOf(false) }
  var quanto by remember { mutableStateOf(0f) }
  var pronto by remember { mutableStateOf<File?>(disco.jaNoAparelho(a)) }
  var fileId by remember { mutableStateOf(0) }

  val emFluxo = a.partes == 1 && (a.tipo == Tipo.VIDEO || a.tipo == Tipo.AUDIO)

  LaunchedEffect(a.id) {
    try {
      if (emFluxo && pronto == null) {
        fileId = withContext(Dispatchers.IO) { disco.fileIdDaParte(a.id, 0) }
      } else if (pronto == null) {
        baixando = true
        val f = withContext(Dispatchers.IO) {
          disco.baixar(a.id) { p ->
            quanto = if (p.total > 0) (p.feito.toFloat() / p.total).coerceIn(0f, 1f) else 0f
          }
        }
        pronto = f
        baixando = false
      }
    } catch (e: Throwable) {
      baixando = false
      erro = e.message ?: "nao consegui abrir"
    }
  }

  Scaffold(
    topBar = {
      TopAppBar(
        title = { Text(a.nome, maxLines = 1) },
        navigationIcon = {
          IconButton(onClick = fechar) { Icon(Icons.Filled.ArrowBack, "Voltar") }
        },
      )
    },
  ) { pad ->
    Box(
      Modifier.padding(pad).fillMaxSize(),
      contentAlignment = Alignment.Center,
    ) {
      when {
        erro != null -> Column(
          Modifier.padding(24.dp),
          horizontalAlignment = Alignment.CenterHorizontally,
        ) {
          Text(erro!!, textAlign = TextAlign.Center)
          Spacer(Modifier.height(16.dp))
          Button(onClick = fechar) { Text("Voltar") }
        }

        baixando -> Column(
          Modifier.padding(24.dp),
          horizontalAlignment = Alignment.CenterHorizontally,
        ) {
          CircularProgressIndicator(progress = { quanto })
          Spacer(Modifier.height(16.dp))
          Text("trazendo do Telegram... ${(quanto * 100).toInt()}%")
        }

        a.tipo == Tipo.IMAGEM && pronto != null ->
          AsyncImage(
            model = pronto,
            contentDescription = a.nome,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Fit,
          )

        (a.tipo == Tipo.VIDEO || a.tipo == Tipo.AUDIO) && (pronto != null || fileId != 0) -> {
          val player = remember(a.id, pronto, fileId) {
            ExoPlayer.Builder(ctx).build().apply {
              val local = pronto
              if (local != null) {
                setMediaItem(MediaItem.fromUri(android.net.Uri.fromFile(local)))
              } else {
                val fonte = ProgressiveMediaSource.Factory(FluxoTd.Fabrica())
                  .createMediaSource(
                    MediaItem.fromUri(FluxoTd.endereco(fileId, a.tamanho))
                  )
                setMediaSource(fonte)
              }
              prepare()
              playWhenReady = true
            }
          }
          DisposableEffect(player) { onDispose { player.release() } }
          AndroidView(
            factory = { PlayerView(it).apply { this.player = player; useController = true } },
            modifier = Modifier.fillMaxSize(),
          )
        }

        pronto != null -> Column(
          Modifier.padding(24.dp),
          horizontalAlignment = Alignment.CenterHorizontally,
        ) {
          Text("Esse tipo de arquivo nao abre aqui dentro.", textAlign = TextAlign.Center)
          Spacer(Modifier.height(8.dp))
          Text(
            Tamanho.humano(a.tamanho),
            style = MaterialTheme.typography.bodySmall,
            color = Color.Gray,
          )
          Spacer(Modifier.height(16.dp))
          Button(onClick = { abrirFora(ctx, pronto!!, a.mime) }) { Text("Abrir em outro app") }
        }

        else -> CircularProgressIndicator()
      }
    }
  }
}

fun abrirFora(ctx: android.content.Context, f: File, mime: String) {
  val uri = androidx.core.content.FileProvider.getUriForFile(ctx, "${ctx.packageName}.arquivos", f)
  ctx.startActivity(
    android.content.Intent(android.content.Intent.ACTION_VIEW).apply {
      setDataAndType(uri, mime)
      addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
  )
}

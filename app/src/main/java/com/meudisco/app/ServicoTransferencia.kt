package com.meudisco.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Carrega a fila em primeiro plano, com notificacao, para o Android nao matar
 * o envio de um arquivo grande quando a tela apaga.
 */
class ServicoTransferencia : Service() {

  private val escopo = CoroutineScope(Dispatchers.IO)
  private var trabalho: Job? = null

  override fun onBind(intent: Intent?): IBinder? = null

  override fun onCreate() {
    super.onCreate()
    canal()
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    startForeground(1, aviso("Meu Disco", "preparando..."))
    if (trabalho?.isActive != true) trabalho = escopo.launch { rodar() }
    return START_NOT_STICKY
  }

  private suspend fun rodar() {
    val disco = App.disco
    while (true) {
      val t = Fila.tirar() ?: break
      try {
        when (t.tipo) {
          Fila.Tipo.SUBIR -> {
            val uri = t.uri ?: continue
            disco.enviar(uri, t.caminho) { p ->
              Fila.andando.value = Fila.Andando(t, p.feito, p.total, p.parte, p.partes)
              mostrar("Enviando ${t.nome}", p)
            }
            Fila.recados.tryEmit("${t.nome} foi para o disco")
          }
          Fila.Tipo.BAIXAR -> {
            val id = t.id ?: continue
            disco.baixar(id) { p ->
              Fila.andando.value = Fila.Andando(t, p.feito, p.total, p.parte, p.partes)
              mostrar("Baixando ${t.nome}", p)
            }
            Fila.recados.tryEmit("${t.nome} esta no aparelho")
          }
        }
        Fila.mexeu.tryEmit(Unit)
      } catch (e: Throwable) {
        if (!Td.online()) {
          // Sem internet nao e erro do arquivo: ele volta para a fila e
          // espera a linha voltar.
          Fila.por(t)
          Fila.recados.tryEmit("sem internet: ${t.nome} fica esperando")
          Fila.andando.value = null
          break
        }
        Fila.recados.tryEmit("${t.nome}: ${e.message ?: "falhou"}")
      } finally {
        Fila.andando.value = null
      }
    }
    stopForeground(STOP_FOREGROUND_REMOVE)
    stopSelf()
  }

  private fun mostrar(titulo: String, p: Disco.Passo) {
    val n = getSystemService(NotificationManager::class.java)
    val linha = if (p.partes > 1) "parte ${p.parte} de ${p.partes}" else medida(p.feito, p.total)
    n.notify(
      1,
      NotificationCompat.Builder(this, CANAL)
        .setContentTitle(titulo)
        .setContentText(linha)
        .setSmallIcon(android.R.drawable.stat_sys_upload)
        .setOngoing(true)
        .setProgress(1000, ((p.feito.toDouble() / maxOf(p.total, 1L)) * 1000).toInt(), p.total <= 0)
        .build(),
    )
  }

  private fun medida(feito: Long, total: Long): String =
    "${Tamanho.humano(feito)} de ${Tamanho.humano(total)}"

  private fun aviso(titulo: String, texto: String): Notification =
    NotificationCompat.Builder(this, CANAL)
      .setContentTitle(titulo)
      .setContentText(texto)
      .setSmallIcon(android.R.drawable.stat_sys_upload)
      .setOngoing(true)
      .build()

  private fun canal() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      getSystemService(NotificationManager::class.java).createNotificationChannel(
        NotificationChannel(CANAL, "Transferencias", NotificationManager.IMPORTANCE_LOW)
      )
    }
  }

  override fun onDestroy() {
    trabalho?.cancel()
    super.onDestroy()
  }

  companion object {
    private const val CANAL = "transferencias"

    fun acordar(ctx: Context) {
      ContextCompat.startForegroundService(ctx, Intent(ctx, ServicoTransferencia::class.java))
    }
  }
}

object Tamanho {
  fun humano(b: Long): String {
    if (b < 1024) return "$b B"
    val k = b / 1024.0
    if (k < 1024) return String.format("%.0f KB", k)
    val m = k / 1024.0
    if (m < 1024) return String.format("%.1f MB", m)
    return String.format("%.2f GB", m / 1024.0)
  }
}

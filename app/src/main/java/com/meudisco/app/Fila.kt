package com.meudisco.app

import android.net.Uri
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * A fila de transferencias. A tela coloca tarefas aqui; o servico em primeiro
 * plano tira e executa, para que a transferencia nao morra quando o app sai
 * da frente.
 */
object Fila {

  enum class Tipo { SUBIR, BAIXAR }

  data class Tarefa(
    val tipo: Tipo,
    val nome: String,
    val uri: Uri? = null,
    val id: String? = null,
    /** Para onde vai, quando e envio: "" e a raiz. */
    val caminho: String = "",
  )

  data class Andando(
    val tarefa: Tarefa,
    val feito: Long,
    val total: Long,
    val parte: Int,
    val partes: Int,
  ) {
    val fracao: Float get() = if (total > 0) (feito.toFloat() / total).coerceIn(0f, 1f) else 0f
  }

  val esperando = MutableStateFlow<List<Tarefa>>(emptyList())
  val andando = MutableStateFlow<Andando?>(null)

  /** Avisos para a tela: erro, fim de transferencia. */
  val recados = MutableSharedFlow<String>(extraBufferCapacity = 16)

  /** Bateu aqui: a lista de arquivos mudou. */
  val mexeu = MutableSharedFlow<Unit>(replay = 1, extraBufferCapacity = 4)

  fun por(t: Tarefa) {
    esperando.value = esperando.value + t
  }

  fun tirar(): Tarefa? {
    val l = esperando.value
    if (l.isEmpty()) return null
    esperando.value = l.drop(1)
    return l.first()
  }

  fun vazia(): Boolean = esperando.value.isEmpty() && andando.value == null
}

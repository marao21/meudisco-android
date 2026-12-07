package com.meudisco.app

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import org.drinkless.tdlib.Client
import org.drinkless.tdlib.TdApi
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Em que ponto do login a conta esta. */
sealed interface Porta {
  object Iniciando : Porta
  /** Sem apiId/apiHash nao da nem para conectar: pedir ao dono do aparelho. */
  object PedeChave : Porta
  object PedeTelefone : Porta
  data class PedeCodigo(val enviadoPara: String?) : Porta
  data class PedeSenha(val dica: String?) : Porta
  /** Login por QR: este link vira o QR que outro aparelho le. */
  data class PedeQr(val link: String) : Porta
  object Dentro : Porta
  object Fechada : Porta
  data class Travou(val recado: String) : Porta
}

/** Como esta a linha com o Telegram neste instante. */
enum class Linha { SEM_INTERNET, CONECTANDO, ATUALIZANDO, BOA }

class ErroTd(val codigo: Int, recado: String) : Exception(recado)

/**
 * Uma instancia do TDLib para o app inteiro. O TDLib guarda a sessao em
 * disco, entao o login sobrevive a fechar o app.
 */
@SuppressLint("StaticFieldLeak") // E o contexto do Application: vive tanto quanto o processo.
object Td {

  private lateinit var ctx: Context
  private var cliente: Client? = null

  private val _porta = MutableStateFlow<Porta>(Porta.Iniciando)
  val porta: StateFlow<Porta> = _porta.asStateFlow()

  private val _avisos = MutableSharedFlow<TdApi.Object>(replay = 64, extraBufferCapacity = 256)
  /** Todo update cru do TDLib, para quem quiser escutar (progresso de arquivo, etc). */
  val avisos: SharedFlow<TdApi.Object> = _avisos.asSharedFlow()

  private val _linha = MutableStateFlow(Linha.CONECTANDO)
  val linha: StateFlow<Linha> = _linha.asStateFlow()

  @Volatile private var meuId: Long = 0
  @Volatile private var saindoDeProposito = false

  fun iniciar(contexto: Context) {
    if (cliente != null) return
    ctx = contexto.applicationContext

    try {
      Client.execute(TdApi.SetLogVerbosityLevel().apply { newVerbosityLevel = 1 })
    } catch (_: Throwable) {
    }

    abrirCliente()
  }

  private fun abrirCliente() {
    cliente = Client.create(
      { obj -> aoReceber(obj) },
      { e -> _porta.value = Porta.Travou(e.message ?: "erro no TDLib") },
      { _ -> },
    )
  }

  private fun aoReceber(obj: TdApi.Object) {
    if (obj is TdApi.UpdateAuthorizationState) {
      aoMudarLogin(obj.authorizationState)
    }
    if (obj is TdApi.UpdateConnectionState) {
      _linha.value = when (obj.state) {
        is TdApi.ConnectionStateReady -> Linha.BOA
        is TdApi.ConnectionStateUpdating -> Linha.ATUALIZANDO
        is TdApi.ConnectionStateWaitingForNetwork -> Linha.SEM_INTERNET
        else -> Linha.CONECTANDO
      }
    }
    _avisos.tryEmit(obj)
  }

  private fun aoMudarLogin(estado: TdApi.AuthorizationState) {
    when (estado) {
      is TdApi.AuthorizationStateWaitTdlibParameters -> mandarParametros()

      is TdApi.AuthorizationStateWaitPhoneNumber -> _porta.value = Porta.PedeTelefone

      is TdApi.AuthorizationStateWaitCode -> {
        val tipo = estado.codeInfo?.type
        val onde = when (tipo) {
          is TdApi.AuthenticationCodeTypeTelegramMessage -> "o proprio Telegram"
          is TdApi.AuthenticationCodeTypeSms -> "SMS"
          is TdApi.AuthenticationCodeTypeCall -> "chamada"
          else -> null
        }
        _porta.value = Porta.PedeCodigo(onde)
      }

      is TdApi.AuthorizationStateWaitPassword ->
        _porta.value = Porta.PedeSenha(estado.passwordHint?.ifEmpty { null })

      is TdApi.AuthorizationStateWaitOtherDeviceConfirmation ->
        _porta.value = Porta.PedeQr(estado.link)

      is TdApi.AuthorizationStateWaitRegistration ->
        _porta.value = Porta.Travou(
          "Esse numero nao tem conta no Telegram. Crie a conta no app do Telegram primeiro."
        )

      is TdApi.AuthorizationStateWaitEmailAddress, is TdApi.AuthorizationStateWaitEmailCode ->
        _porta.value = Porta.Travou(
          "Essa conta exige confirmacao por e-mail, que este app ainda nao faz. " +
            "Entre pelo QR a partir de um aparelho ja logado."
        )

      is TdApi.AuthorizationStateReady -> {
        _porta.value = Porta.Dentro
      }

      is TdApi.AuthorizationStateClosed -> {
        // O TDLib se fecha sozinho de vez em quando (memoria curta, reinicio
        // interno) e tambem depois de sair. Antes o app ficava parado numa
        // tela morta: agora abre outro cliente, que recarrega a sessao do
        // disco. Depois de uma saida de proposito, ele vai cair na tela de
        // telefone, que e o certo.
        cliente = null
        meuId = 0
        _porta.value = Porta.Iniciando
        _linha.value = Linha.CONECTANDO
        saindoDeProposito = false
        abrirCliente()
      }

      is TdApi.AuthorizationStateLoggingOut -> _porta.value = Porta.Iniciando

      else -> {}
    }
  }

  private fun mandarParametros() {
    if (!Chave.tem(ctx)) {
      _porta.value = Porta.PedeChave
      return
    }
    val p = TdApi.SetTdlibParameters().apply {
      databaseDirectory = File(ctx.filesDir, "td").absolutePath
      filesDirectory = File(ctx.filesDir, "td-arquivos").absolutePath
      useFileDatabase = true
      useChatInfoDatabase = true
      useMessageDatabase = true
      useSecretChats = false
      apiId = Chave.id(ctx)
      apiHash = Chave.hash(ctx)
      systemLanguageCode = "pt-br"
      deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}"
      systemVersion = "Android ${Build.VERSION.RELEASE}"
      applicationVersion = BuildConfig.VERSION_NAME
    }
    cliente?.send(p) { r ->
      if (r is TdApi.Error) _porta.value = Porta.Travou("TDLib recusou os parametros: ${r.message}")
    }
  }

  /** Manda uma funcao ao TDLib e espera a resposta. Erro vira excecao. */
  suspend fun <T : TdApi.Object> pedir(f: TdApi.Function<T>): T =
    suspendCancellableCoroutine { cont: CancellableContinuation<T> ->
      val c = cliente
      if (c == null) {
        cont.resumeWithException(ErroTd(0, "TDLib nao esta rodando"))
        return@suspendCancellableCoroutine
      }
      c.send(f, { r ->
        if (!cont.isActive) return@send
        if (r is TdApi.Error) cont.resumeWithException(ErroTd(r.code, r.message))
        else @Suppress("UNCHECKED_CAST") cont.resume(r as T)
      }, { e ->
        if (cont.isActive) cont.resumeWithException(ErroTd(0, e.message ?: "falhou"))
      })
    }

  // ---- login ----

  fun entrarComTelefone(numero: String) {
    val f = TdApi.SetAuthenticationPhoneNumber().apply {
      phoneNumber = numero
      settings = TdApi.PhoneNumberAuthenticationSettings().apply {
        allowFlashCall = false
        allowMissedCall = false
        isCurrentPhoneNumber = false
      }
    }
    cliente?.send(f) { r -> if (r is TdApi.Error) _porta.value = Porta.Travou(r.message) }
  }

  fun entrarComQr() {
    cliente?.send(TdApi.RequestQrCodeAuthentication().apply { otherUserIds = longArrayOf() }) { r ->
      if (r is TdApi.Error) _porta.value = Porta.Travou(r.message)
    }
  }

  fun mandarCodigo(codigo: String) {
    cliente?.send(TdApi.CheckAuthenticationCode().apply { code = codigo.trim() }) { r ->
      if (r is TdApi.Error) _porta.value = Porta.Travou(recadoBonito(r))
    }
  }

  fun mandarSenha(senha: String) {
    cliente?.send(TdApi.CheckAuthenticationPassword().apply { password = senha }) { r ->
      if (r is TdApi.Error) _porta.value = Porta.Travou(recadoBonito(r))
    }
  }

  /** Chamado depois que o dono digita apiId/apiHash na tela. */
  fun guardarChave(id: Int, hash: String) {
    Chave.salvar(ctx, id, hash)
    _porta.value = Porta.Iniciando
    mandarParametros()
  }

  /** Volta de um estado Travou para a tela de telefone, sem apagar a sessao. */
  fun tentarDeNovo() {
    cliente?.send(TdApi.GetAuthorizationState()) { r ->
      if (r is TdApi.AuthorizationState) aoMudarLogin(r)
    }
  }

  fun sair() {
    saindoDeProposito = true
    cliente?.send(TdApi.LogOut()) {}
  }

  /** Esta logado e com linha boa o bastante para pedir coisa ao Telegram. */
  fun online(): Boolean =
    _porta.value is Porta.Dentro && _linha.value != Linha.SEM_INTERNET

  private fun recadoBonito(e: TdApi.Error): String = when {
    e.message.contains("PHONE_CODE_INVALID") -> "Codigo errado."
    e.message.contains("PHONE_CODE_EXPIRED") -> "O codigo venceu. Peca outro."
    e.message.contains("PASSWORD_HASH_INVALID") -> "Senha errada."
    e.message.contains("FLOOD_WAIT") -> "O Telegram pediu para esperar um pouco: ${e.message}"
    else -> e.message
  }

  /**
   * O chat das Mensagens Salvas, que e o nosso "disco". Chamar so depois
   * de Porta.Dentro.
   */
  suspend fun discoChatId(): Long {
    if (meuId == 0L) meuId = pedir(TdApi.GetMe()).id
    val chat = pedir(TdApi.CreatePrivateChat().apply { userId = meuId; force = true })
    return chat.id
  }
}

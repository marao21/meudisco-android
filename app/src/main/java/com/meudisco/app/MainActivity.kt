package com.meudisco.app

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import coil.compose.AsyncImage
import kotlinx.coroutines.withContext
import java.io.File

class MainActivity : ComponentActivity() {

  override fun onNewIntent(novo: Intent) {
    super.onNewIntent(novo)
    setIntent(novo)
    Recebidos.pegarDe(novo)
  }

  override fun onCreate(estado: Bundle?) {
    super.onCreate(estado)
    Td.iniciar(this)
    Recebidos.pegarDe(intent)

    setContent {
      TemaMeuDisco {
        val pedirAviso = rememberLauncherForActivityResult(
          ActivityResultContracts.RequestPermission()
        ) { }
        LaunchedEffect(Unit) {
          if (Build.VERSION.SDK_INT >= 33) pedirAviso.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        Casa()
      }
    }
  }
}

@Composable
private fun Casa() {
  val porta by Td.porta.collectAsStateWithLifecycle()
  Surface(Modifier.fillMaxSize()) {
    when (val p = porta) {
      is Porta.Dentro -> Lista()
      is Porta.PedeChave -> Configurar()
      is Porta.Iniciando -> Esperando("abrindo o disco...")
      is Porta.Fechada -> Esperando("sessao encerrada")
      is Porta.Travou -> Recado(p.recado)
      else -> Entrada(p)
    }
  }
}

@Composable
private fun Esperando(texto: String) {
  Column(
    Modifier.fillMaxSize(),
    verticalArrangement = Arrangement.Center,
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    CircularProgressIndicator()
    Spacer(Modifier.height(16.dp))
    Text(texto)
  }
}

@Composable
private fun Recado(texto: String) {
  Column(
    Modifier.fillMaxSize().padding(24.dp),
    verticalArrangement = Arrangement.Center,
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Icon(Icons.Filled.ErrorOutline, null, Modifier.size(48.dp))
    Spacer(Modifier.height(16.dp))
    Text(texto, textAlign = TextAlign.Center)
    Spacer(Modifier.height(24.dp))
    Button(onClick = { Td.tentarDeNovo() }) { Text("Tentar de novo") }
  }
}

// ---------- a credencial do Telegram ----------

@Composable
private fun Configurar() {
  val ctx = LocalContextCompat()
  var id by remember { mutableStateOf("") }
  var hash by remember { mutableStateOf("") }
  var reclamacao by remember { mutableStateOf<String?>(null) }

  Column(
    Modifier
      .fillMaxSize()
      .verticalScroll(rememberScrollState())
      .padding(24.dp),
  ) {
    Spacer(Modifier.height(32.dp))
    Text("Primeira vez por aqui", style = MaterialTheme.typography.headlineMedium)
    Spacer(Modifier.height(12.dp))
    Text(
      "O Telegram exige que cada app tenha a propria credencial. E de graca e " +
        "leva dois minutos. So precisa ser feito uma vez neste aparelho.",
      style = MaterialTheme.typography.bodyMedium,
    )
    Spacer(Modifier.height(20.dp))

    Card(Modifier.fillMaxWidth()) {
      Column(Modifier.padding(16.dp)) {
        Passo(1, "Abra my.telegram.org e entre com o seu numero. O codigo chega dentro do proprio Telegram.")
        Passo(2, "Toque em API development tools.")
        Passo(3, "Preencha App title e Short name com qualquer coisa (ex.: MeuDisco) e confirme.")
        Passo(4, "Copie os dois valores que aparecem: api_id e api_hash.")
        Spacer(Modifier.height(12.dp))
        Button(
          onClick = {
            ctx.startActivity(
              Intent(Intent.ACTION_VIEW, Uri.parse("https://my.telegram.org/auth"))
            )
          },
          modifier = Modifier.fillMaxWidth(),
        ) { Text("Abrir my.telegram.org") }
      }
    }

    Spacer(Modifier.height(20.dp))

    OutlinedTextField(
      value = id,
      onValueChange = { id = it.filter { c -> c.isDigit() }; reclamacao = null },
      label = { Text("api_id") },
      placeholder = { Text("1234567") },
      singleLine = true,
      keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
        keyboardType = KeyboardType.Number
      ),
      modifier = Modifier.fillMaxWidth(),
    )
    Spacer(Modifier.height(12.dp))
    OutlinedTextField(
      value = hash,
      onValueChange = { hash = it.trim(); reclamacao = null },
      label = { Text("api_hash") },
      placeholder = { Text("32 letras e numeros") },
      singleLine = true,
      modifier = Modifier.fillMaxWidth(),
    )

    reclamacao?.let {
      Spacer(Modifier.height(8.dp))
      Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
    }

    Spacer(Modifier.height(20.dp))
    Button(
      onClick = {
        val n = id.toIntOrNull() ?: 0
        when {
          n <= 0 -> reclamacao = "O api_id e so numero."
          hash.length < 32 -> reclamacao = "O api_hash tem 32 caracteres."
          else -> Td.guardarChave(n, hash)
        }
      },
      enabled = id.isNotBlank() && hash.isNotBlank(),
      modifier = Modifier.fillMaxWidth(),
    ) { Text("Salvar e conectar") }

    Spacer(Modifier.height(16.dp))
    Text(
      "A credencial fica guardada so neste aparelho.",
      style = MaterialTheme.typography.bodySmall,
    )
  }
}

@Composable
private fun Passo(n: Int, texto: String) {
  Row(Modifier.padding(vertical = 6.dp)) {
    Text("$n.", Modifier.width(24.dp), style = MaterialTheme.typography.titleSmall)
    Text(texto, style = MaterialTheme.typography.bodyMedium)
  }
}

// ---------- login ----------

private enum class Porta2Aba { QR, TELEFONE }

@Composable
private fun Entrada(porta: Porta) {
  var aba by remember { mutableStateOf(Porta2Aba.TELEFONE) }
  var telefone by remember { mutableStateOf("+55 ") }
  var codigo by remember { mutableStateOf("") }
  var senha by remember { mutableStateOf("") }

  // Entrar na aba do QR ja pede o link ao Telegram.
  LaunchedEffect(aba) {
    if (aba == Porta2Aba.QR && porta !is Porta.PedeQr) Td.entrarComQr()
  }

  Column(
    Modifier
      .fillMaxSize()
      .verticalScroll(rememberScrollState())
      .padding(24.dp),
  ) {
    Spacer(Modifier.height(32.dp))
    Text("Entrar no Telegram", style = MaterialTheme.typography.headlineMedium)
    Spacer(Modifier.height(8.dp))
    Text(
      "Depois do login e automatico: seus arquivos ficam nas Mensagens Salvas " +
        "da sua conta e o disco aparece no gerenciador de arquivos.",
      style = MaterialTheme.typography.bodyMedium,
    )
    Spacer(Modifier.height(24.dp))

    when (porta) {
      is Porta.PedeCodigo -> {
        Text(
          porta.enviadoPara?.let { "O codigo chegou por $it." }
            ?: "Digite o codigo que o Telegram mandou."
        )
        Spacer(Modifier.height(16.dp))
        OutlinedTextField(
          value = codigo,
          onValueChange = { codigo = it },
          label = { Text("Codigo") },
          keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
            keyboardType = KeyboardType.NumberPassword
          ),
          modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(16.dp))
        Button(
          onClick = { Td.mandarCodigo(codigo) },
          enabled = codigo.length >= 4,
          modifier = Modifier.fillMaxWidth(),
        ) { Text("Entrar") }
      }

      is Porta.PedeSenha -> {
        Text("Essa conta tem verificacao em duas etapas." + (porta.dica?.let { " Dica: $it" } ?: ""))
        Spacer(Modifier.height(16.dp))
        OutlinedTextField(
          value = senha,
          onValueChange = { senha = it },
          label = { Text("Senha da nuvem") },
          visualTransformation = PasswordVisualTransformation(),
          modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(16.dp))
        Button(
          onClick = { Td.mandarSenha(senha) },
          enabled = senha.isNotEmpty(),
          modifier = Modifier.fillMaxWidth(),
        ) { Text("Entrar") }
      }

      else -> {
        TabRow(selectedTabIndex = aba.ordinal) {
          Tab(
            selected = aba == Porta2Aba.QR,
            onClick = { aba = Porta2Aba.QR },
            text = { Text("QR Code") },
          )
          Tab(
            selected = aba == Porta2Aba.TELEFONE,
            onClick = { aba = Porta2Aba.TELEFONE },
            text = { Text("Telefone") },
          )
        }
        Spacer(Modifier.height(24.dp))
        when (aba) {
          Porta2Aba.TELEFONE -> PorTelefone(telefone) { telefone = it }
          Porta2Aba.QR -> PorQr(porta)
        }
      }
    }
  }
}

/**
 * Deixa o numero com a cara de numero enquanto a pessoa digita. Guarda so
 * os algarismos; o +55, os parenteses e o travessao sao desenho. Quem for
 * de fora do Brasil escreve o proprio codigo e o campo nao enfeita.
 */
internal fun desenharTelefone(cru: String): String {
  val d = cru.filter { it.isDigit() }
  if (d.isEmpty()) return "+55 "
  if (!d.startsWith("55")) return "+$d"
  val r = d.drop(2)
  if (r.isEmpty()) return "+55 "
  if (r.length <= 2) return "+55 ($r"
  val ddd = r.take(2)
  val resto = r.drop(2)
  if (resto.length <= 4) return "+55 ($ddd) $resto"
  val corte = if (resto.length > 8) 5 else 4
  return "+55 ($ddd) ${resto.take(corte)}-${resto.drop(corte).take(4)}"
}

@Composable
private fun PorTelefone(telefone: String, mudou: (String) -> Unit) {
  Card(Modifier.fillMaxWidth()) {
    Column(Modifier.padding(16.dp)) {
      Text("Seu numero", style = MaterialTheme.typography.titleMedium)
      Spacer(Modifier.height(12.dp))
      OutlinedTextField(
        value = telefone,
        onValueChange = { mudou(desenharTelefone(it)) },
        label = { Text("Numero do Telegram, com DDI e DDD") },
        placeholder = { Text("+55 (00) 00000-0000") },
        singleLine = true,
        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
          keyboardType = KeyboardType.Phone
        ),
        modifier = Modifier.fillMaxWidth(),
      )
      Spacer(Modifier.height(16.dp))
      Button(
        onClick = { Td.entrarComTelefone(telefone.filter { it.isDigit() || it == '+' }) },
        enabled = telefone.count { it.isDigit() } >= 10,
      ) { Text("Enviar codigo") }
    }
  }
}

@Composable
private fun PorQr(porta: Porta) {
  Card(Modifier.fillMaxWidth()) {
    Column(
      Modifier.padding(16.dp).fillMaxWidth(),
      horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      val link = (porta as? Porta.PedeQr)?.link
      if (link == null) {
        CircularProgressIndicator()
        Spacer(Modifier.height(16.dp))
        Text("gerando o codigo...")
      } else {
        val desenho = remember(link) { Qr.desenhar(link) }
        if (desenho != null) {
          Image(
            bitmap = desenho.asImageBitmap(),
            contentDescription = "QR para entrar",
            modifier = Modifier.size(260.dp),
          )
        } else {
          Text(link, style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.height(16.dp))
        Text(
          "No Telegram de outro aparelho: Ajustes -> Dispositivos -> " +
            "Vincular aparelho, e aponte para este codigo.",
          style = MaterialTheme.typography.bodyMedium,
          textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(8.dp))
        Text(
          "O codigo se renova sozinho de tempos em tempos.",
          style = MaterialTheme.typography.bodySmall,
          textAlign = TextAlign.Center,
        )
      }
    }
  }
}

// ---------- lista ----------

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun Lista() {
  val escopo = rememberCoroutineScope()
  val ctx = LocalContextCompat()
  val disco = App.disco

  var aba by remember { mutableStateOf(Aba.INICIO) }
  var busca by remember { mutableStateOf("") }
  var caminho by remember { mutableStateOf("") }
  var arquivos by remember { mutableStateOf(emptyList<Guardado>()) }
  var todos by remember { mutableStateOf(emptyList<Guardado>()) }
  var pastas by remember { mutableStateOf(emptyList<Pasta>()) }
  var sincronizando by remember { mutableStateOf(false) }
  var vendo by remember { mutableStateOf<Guardado?>(null) }
  var criandoPasta by remember { mutableStateOf(false) }
  var apagandoPasta by remember { mutableStateOf<Pasta?>(null) }
  var preparando by remember { mutableStateOf<String?>(null) }
  var movendo by remember { mutableStateOf<Guardado?>(null) }
  var fazendoLink by remember { mutableStateOf<String?>(null) }
  var passoDoLink by remember { mutableStateOf<String?>(null) }
  var selecionados by remember { mutableStateOf(emptySet<String>()) }
  var apagandoVarios by remember { mutableStateOf(false) }
  var linkPronto by remember { mutableStateOf<Pair<String, String>?>(null) }
  var confirmandoSaida by remember { mutableStateOf(false) }
  val area = androidx.compose.ui.platform.LocalClipboardManager.current
  var quantoPreparado by remember { mutableStateOf(0f) }

  val linha by Td.linha.collectAsStateWithLifecycle()
  val andando by Fila.andando.collectAsStateWithLifecycle()
  val esperando by Fila.esperando.collectAsStateWithLifecycle()
  val avisos = remember { SnackbarHostState() }

  fun recarregar() {
    arquivos = disco.indice.arquivosDe(caminho)
    pastas = disco.indice.pastasDe(caminho)
    todos = disco.indice.lista()
  }

  LaunchedEffect(caminho) { recarregar() }

  // Sem internet a lista sai do catalogo local, calada: nada de erro na cara.
  LaunchedEffect(Unit) {
    recarregar()
    if (!Td.online()) return@LaunchedEffect
    sincronizando = true
    try {
      withContext(Dispatchers.IO) { disco.sincronizar() }
    } catch (e: Throwable) {
      if (Td.online()) avisos.showSnackbar("nao consegui ler o disco: ${e.message}")
    }
    sincronizando = false
    recarregar()
  }
  LaunchedEffect(Unit) {
    Recebidos.chegando.collect { vindos ->
      if (vindos.isEmpty()) return@collect
      for (u in vindos) {
        try {
          ctx.contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: SecurityException) {
        }
        Fila.por(Fila.Tarefa(Fila.Tipo.SUBIR, nomeCurto(u), uri = u, caminho = caminho))
      }
      Recebidos.limpar()
      ServicoTransferencia.acordar(ctx)
      val onde = if (caminho.isEmpty()) "no disco" else "em $caminho"
      avisos.showSnackbar(
        if (vindos.size == 1) "guardando 1 arquivo $onde"
        else "guardando ${vindos.size} arquivos $onde"
      )
    }
  }

  LaunchedEffect(Unit) { Fila.mexeu.collect { recarregar() } }
  LaunchedEffect(Unit) { Fila.recados.collect { avisos.showSnackbar(it) } }

  val escolher = rememberLauncherForActivityResult(
    ActivityResultContracts.OpenDocument()
  ) { uri: Uri? ->
    if (uri != null) {
      try {
        ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
      } catch (_: SecurityException) {
      }
      Fila.por(Fila.Tarefa(Fila.Tipo.SUBIR, nomeCurto(uri), uri = uri, caminho = caminho))
      ServicoTransferencia.acordar(ctx)
    }
  }

  fun mandarPara(a: Guardado) {
    escopo.launch {
      try {
        val pronto = disco.jaNoAparelho(a)
        val f = if (pronto != null) pronto else {
          preparando = a.nome
          quantoPreparado = 0f
          val baixado = withContext(Dispatchers.IO) {
            disco.baixar(a.id) { p ->
              quantoPreparado = if (p.total > 0) (p.feito.toFloat() / p.total).coerceIn(0f, 1f) else 0f
            }
          }
          preparando = null
          baixado
        }
        Mandar.compartilhar(ctx, f, a.mime, a.nome)
      } catch (e: Throwable) {
        preparando = null
        avisos.showSnackbar(e.message ?: "nao consegui preparar o arquivo")
      }
    }
  }

  preparando?.let { nome ->
    AlertDialog(
      onDismissRequest = { },
      title = { Text("Preparando para enviar") },
      text = {
        Column {
          Text(nome)
          Spacer(Modifier.height(12.dp))
          LinearProgressIndicator(
            progress = { quantoPreparado },
            modifier = Modifier.fillMaxWidth(),
          )
          Spacer(Modifier.height(8.dp))
          Text(
            "trazendo do Telegram... ${(quantoPreparado * 100).toInt()}%",
            style = MaterialTheme.typography.bodySmall,
          )
        }
      },
      confirmButton = {},
    )
  }

  fun gerarLink(a: Guardado) {
    escopo.launch {
      fazendoLink = a.nome
      passoDoLink = null
      try {
        val url = withContext(Dispatchers.IO) {
          disco.criarLink(a.id) { recado -> passoDoLink = recado }
        }
        fazendoLink = null
        linkPronto = a.nome to url
        recarregar()
      } catch (e: Throwable) {
        fazendoLink = null
        avisos.showSnackbar(e.message ?: "nao consegui criar o link")
      }
    }
  }

  if (apagandoVarios) {
    val quantos = selecionados.size
    AlertDialog(
      onDismissRequest = { apagandoVarios = false },
      title = { Text("Apagar $quantos arquivo(s)?") },
      text = { Text("Sai do disco e do Telegram. Nao tem volta.") },
      confirmButton = {
        TextButton(onClick = {
          val alvos = selecionados.toList()
          apagandoVarios = false
          selecionados = emptySet()
          escopo.launch {
            var deu = 0
            for (idAlvo in alvos) {
              try {
                withContext(Dispatchers.IO) { disco.apagar(idAlvo) }
                deu++
              } catch (_: Throwable) {
              }
            }
            recarregar()
            avisos.showSnackbar("$deu de ${alvos.size} apagado(s)")
          }
        }) { Text("Apagar") }
      },
      dismissButton = { TextButton(onClick = { apagandoVarios = false }) { Text("Deixa") } },
    )
  }

  fazendoLink?.let { nome ->
    AlertDialog(
      onDismissRequest = { },
      title = { Text("Preparando o link") },
      text = {
        Column {
          Text(nome)
          Spacer(Modifier.height(12.dp))
          LinearProgressIndicator(Modifier.fillMaxWidth())
          passoDoLink?.let {
            Spacer(Modifier.height(10.dp))
            Text(it, style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(4.dp))
            Text(
              "Video grande: o Telegram so mostra na web ate certo tamanho, " +
                "entao estou fazendo uma copia leve so para o link. O seu " +
                "arquivo continua inteiro no disco.",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      },
      confirmButton = {},
    )
  }

  linkPronto?.let { (nome, url) ->
    LaunchedEffect(url) {
      area.setText(androidx.compose.ui.text.AnnotatedString(url))
    }
    AlertDialog(
      onDismissRequest = { linkPronto = null },
      title = { Text("Link de $nome") },
      text = {
        Column {
          Card { Text(url, Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium) }
          Spacer(Modifier.height(12.dp))
          Text(
            if ("telesco.pe" in url)
              "Ja esta copiado. E o endereco do arquivo em si: abre direto em " +
                "qualquer navegador, sem pagina no meio. Para desfazer, use " +
                "Tirar o link no menu do arquivo."
            else
              "Ja esta copiado. Abre a pagina do arquivo em qualquer navegador, " +
                "com ou sem Telegram instalado. Para desfazer, use Tirar o link " +
                "no menu do arquivo.",
            style = MaterialTheme.typography.bodySmall,
          )
        }
      },
      confirmButton = {
        TextButton(onClick = {
          val texto = url
          linkPronto = null
          ctx.startActivity(
            Intent.createChooser(
              Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, texto)
              },
              "Enviar link",
            )
          )
        }) { Text("Enviar") }
      },
      dismissButton = {
        TextButton(onClick = { linkPronto = null }) { Text("Fechar") }
      },
    )
  }

  if (confirmandoSaida) {
    AlertDialog(
      onDismissRequest = { confirmandoSaida = false },
      title = { Text("Sair da conta?") },
      text = {
        Text(
          "Seus arquivos continuam no Telegram, mas voce vai ter que entrar de " +
            "novo com o numero e o codigo para ver o disco."
        )
      },
      confirmButton = {
        TextButton(onClick = { confirmandoSaida = false; Td.sair() }) { Text("Sair") }
      },
      dismissButton = {
        TextButton(onClick = { confirmandoSaida = false }) { Text("Ficar") }
      },
    )
  }

  movendo?.let { alvo ->
    val destinos = remember(alvo.id) {
      listOf("") + disco.indice.todasPastas().map { it.caminho }
    }.filter { it != alvo.caminho }

    AlertDialog(
      onDismissRequest = { movendo = null },
      title = { Text("Mover ${alvo.nome}") },
      text = {
        if (destinos.isEmpty()) {
          Text("Nao ha outra pasta para onde mover. Crie uma primeiro.")
        } else {
          LazyColumn(Modifier.heightIn(max = 320.dp)) {
            items(destinos, key = { it }) { destino ->
              ListItem(
                headlineContent = {
                  Text(if (destino.isEmpty()) "CloudBox (raiz)" else destino)
                },
                leadingContent = {
                  Icon(
                    if (destino.isEmpty()) Icons.Filled.Home else Icons.Filled.Folder,
                    null,
                  )
                },
                modifier = Modifier.clickable {
                  movendo = null
                  escopo.launch {
                    try {
                      withContext(Dispatchers.IO) { disco.mover(alvo.id, destino) }
                      recarregar()
                      val onde = if (destino.isEmpty()) "a raiz" else destino
                      avisos.showSnackbar("${alvo.nome} foi para $onde")
                    } catch (e: Throwable) {
                      avisos.showSnackbar(e.message ?: "nao consegui mover")
                    }
                  }
                },
              )
              HorizontalDivider()
            }
          }
        }
      },
      confirmButton = { TextButton(onClick = { movendo = null }) { Text("Deixa") } },
    )
  }

  // Ver um arquivo toma a tela inteira.
  vendo?.let { alvo ->
    BackHandler { vendo = null }
    Visor(alvo, mandar = { mandarPara(alvo) }) { vendo = null }
    return
  }

  BackHandler(enabled = selecionados.isNotEmpty()) { selecionados = emptySet() }

  BackHandler(enabled = aba != Aba.INICIO && caminho.isEmpty()) { aba = Aba.INICIO }

  BackHandler(enabled = caminho.isNotEmpty()) {
    caminho = if ('/' in caminho) caminho.substringBeforeLast('/') else ""
  }

  if (criandoPasta) {
    var nome by remember { mutableStateOf("") }
    AlertDialog(
      onDismissRequest = { criandoPasta = false },
      title = { Text("Nova pasta") },
      text = {
        OutlinedTextField(
          value = nome,
          onValueChange = { nome = it.replace("/", "") },
          label = { Text("Nome da pasta") },
          singleLine = true,
        )
      },
      confirmButton = {
        TextButton(
          enabled = nome.isNotBlank(),
          onClick = {
            val novo = if (caminho.isEmpty()) nome.trim() else "$caminho/${nome.trim()}"
            disco.indice.criarPasta(novo)
            criandoPasta = false
            recarregar()
          },
        ) { Text("Criar") }
      },
      dismissButton = { TextButton(onClick = { criandoPasta = false }) { Text("Deixa") } },
    )
  }

  apagandoPasta?.let { alvo ->
    val dentro = disco.indice.arquivosAbaixo(alvo.caminho).size
    AlertDialog(
      onDismissRequest = { apagandoPasta = null },
      title = { Text("Apagar ${alvo.nome}?") },
      text = {
        Text(
          if (dentro == 0) "A pasta esta vazia."
          else "Vai apagar $dentro arquivo(s) de dentro dela, tambem no Telegram. Nao tem volta."
        )
      },
      confirmButton = {
        TextButton(onClick = {
          val p = alvo
          apagandoPasta = null
          escopo.launch {
            try {
              withContext(Dispatchers.IO) { disco.apagarPasta(p.caminho) }
              recarregar()
              avisos.showSnackbar("${p.nome} foi apagada")
            } catch (e: Throwable) {
              avisos.showSnackbar(e.message ?: "nao apagou")
            }
          }
        }) { Text("Apagar") }
      },
      dismissButton = { TextButton(onClick = { apagandoPasta = null }) { Text("Deixa") } },
    )
  }

  Scaffold(
    snackbarHost = { SnackbarHost(avisos) },
    topBar = {
      if (selecionados.isNotEmpty()) {
        val daTela =
          if (aba == Aba.FOTOS) todos.filter { it.tipo == Tipo.VIDEO || it.tipo == Tipo.IMAGEM }
          else arquivos
        TopAppBar(
          title = { Text("${selecionados.size} selecionado(s)") },
          navigationIcon = {
            IconButton(onClick = { selecionados = emptySet() }) {
              Icon(Icons.Filled.Close, "Sair da selecao")
            }
          },
          actions = {
            IconButton(onClick = { selecionados = daTela.map { it.id }.toSet() }) {
              Icon(Icons.Filled.SelectAll, "Selecionar tudo")
            }
            IconButton(onClick = { apagandoVarios = true }) {
              Icon(Icons.Filled.DeleteOutline, "Apagar")
            }
          },
        )
      } else {
      TopAppBar(
        title = {
          Text(
            when {
              aba == Aba.ARQUIVOS && caminho.isNotEmpty() -> caminho.substringAfterLast('/')
              aba == Aba.ARQUIVOS -> "Meus arquivos"
              aba == Aba.FOTOS -> "Fotos e videos"
              aba == Aba.COMPARTILHADOS -> "Com link"
              aba == Aba.PERFIL -> "Perfil"
              else -> "CloudBox"
            },
            maxLines = 1,
          )
        },
        navigationIcon = {
          if (aba == Aba.ARQUIVOS && caminho.isNotEmpty()) {
            IconButton(onClick = {
              caminho = if ('/' in caminho) caminho.substringBeforeLast('/') else ""
            }) { Icon(Icons.Filled.ArrowBack, "Voltar") }
          }
        },
        actions = {
          if (aba == Aba.ARQUIVOS) {
            IconButton(onClick = { criandoPasta = true }) {
              Icon(Icons.Filled.CreateNewFolder, "Nova pasta")
            }
          }
          if (sincronizando) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(12.dp))
          }
        },
      )
      }
    },
    bottomBar = {
      NavigationBar {
        NavigationBarItem(
          selected = aba == Aba.INICIO,
          onClick = { aba = Aba.INICIO },
          icon = { Icon(Icons.Filled.Home, null) },
          label = { Text("Inicio") },
        )
        NavigationBarItem(
          selected = aba == Aba.ARQUIVOS,
          onClick = { aba = Aba.ARQUIVOS },
          icon = { Icon(Icons.Filled.Folder, null) },
          label = { Text("Arquivos") },
        )
        NavigationBarItem(
          selected = false,
          onClick = { escolher.launch(arrayOf("*/*")) },
          icon = {
            Box(
              Modifier.size(42.dp).clip(androidx.compose.foundation.shape.CircleShape)
                .background(MaterialTheme.colorScheme.primary),
              contentAlignment = Alignment.Center,
            ) {
              Icon(
                Icons.Filled.Add, "Guardar arquivo", Modifier.size(26.dp),
                tint = androidx.compose.ui.graphics.Color.White,
              )
            }
          },
        )
        NavigationBarItem(
          selected = aba == Aba.COMPARTILHADOS,
          onClick = { aba = Aba.COMPARTILHADOS },
          icon = { Icon(Icons.Filled.Share, null) },
          label = { Text("Links") },
        )
        NavigationBarItem(
          selected = aba == Aba.PERFIL,
          onClick = { aba = Aba.PERFIL },
          icon = { Icon(Icons.Filled.Person, null) },
          label = { Text("Perfil") },
        )
      }
    },
  ) { pad ->
    Column(Modifier.padding(pad).fillMaxSize()) {

      if (sincronizando) LinearProgressIndicator(Modifier.fillMaxWidth())

      if (linha != Linha.BOA) {
        val recado = when (linha) {
          Linha.SEM_INTERNET -> "Sem internet - voce ve o que esta no aparelho"
          Linha.CONECTANDO -> "Conectando ao Telegram..."
          Linha.ATUALIZANDO -> "Atualizando..."
          Linha.BOA -> ""
        }
        Surface(
          color = if (linha == Linha.SEM_INTERNET) MaterialTheme.colorScheme.errorContainer
          else MaterialTheme.colorScheme.secondaryContainer,
          modifier = Modifier.fillMaxWidth(),
        ) {
          Row(
            Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Icon(
              if (linha == Linha.SEM_INTERNET) Icons.Filled.CloudOff else Icons.Filled.CloudSync,
              null,
              Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(recado, style = MaterialTheme.typography.bodySmall)
          }
        }
      }

      andando?.let { a ->
        Card(Modifier.padding(12.dp).fillMaxWidth()) {
          Column(Modifier.padding(12.dp)) {
            Text(
              (if (a.tarefa.tipo == Fila.Tipo.SUBIR) "Enviando " else "Baixando ") + a.tarefa.nome,
              style = MaterialTheme.typography.titleSmall,
            )
            Spacer(Modifier.height(6.dp))
            LinearProgressIndicator(progress = { a.fracao }, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(6.dp))
            val extra = if (a.partes > 1) " - parte ${a.parte}/${a.partes}" else ""
            Text(
              "${Tamanho.humano(a.feito)} de ${Tamanho.humano(a.total)}$extra",
              style = MaterialTheme.typography.bodySmall,
            )
          }
        }
      }

      if (esperando.isNotEmpty()) {
        Text(
          "na fila: ${esperando.size}",
          Modifier.padding(horizontal = 16.dp),
          style = MaterialTheme.typography.bodySmall,
        )
      }

      when (aba) {
        Aba.INICIO -> TelaInicio(
          disco = disco,
          todos = todos,
          busca = busca,
          mudarBusca = { busca = it; if (it.isNotBlank()) aba = Aba.ARQUIVOS },
          subir = { escolher.launch(arrayOf("*/*")) },
          irPara = { aba = it },
          abrir = { vendo = it },
        )

        Aba.FOTOS -> TelaFotos(
          disco = disco,
          todos = todos,
          selecionados = selecionados,
          abrir = { vendo = it },
          marcar = { alvo ->
            selecionados =
              if (alvo.id in selecionados) selecionados - alvo.id else selecionados + alvo.id
          },
        )

        Aba.COMPARTILHADOS -> TelaCompartilhados(
          disco = disco,
          todos = todos,
          copiar = { _, url ->
            area.setText(androidx.compose.ui.text.AnnotatedString(url))
            escopo.launch { avisos.showSnackbar("link copiado") }
          },
          tirar = { alvo ->
            escopo.launch {
              try {
                withContext(Dispatchers.IO) { disco.tirarLink(alvo.id) }
                recarregar()
                avisos.showSnackbar("link tirado do ar")
              } catch (e: Throwable) {
                avisos.showSnackbar(e.message ?: "nao consegui tirar")
              }
            }
          },
          abrir = { vendo = it },
        )

        Aba.PERFIL -> TelaPerfil(
          todos = todos,
          sincronizando = sincronizando,
          reler = {
            escopo.launch {
              sincronizando = true
              try {
                withContext(Dispatchers.IO) { disco.sincronizar() }
              } catch (e: Throwable) {
                avisos.showSnackbar(e.message ?: "falhou")
              }
              sincronizando = false
              recarregar()
            }
          },
          sair = { confirmandoSaida = true },
        )

        Aba.ARQUIVOS -> Column(Modifier.fillMaxSize()) {
          val procurando = busca.isNotBlank()
          val pastas = if (procurando) emptyList() else pastas
          val arquivos =
            if (procurando) todos.filter { it.nome.contains(busca, ignoreCase = true) }
            else arquivos

          if (procurando) {
            Row(
              Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Icon(Icons.Filled.Search, null, Modifier.size(18.dp))
              Spacer(Modifier.width(8.dp))
              Text("\"$busca\" - ${arquivos.size} achado(s)", Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall)
              TextButton(onClick = { busca = "" }) { Text("Limpar") }
            }
          } else if (caminho.isNotEmpty()) {
            Text(
              "CloudBox / $caminho",
              Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
              style = MaterialTheme.typography.bodySmall,
            )
          }

      if (arquivos.isEmpty() && pastas.isEmpty() && !sincronizando) {
        Column(
          Modifier.fillMaxSize().padding(32.dp),
          verticalArrangement = Arrangement.Center,
          horizontalAlignment = Alignment.CenterHorizontally,
        ) {
          Icon(Icons.Filled.CloudUpload, null, Modifier.size(56.dp))
          Spacer(Modifier.height(16.dp))
          Text(
            if (caminho.isEmpty()) "O disco esta vazio." else "Pasta vazia.",
            style = MaterialTheme.typography.titleMedium,
          )
          Spacer(Modifier.height(8.dp))
          Text(
            "Toque em Guardar aqui. O que entrar tambem aparece no gerenciador " +
              "de arquivos do celular, em CloudBox.",
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.bodyMedium,
          )
        }
      }

      LazyColumn(Modifier.fillMaxSize()) {

        items(pastas, key = { "p:" + it.caminho }) { p ->
          ListItem(
            headlineContent = { Text(p.nome) },
            supportingContent = {
              val n = disco.indice.arquivosAbaixo(p.caminho).size
              Text(if (n == 0) "vazia" else "$n arquivo(s)")
            },
            leadingContent = { Icon(Icons.Filled.Folder, null) },
            trailingContent = {
              IconButton(onClick = { apagandoPasta = p }) {
                Icon(Icons.Filled.DeleteOutline, "Apagar pasta")
              }
            },
            modifier = Modifier.clickable { caminho = p.caminho },
          )
          HorizontalDivider()
        }

        items(arquivos, key = { "a:" + it.id }) { a ->
          val inteiro = disco.indice.completo(a)
          ListItem(
            headlineContent = { Text(a.nome) },
            supportingContent = {
              val partes = if (a.partes > 1) " - ${a.partes} partes" else ""
              val falta = if (inteiro) "" else " - incompleto"
              val comLink = if (disco.indice.link(a.id) != null) " - com link" else ""
              val noAparelho = if (a.fixado) " - no aparelho" else ""
              Text(Tamanho.humano(a.tamanho) + partes + falta + comLink + noAparelho)
            },
            leadingContent = { Capa(disco, a) },
            trailingContent = {
              var menu by remember { mutableStateOf(false) }
              Row {
                IconButton(enabled = inteiro, onClick = { mandarPara(a) }) {
                  Icon(Icons.Filled.Share, "Compartilhar")
                }
                Box {
                  IconButton(onClick = { menu = true }) {
                    Icon(Icons.Filled.MoreVert, "Mais")
                  }
                  DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    val jaTemLink = disco.indice.link(a.id)
                    if (jaTemLink == null) {
                      DropdownMenuItem(
                        text = { Text("Criar link para navegador") },
                        leadingIcon = { Icon(Icons.Filled.Link, null) },
                        enabled = inteiro && a.partes == 1,
                        onClick = {
                          menu = false
                          gerarLink(a)
                        },
                      )
                    } else {
                      DropdownMenuItem(
                        text = { Text("Copiar o link") },
                        leadingIcon = { Icon(Icons.Filled.Link, null) },
                        onClick = { menu = false; linkPronto = a.nome to jaTemLink.second },
                      )
                      DropdownMenuItem(
                        text = { Text("Tirar o link") },
                        leadingIcon = { Icon(Icons.Filled.LinkOff, null) },
                        onClick = {
                          menu = false
                          escopo.launch {
                            try {
                              withContext(Dispatchers.IO) { disco.tirarLink(a.id) }
                              recarregar()
                              avisos.showSnackbar("o link de ${a.nome} parou de funcionar")
                            } catch (e: Throwable) {
                              avisos.showSnackbar(e.message ?: "nao consegui tirar")
                            }
                          }
                        },
                      )
                    }
                    if (a.fixado) {
                      DropdownMenuItem(
                        text = { Text("Tirar do aparelho") },
                        leadingIcon = { Icon(Icons.Filled.CloudOff, null) },
                        onClick = {
                          menu = false
                          disco.desfixar(a.id)
                          recarregar()
                          escopo.launch { avisos.showSnackbar("${a.nome} nao abre mais sem internet") }
                        },
                      )
                    } else {
                      DropdownMenuItem(
                        text = { Text("Deixar no aparelho") },
                        leadingIcon = { Icon(Icons.Filled.DownloadForOffline, null) },
                        enabled = inteiro,
                        onClick = {
                          menu = false
                          escopo.launch {
                            preparando = a.nome
                            quantoPreparado = 0f
                            try {
                              withContext(Dispatchers.IO) {
                                disco.fixar(a.id) { p ->
                                  quantoPreparado =
                                    if (p.total > 0) (p.feito.toFloat() / p.total).coerceIn(0f, 1f)
                                    else 0f
                                }
                              }
                              preparando = null
                              recarregar()
                              avisos.showSnackbar("${a.nome} abre sem internet agora")
                            } catch (e: Throwable) {
                              preparando = null
                              avisos.showSnackbar(e.message ?: "nao consegui guardar")
                            }
                          }
                        },
                      )
                    }
                    DropdownMenuItem(
                      text = { Text("Mover para outra pasta") },
                      leadingIcon = { Icon(Icons.Filled.DriveFileMove, null) },
                      onClick = { menu = false; movendo = a },
                    )
                    DropdownMenuItem(
                      text = { Text("Apagar") },
                      leadingIcon = { Icon(Icons.Filled.DeleteOutline, null) },
                      onClick = {
                        menu = false
                        escopo.launch {
                          try {
                            withContext(Dispatchers.IO) { disco.apagar(a.id) }
                            recarregar()
                            avisos.showSnackbar("${a.nome} saiu do disco")
                          } catch (e: Throwable) {
                            avisos.showSnackbar(e.message ?: "nao apagou")
                          }
                        }
                      },
                    )
                  }
                }
              }
            },
            modifier = Modifier.combinedClickable(
              enabled = inteiro,
              onClick = {
                if (selecionados.isEmpty()) vendo = a
                else selecionados =
                  if (a.id in selecionados) selecionados - a.id else selecionados + a.id
              },
              onLongClick = {
                selecionados =
                  if (a.id in selecionados) selecionados - a.id else selecionados + a.id
              },
            ),
            colors = ListItemDefaults.colors(
              containerColor =
                if (a.id in selecionados) MaterialTheme.colorScheme.surfaceContainerHigh
                else MaterialTheme.colorScheme.surface
            ),
          )
          HorizontalDivider()
        }
      }
        }
      }
    }
  }
}

private fun nomeCurto(uri: Uri): String =
  uri.lastPathSegment?.substringAfterLast('/')?.substringAfterLast(':') ?: "arquivo"

@Composable
private fun LocalContextCompat() = androidx.compose.ui.platform.LocalContext.current

/**
 * A previa do arquivo na lista: a miniatura que veio do Telegram, quando
 * existe. Enquanto ela nao chega, e quando nao ha nenhuma, fica o icone
 * do tipo do arquivo, como antes.
 */
@Composable
private fun Capa(disco: Disco, a: Guardado) {
  val lado = 44.dp
  val temPrevia = a.tipo == Tipo.VIDEO || a.tipo == Tipo.IMAGEM

  val capa by produceState<File?>(null, a.id, temPrevia) {
    value =
      if (!temPrevia) null
      else withContext(Dispatchers.IO) { runCatching { disco.capa(a.id) }.getOrNull() }
  }

  val pronta = capa
  if (pronta == null) {
    Icon(
      when (a.tipo) {
        Tipo.VIDEO -> Icons.Filled.PlayCircleOutline
        Tipo.IMAGEM -> Icons.Filled.Image
        Tipo.AUDIO -> Icons.Filled.MusicNote
        Tipo.OUTRO -> Icons.Filled.InsertDriveFile
      },
      null,
      Modifier.size(lado),
    )
    return
  }

  Box(Modifier.size(lado), contentAlignment = Alignment.Center) {
    AsyncImage(
      model = pronta,
      contentDescription = null,
      contentScale = ContentScale.Crop,
      modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(8.dp)),
    )
    if (a.tipo == Tipo.VIDEO) {
      Icon(
        Icons.Filled.PlayCircleOutline,
        null,
        Modifier.size(22.dp),
        tint = androidx.compose.ui.graphics.Color.White,
      )
    }
  }
}

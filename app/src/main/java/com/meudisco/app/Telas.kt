package com.meudisco.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.drinkless.tdlib.TdApi
import java.io.File
import java.util.Calendar

/** As cinco abas da barra de baixo. */
internal enum class Aba { INICIO, ARQUIVOS, FOTOS, COMPARTILHADOS, PERFIL }

// ---------- pecas usadas em mais de uma tela ----------

/** A cara do arquivo, do tamanho que a tela pedir. */
@Composable
internal fun Miniatura(disco: Disco, a: Guardado, modifier: Modifier = Modifier) {
  val temPrevia = a.tipo == Tipo.VIDEO || a.tipo == Tipo.IMAGEM
  val capa by produceState<File?>(null, a.id, temPrevia) {
    value =
      if (!temPrevia) null
      else withContext(Dispatchers.IO) { runCatching { disco.capa(a.id) }.getOrNull() }
  }

  Box(
    modifier.background(MaterialTheme.colorScheme.surfaceVariant),
    contentAlignment = Alignment.Center,
  ) {
    val pronta = capa
    if (pronta != null) {
      AsyncImage(
        model = pronta,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = Modifier.fillMaxSize(),
      )
    } else {
      Icon(
        iconeDe(a.tipo),
        null,
        Modifier.size(28.dp),
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    if (a.tipo == Tipo.VIDEO && pronta != null) {
      Icon(Icons.Filled.PlayCircleFilled, null, Modifier.size(30.dp), tint = Color.White)
    }
  }
}

internal fun iconeDe(t: Tipo) = when (t) {
  Tipo.VIDEO -> Icons.Filled.PlayCircleOutline
  Tipo.IMAGEM -> Icons.Filled.Image
  Tipo.AUDIO -> Icons.Filled.MusicNote
  Tipo.OUTRO -> Icons.Filled.InsertDriveFile
}

/** "Hoje", "Ontem" ou a data, para juntar as fotos por dia. */
internal fun diaDe(quando: Long): String {
  val c = Calendar.getInstance().apply { timeInMillis = quando }
  val hoje = Calendar.getInstance()
  val ontem = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -1) }
  fun mesmoDia(a: Calendar, b: Calendar) =
    a.get(Calendar.YEAR) == b.get(Calendar.YEAR) &&
      a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)
  return when {
    mesmoDia(c, hoje) -> "Hoje"
    mesmoDia(c, ontem) -> "Ontem"
    else -> "%02d/%02d/%d".format(
      c.get(Calendar.DAY_OF_MONTH), c.get(Calendar.MONTH) + 1, c.get(Calendar.YEAR)
    )
  }
}

@Composable
private fun Titulo(texto: String, acao: (() -> Unit)? = null, rotulo: String = "Ver todos") {
  Row(
    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(texto, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
    if (acao != null) {
      Row(
        Modifier.clickable(onClick = acao),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(rotulo, color = MaterialTheme.colorScheme.primary,
          style = MaterialTheme.typography.labelLarge)
        Icon(Icons.Filled.ChevronRight, null, Modifier.size(18.dp),
          tint = MaterialTheme.colorScheme.primary)
      }
    }
  }
}

// ---------- Inicio ----------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TelaInicio(
  disco: Disco,
  todos: List<Guardado>,
  busca: String,
  mudarBusca: (String) -> Unit,
  subir: () -> Unit,
  irPara: (Aba) -> Unit,
  abrir: (Guardado) -> Unit,
) {
  val guardado = todos.sumOf { it.tamanho }
  val fotos = todos.count { it.tipo == Tipo.IMAGEM }
  val videos = todos.count { it.tipo == Tipo.VIDEO }
  val comLink = remember(todos) { todos.count { disco.indice.link(it.id) != null } }

  Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {

    OutlinedTextField(
      value = busca,
      onValueChange = mudarBusca,
      modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
      placeholder = { Text("Pesquisar arquivos...") },
      leadingIcon = { Icon(Icons.Filled.Search, null) },
      trailingIcon = {
        if (busca.isNotEmpty()) {
          IconButton(onClick = { mudarBusca("") }) { Icon(Icons.Filled.Close, "Limpar") }
        }
      },
      singleLine = true,
      shape = RoundedCornerShape(26.dp),
    )

    // Quanto ja foi guardado. Nao ha barra de "quanto falta" porque nao ha
    // teto: o espaco e a sua conta do Telegram, que nao acaba.
    Card(
      Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
      shape = RoundedCornerShape(18.dp),
    ) {
      Row(
        Modifier.padding(16.dp).fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Box(Modifier.size(64.dp), contentAlignment = Alignment.Center) {
          CircularProgressIndicator(
            progress = { 1f },
            modifier = Modifier.fillMaxSize(),
            strokeWidth = 6.dp,
            trackColor = Color.Transparent,
          )
          Text(
            "${todos.size}",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
          )
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
          Text("Guardado", style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold)
          Text(
            "${Tamanho.humano(guardado)} em ${todos.size} arquivo(s)",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Text(
            "sem limite de espaco",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary,
          )
        }
      }
    }

    Button(
      onClick = subir,
      modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).height(54.dp),
      shape = RoundedCornerShape(16.dp),
    ) {
      Icon(Icons.Filled.CloudUpload, null)
      Spacer(Modifier.width(10.dp))
      Text("Guardar arquivo", style = MaterialTheme.typography.titleMedium)
    }

    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
      Atalho(Icons.Filled.Folder, "Meus\nArquivos", MaterialTheme.colorScheme.primary,
        Modifier.weight(1f)) { irPara(Aba.ARQUIVOS) }
      Spacer(Modifier.width(12.dp))
      Atalho(Icons.Filled.PlayCircleFilled, "Videos\n$videos", Roxo,
        Modifier.weight(1f)) { irPara(Aba.FOTOS) }
    }
    Spacer(Modifier.height(12.dp))
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
      Atalho(Icons.Filled.Image, "Fotos\n$fotos", Verde,
        Modifier.weight(1f)) { irPara(Aba.FOTOS) }
      Spacer(Modifier.width(12.dp))
      Atalho(Icons.Filled.Share, "Com link\n$comLink", Laranja,
        Modifier.weight(1f)) { irPara(Aba.COMPARTILHADOS) }
    }

    Titulo("Guardados por ultimo", acao = { irPara(Aba.ARQUIVOS) })

    val recentes = todos.take(12)
    if (recentes.isEmpty()) {
      Text(
        "Nada guardado ainda. Toque em Guardar arquivo.",
        Modifier.fillMaxWidth().padding(24.dp),
        textAlign = TextAlign.Center,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    } else {
      LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        items(recentes, key = { it.id }) { a ->
          Column(Modifier.width(132.dp).clickable { abrir(a) }) {
            Miniatura(
              disco, a,
              Modifier.fillMaxWidth().height(94.dp).clip(RoundedCornerShape(12.dp)),
            )
            Spacer(Modifier.height(6.dp))
            Text(a.nome, maxLines = 1, overflow = TextOverflow.Ellipsis,
              style = MaterialTheme.typography.bodyMedium)
            Text(Tamanho.humano(a.tamanho), style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant)
          }
        }
      }
    }
    Spacer(Modifier.height(24.dp))
  }
}

@Composable
private fun Atalho(
  icone: androidx.compose.ui.graphics.vector.ImageVector,
  texto: String,
  cor: Color,
  modifier: Modifier = Modifier,
  aperta: () -> Unit,
) {
  Card(modifier.height(78.dp).clickable(onClick = aperta), shape = RoundedCornerShape(16.dp)) {
    Row(
      Modifier.fillMaxSize().padding(12.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Box(
        Modifier.size(42.dp).clip(RoundedCornerShape(12.dp)).background(cor),
        contentAlignment = Alignment.Center,
      ) { Icon(icone, null, Modifier.size(24.dp), tint = Color.White) }
      Spacer(Modifier.width(10.dp))
      Text(texto, style = MaterialTheme.typography.bodyMedium, lineHeight = 17.sp)
    }
  }
}

// ---------- Fotos ----------

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun TelaFotos(
  disco: Disco,
  todos: List<Guardado>,
  selecionados: Set<String>,
  abrir: (Guardado) -> Unit,
  marcar: (Guardado) -> Unit,
) {
  var filtro by remember { mutableStateOf(0) }
  val nomes = listOf("Tudo", "Fotos", "Videos")

  val midia = todos.filter {
    when (filtro) {
      1 -> it.tipo == Tipo.IMAGEM
      2 -> it.tipo == Tipo.VIDEO
      else -> it.tipo == Tipo.IMAGEM || it.tipo == Tipo.VIDEO
    }
  }
  val porDia = remember(midia) { midia.groupBy { diaDe(it.criado) } }

  Column(Modifier.fillMaxSize()) {
    Row(
      Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      nomes.forEachIndexed { i, n ->
        FilterChip(selected = filtro == i, onClick = { filtro = i }, label = { Text(n) })
      }
    }

    if (midia.isEmpty()) {
      Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
      ) {
        Icon(Icons.Filled.PhotoLibrary, null, Modifier.size(56.dp),
          tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(12.dp))
        Text("Nenhuma foto ou video ainda.",
          color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
      return
    }

    LazyVerticalGrid(
      columns = GridCells.Fixed(3),
      contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
      horizontalArrangement = Arrangement.spacedBy(6.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      porDia.forEach { (dia, doDia) ->
        item(key = "d:$dia", span = { GridItemSpan(maxLineSpan) }) {
          Text(
            dia,
            Modifier.padding(top = 12.dp, bottom = 2.dp),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
          )
        }
        items(doDia, key = { it.id }) { a ->
          val marcado = a.id in selecionados
          Box(
            Modifier.aspectRatio(1f).clip(RoundedCornerShape(10.dp)).combinedClickable(
              onClick = { if (selecionados.isEmpty()) abrir(a) else marcar(a) },
              onLongClick = { marcar(a) },
            )
          ) {
            Miniatura(disco, a, Modifier.fillMaxSize())
            if (marcado) {
              Box(
                Modifier.fillMaxSize().background(Color(0x8829B6F6)),
                contentAlignment = Alignment.TopEnd,
              ) {
                Icon(
                  Icons.Filled.CheckCircle, null,
                  Modifier.padding(4.dp).size(22.dp), tint = Color.White,
                )
              }
            }
          }
        }
      }
    }
  }
}

// ---------- Compartilhados ----------

@Composable
internal fun TelaCompartilhados(
  disco: Disco,
  todos: List<Guardado>,
  copiar: (Guardado, String) -> Unit,
  tirar: (Guardado) -> Unit,
  abrir: (Guardado) -> Unit,
) {
  val comLink = remember(todos) {
    todos.mapNotNull { a -> disco.indice.link(a.id)?.let { (_, url) -> a to url } }
  }

  if (comLink.isEmpty()) {
    Column(
      Modifier.fillMaxSize().padding(32.dp),
      verticalArrangement = Arrangement.Center,
      horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      Icon(Icons.Filled.Share, null, Modifier.size(56.dp),
        tint = MaterialTheme.colorScheme.onSurfaceVariant)
      Spacer(Modifier.height(12.dp))
      Text("Nenhum link criado ainda.", style = MaterialTheme.typography.titleMedium)
      Spacer(Modifier.height(6.dp))
      Text(
        "Em Arquivos, abra o menu de um video ou foto e toque em Criar link.",
        textAlign = TextAlign.Center,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    return
  }

  LazyColumn(Modifier.fillMaxSize()) {
    item {
      Text(
        "Quem tiver o link ve o arquivo, sem precisar de Telegram.",
        Modifier.padding(16.dp),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    items(comLink, key = { it.first.id }) { (a, url) ->
      ListItem(
        headlineContent = { Text(a.nome, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = {
          Text(url, maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodySmall)
        },
        leadingContent = {
          Miniatura(disco, a, Modifier.size(44.dp).clip(RoundedCornerShape(8.dp)))
        },
        trailingContent = {
          Row {
            IconButton(onClick = { copiar(a, url) }) {
              Icon(Icons.Filled.ContentCopy, "Copiar link")
            }
            IconButton(onClick = { tirar(a) }) { Icon(Icons.Filled.LinkOff, "Tirar link") }
          }
        },
        modifier = Modifier.clickable { abrir(a) },
      )
      HorizontalDivider()
    }
  }
}

// ---------- Perfil ----------

@Composable
internal fun TelaPerfil(
  todos: List<Guardado>,
  sincronizando: Boolean,
  reler: () -> Unit,
  sair: () -> Unit,
) {
  val eu by produceState<TdApi.User?>(null) {
    value = runCatching { Td.pedir(TdApi.GetMe()) }.getOrNull()
  }
  val guardado = todos.sumOf { it.tamanho }

  Column(
    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Box(
      Modifier.size(84.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary),
      contentAlignment = Alignment.Center,
    ) { Icon(Icons.Filled.Person, null, Modifier.size(46.dp), tint = Color.White) }
    Spacer(Modifier.height(12.dp))
    Text(
      eu?.let { "${it.firstName} ${it.lastName}".trim() }?.ifBlank { "Minha conta" }
        ?: "Minha conta",
      style = MaterialTheme.typography.titleLarge,
      fontWeight = FontWeight.Bold,
    )
    eu?.phoneNumber?.takeIf { it.isNotBlank() }?.let {
      Text("+$it", color = MaterialTheme.colorScheme.onSurfaceVariant)
    }

    Spacer(Modifier.height(20.dp))
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
      Column(Modifier.padding(16.dp)) {
        Dado("Arquivos", "${todos.size}")
        Dado("Guardado", Tamanho.humano(guardado))
        Dado("Espaco", "sem limite")
        Dado("Onde fica", "na sua conta do Telegram")
      }
    }

    Spacer(Modifier.height(16.dp))
    OutlinedButton(
      onClick = reler,
      enabled = !sincronizando,
      modifier = Modifier.fillMaxWidth().height(50.dp),
      shape = RoundedCornerShape(14.dp),
    ) {
      Icon(Icons.Filled.Refresh, null)
      Spacer(Modifier.width(8.dp))
      Text(if (sincronizando) "Relendo..." else "Reler o disco")
    }
    Spacer(Modifier.height(10.dp))
    OutlinedButton(
      onClick = sair,
      modifier = Modifier.fillMaxWidth().height(50.dp),
      shape = RoundedCornerShape(14.dp),
      colors = ButtonDefaults.outlinedButtonColors(
        contentColor = MaterialTheme.colorScheme.error
      ),
    ) {
      Icon(Icons.Filled.Logout, null)
      Spacer(Modifier.width(8.dp))
      Text("Sair da conta")
    }
    Spacer(Modifier.height(24.dp))
  }
}

@Composable
private fun Dado(nome: String, valor: String) {
  Row(
    Modifier.fillMaxWidth().padding(vertical = 6.dp),
    horizontalArrangement = Arrangement.SpaceBetween,
  ) {
    Text(nome, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(valor, fontWeight = FontWeight.Medium)
  }
}

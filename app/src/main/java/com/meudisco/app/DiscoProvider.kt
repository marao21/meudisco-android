package com.meudisco.app

import android.database.Cursor
import android.database.MatrixCursor
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root
import android.provider.DocumentsProvider
import kotlinx.coroutines.runBlocking

/**
 * Faz o disco aparecer no gerenciador de arquivos do Android e em qualquer
 * tela de "escolher arquivo". E o que substitui a letra de unidade do Windows:
 * no Android um app comum nao monta volume, mas pode ser uma fonte de
 * documentos do sistema.
 *
 * As pastas do app viram pastas de verdade aqui. Por enquanto so para ler e
 * apagar: enviar se faz dentro do app.
 */
class DiscoProvider : DocumentsProvider() {

  private val disco get() = App.disco

  override fun onCreate(): Boolean = true

  override fun queryRoots(projection: Array<out String>?): Cursor {
    val c = MatrixCursor(projection ?: COLUNAS_RAIZ)
    if (Td.porta.value !is Porta.Dentro) return c
    c.newRow().apply {
      add(Root.COLUMN_ROOT_ID, RAIZ)
      add(Root.COLUMN_DOCUMENT_ID, RAIZ)
      add(Root.COLUMN_TITLE, "Meu Disco")
      val usado = disco.indice.lista().sumOf { it.tamanho }
      add(Root.COLUMN_SUMMARY, "Telegram - ${Tamanho.humano(usado)} guardados")
      add(Root.COLUMN_ICON, android.R.drawable.ic_menu_save)
      add(Root.COLUMN_FLAGS, Root.FLAG_SUPPORTS_SEARCH or Root.FLAG_SUPPORTS_IS_CHILD)
      // O Telegram nao da teto de espaco. O numero aqui e so para o
      // gerenciador de arquivos ter o que mostrar, como o TeleDisco do PC faz.
      add(Root.COLUMN_CAPACITY_BYTES, TETO)
      add(Root.COLUMN_AVAILABLE_BYTES, (TETO - usado).coerceAtLeast(0))
    }
    return c
  }

  override fun queryDocument(documentId: String, projection: Array<out String>?): Cursor {
    val c = MatrixCursor(projection ?: COLUNAS_DOC)
    when {
      documentId == RAIZ -> linhaPasta(c, RAIZ, "Meu Disco")
      documentId.startsWith(PASTA) -> {
        val caminho = documentId.removePrefix(PASTA)
        linhaPasta(c, documentId, caminho.substringAfterLast('/'))
      }
      else -> disco.indice.pegar(documentId)?.let { linha(c, it) }
    }
    return c
  }

  override fun queryChildDocuments(
    parentDocumentId: String,
    projection: Array<out String>?,
    sortOrder: String?,
  ): Cursor {
    val c = MatrixCursor(projection ?: COLUNAS_DOC)
    val caminho = caminhoDe(parentDocumentId) ?: return c
    for (p in disco.indice.pastasDe(caminho)) {
      linhaPasta(c, PASTA + p.caminho, p.nome)
    }
    for (a in disco.indice.arquivosDe(caminho)) {
      if (disco.indice.completo(a)) linha(c, a)
    }
    return c
  }

  override fun isChildDocument(parentDocumentId: String, documentId: String): Boolean {
    val pai = caminhoDe(parentDocumentId) ?: return false
    val filho = when {
      documentId.startsWith(PASTA) -> documentId.removePrefix(PASTA)
      else -> disco.indice.pegar(documentId)?.caminho ?: return false
    }
    return filho == pai || filho.startsWith(if (pai.isEmpty()) "" else "$pai/")
  }

  override fun querySearchDocuments(
    rootId: String,
    query: String,
    projection: Array<out String>?,
  ): Cursor {
    val c = MatrixCursor(projection ?: COLUNAS_DOC)
    val procura = query.lowercase()
    for (a in disco.indice.lista()) {
      if (a.nome.lowercase().contains(procura) && disco.indice.completo(a)) linha(c, a)
    }
    return c
  }

  override fun openDocument(
    documentId: String,
    mode: String,
    signal: CancellationSignal?,
  ): ParcelFileDescriptor {
    if (mode.contains('w')) throw UnsupportedOperationException("por aqui so da para ler")
    // Baixa e junta as partes; depois entrega o arquivo pronto.
    val pronto = runBlocking { disco.baixar(documentId) }
    return ParcelFileDescriptor.open(pronto, ParcelFileDescriptor.MODE_READ_ONLY)
  }

  override fun deleteDocument(documentId: String) {
    runBlocking {
      if (documentId.startsWith(PASTA)) disco.apagarPasta(documentId.removePrefix(PASTA))
      else disco.apagar(documentId)
    }
  }

  /** "" para a raiz, o caminho da pasta, ou null se o id nao e de pasta. */
  private fun caminhoDe(documentId: String): String? = when {
    documentId == RAIZ -> ""
    documentId.startsWith(PASTA) -> documentId.removePrefix(PASTA)
    else -> null
  }

  private fun linhaPasta(c: MatrixCursor, id: String, nome: String) {
    c.newRow().apply {
      add(Document.COLUMN_DOCUMENT_ID, id)
      add(Document.COLUMN_DISPLAY_NAME, nome)
      add(Document.COLUMN_MIME_TYPE, Document.MIME_TYPE_DIR)
      add(Document.COLUMN_SIZE, null)
      add(Document.COLUMN_FLAGS, if (id == RAIZ) 0 else Document.FLAG_SUPPORTS_DELETE)
    }
  }

  private fun linha(c: MatrixCursor, a: Guardado) {
    c.newRow().apply {
      add(Document.COLUMN_DOCUMENT_ID, a.id)
      add(Document.COLUMN_DISPLAY_NAME, a.nome)
      add(Document.COLUMN_MIME_TYPE, a.mime)
      add(Document.COLUMN_SIZE, a.tamanho)
      add(Document.COLUMN_LAST_MODIFIED, a.criado)
      add(Document.COLUMN_FLAGS, Document.FLAG_SUPPORTS_DELETE)
    }
  }

  companion object {
    const val RAIZ = "disco"
    private const val PASTA = "pasta:"

    /** 1 PB: o Telegram nao poe teto, entao este numero e so enfeite. */
    private const val TETO = 1_125_899_906_842_624L

    private val COLUNAS_RAIZ = arrayOf(
      Root.COLUMN_ROOT_ID, Root.COLUMN_DOCUMENT_ID, Root.COLUMN_TITLE,
      Root.COLUMN_SUMMARY, Root.COLUMN_ICON, Root.COLUMN_FLAGS,
      Root.COLUMN_CAPACITY_BYTES, Root.COLUMN_AVAILABLE_BYTES,
    )

    private val COLUNAS_DOC = arrayOf(
      Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
      Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED, Document.COLUMN_FLAGS,
    )
  }
}

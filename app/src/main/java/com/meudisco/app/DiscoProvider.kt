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
 * Por enquanto so para ler: enviar e apagar se faz dentro do app.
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
      add(Root.COLUMN_SUMMARY, "arquivos guardados no Telegram")
      add(Root.COLUMN_ICON, android.R.drawable.ic_menu_save)
      add(Root.COLUMN_FLAGS, Root.FLAG_SUPPORTS_SEARCH or Root.FLAG_LOCAL_ONLY)
    }
    return c
  }

  override fun queryDocument(documentId: String, projection: Array<out String>?): Cursor {
    val c = MatrixCursor(projection ?: COLUNAS_DOC)
    if (documentId == RAIZ) {
      c.newRow().apply {
        add(Document.COLUMN_DOCUMENT_ID, RAIZ)
        add(Document.COLUMN_DISPLAY_NAME, "Meu Disco")
        add(Document.COLUMN_MIME_TYPE, Document.MIME_TYPE_DIR)
        add(Document.COLUMN_FLAGS, 0)
        add(Document.COLUMN_SIZE, null)
      }
      return c
    }
    val a = disco.indice.pegar(documentId) ?: return c
    linha(c, a)
    return c
  }

  override fun queryChildDocuments(
    parentDocumentId: String,
    projection: Array<out String>?,
    sortOrder: String?,
  ): Cursor {
    val c = MatrixCursor(projection ?: COLUNAS_DOC)
    if (parentDocumentId != RAIZ) return c
    for (a in disco.indice.lista()) {
      if (disco.indice.completo(a)) linha(c, a)
    }
    return c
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
    runBlocking { disco.apagar(documentId) }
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

    private val COLUNAS_RAIZ = arrayOf(
      Root.COLUMN_ROOT_ID, Root.COLUMN_DOCUMENT_ID, Root.COLUMN_TITLE,
      Root.COLUMN_SUMMARY, Root.COLUMN_ICON, Root.COLUMN_FLAGS,
    )

    private val COLUNAS_DOC = arrayOf(
      Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
      Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED, Document.COLUMN_FLAGS,
    )
  }
}

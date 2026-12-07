package com.meudisco.app

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/** Um arquivo guardado, do ponto de vista de quem olha a lista. */
data class Guardado(
  val id: String,
  val nome: String,
  val tamanho: Long,
  val mime: String,
  val partes: Int,
  val criado: Long,
  /** Pasta onde ele mora: "" e a raiz, "fotos/2024" e uma pasta dentro de outra. */
  val caminho: String = "",
  /** Guardado de proposito no aparelho, para abrir sem internet. */
  val fixado: Boolean = false,
) {
  val tipo: Tipo get() = Tipo.de(mime, nome)
}

enum class Tipo { VIDEO, IMAGEM, AUDIO, OUTRO;

  companion object {
    fun de(mime: String, nome: String): Tipo {
      val m = mime.lowercase()
      val fim = nome.substringAfterLast('.', "").lowercase()
      return when {
        m.startsWith("video/") || fim in setOf("mp4", "mkv", "avi", "mov", "webm", "m4v", "3gp") -> VIDEO
        m.startsWith("image/") || fim in setOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "heic") -> IMAGEM
        m.startsWith("audio/") || fim in setOf("mp3", "m4a", "aac", "ogg", "opus", "wav", "flac") -> AUDIO
        else -> OUTRO
      }
    }
  }
}

/** Uma parte: um arquivo grande vira varias mensagens no Telegram. */
data class Parte(
  val arquivo: String,
  val indice: Int,
  val msgId: Long,
  val tamanho: Long,
)

/** Uma pasta. So existe para organizar; o Telegram nao sabe o que e pasta. */
data class Pasta(val caminho: String, val criado: Long) {
  val nome: String get() = caminho.substringAfterLast('/')
  val pai: String get() = if ('/' in caminho) caminho.substringBeforeLast('/') else ""
}

/**
 * O catalogo local. A verdade mora no Telegram (cada parte leva a ficha na
 * legenda, com o caminho da pasta dentro); isto aqui e so o atalho para nao
 * varrer o chat toda vez.
 */
class Indice(ctx: Context) : SQLiteOpenHelper(ctx, "meudisco.db", null, 4) {

  override fun onCreate(db: SQLiteDatabase) {
    db.execSQL(
      """
      CREATE TABLE arquivo(
        id TEXT PRIMARY KEY,
        nome TEXT NOT NULL,
        tamanho INTEGER NOT NULL,
        mime TEXT NOT NULL,
        partes INTEGER NOT NULL,
        criado INTEGER NOT NULL,
        caminho TEXT NOT NULL DEFAULT '',
        fixado INTEGER NOT NULL DEFAULT 0
      )
      """.trimIndent()
    )
    db.execSQL(
      """
      CREATE TABLE parte(
        arquivo TEXT NOT NULL,
        indice INTEGER NOT NULL,
        msg INTEGER NOT NULL,
        tamanho INTEGER NOT NULL,
        PRIMARY KEY(arquivo, indice)
      )
      """.trimIndent()
    )
    db.execSQL(
      """
      CREATE TABLE pasta(
        caminho TEXT PRIMARY KEY,
        criado INTEGER NOT NULL
      )
      """.trimIndent()
    )
    criarTabelaLink(db)
  }

  private fun criarTabelaLink(db: SQLiteDatabase) {
    db.execSQL(
      """
      CREATE TABLE IF NOT EXISTS link(
        arquivo TEXT PRIMARY KEY,
        msg INTEGER NOT NULL,
        url TEXT NOT NULL
      )
      """.trimIndent()
    )
  }

  override fun onUpgrade(db: SQLiteDatabase, antes: Int, agora: Int) {
    if (antes < 2) {
      // O catalogo e so atalho: refazer do zero e "Reler o disco" reconstroi.
      db.execSQL("DROP TABLE IF EXISTS arquivo")
      db.execSQL("DROP TABLE IF EXISTS parte")
      db.execSQL("DROP TABLE IF EXISTS pasta")
      onCreate(db)
      return
    }
    // Os links nao se reconstroem sozinhos: a tabela entra sem derrubar nada.
    if (antes < 3) criarTabelaLink(db)
    // "fixado" marca o que fica no aparelho para abrir sem internet.
    if (antes < 4) db.execSQL("ALTER TABLE arquivo ADD COLUMN fixado INTEGER NOT NULL DEFAULT 0")
  }

  // ---- arquivos ----

  fun guardar(a: Guardado) {
    writableDatabase.insertWithOnConflict(
      "arquivo", null,
      ContentValues().apply {
        put("id", a.id); put("nome", a.nome); put("tamanho", a.tamanho)
        put("mime", a.mime); put("partes", a.partes); put("criado", a.criado)
        put("caminho", a.caminho)
        put("fixado", if (a.fixado) 1 else 0)
      },
      SQLiteDatabase.CONFLICT_REPLACE,
    )
    if (a.caminho.isNotEmpty()) criarPasta(a.caminho)
  }

  fun guardarParte(p: Parte) {
    writableDatabase.insertWithOnConflict(
      "parte", null,
      ContentValues().apply {
        put("arquivo", p.arquivo); put("indice", p.indice)
        put("msg", p.msgId); put("tamanho", p.tamanho)
      },
      SQLiteDatabase.CONFLICT_REPLACE,
    )
  }

  private val colunas =
    "SELECT id,nome,tamanho,mime,partes,criado,caminho,fixado FROM arquivo"

  private fun ler(c: android.database.Cursor): Guardado = Guardado(
    c.getString(0), c.getString(1), c.getLong(2), c.getString(3),
    c.getInt(4), c.getLong(5), c.getString(6), c.getInt(7) == 1,
  )

  /** Os arquivos de uma pasta so, sem entrar nas de dentro. */
  fun arquivosDe(caminho: String): List<Guardado> {
    val fora = mutableListOf<Guardado>()
    readableDatabase.rawQuery("$colunas WHERE caminho=? ORDER BY criado DESC", arrayOf(caminho))
      .use { c -> while (c.moveToNext()) fora += ler(c) }
    return fora
  }

  fun lista(): List<Guardado> {
    val fora = mutableListOf<Guardado>()
    readableDatabase.rawQuery("$colunas ORDER BY criado DESC", null)
      .use { c -> while (c.moveToNext()) fora += ler(c) }
    return fora
  }

  fun pegar(id: String): Guardado? =
    readableDatabase.rawQuery("$colunas WHERE id=?", arrayOf(id)).use { c ->
      if (c.moveToNext()) ler(c) else null
    }

  /** Esta completo quando todas as partes prometidas chegaram. */
  fun completo(a: Guardado): Boolean = partes(a.id).size == a.partes

  fun partes(arquivo: String): List<Parte> {
    val fora = mutableListOf<Parte>()
    readableDatabase.rawQuery(
      "SELECT arquivo,indice,msg,tamanho FROM parte WHERE arquivo=? ORDER BY indice", arrayOf(arquivo)
    ).use { c ->
      while (c.moveToNext()) fora += Parte(c.getString(0), c.getInt(1), c.getLong(2), c.getLong(3))
    }
    return fora
  }

  fun apagar(arquivo: String) {
    writableDatabase.run {
      delete("parte", "arquivo=?", arrayOf(arquivo))
      delete("arquivo", "id=?", arrayOf(arquivo))
    }
  }

  // ---- pastas ----

  /** Grava a pasta e todas as de cima dela. */
  fun criarPasta(caminho: String) {
    if (caminho.isEmpty()) return
    val agora = System.currentTimeMillis()
    val partes = caminho.split('/')
    var acumulado = ""
    for (p in partes) {
      acumulado = if (acumulado.isEmpty()) p else "$acumulado/$p"
      writableDatabase.insertWithOnConflict(
        "pasta", null,
        ContentValues().apply { put("caminho", acumulado); put("criado", agora) },
        SQLiteDatabase.CONFLICT_IGNORE,
      )
    }
  }

  /** As pastas que ficam dentro de [pai], um nivel so. */
  fun pastasDe(pai: String): List<Pasta> {
    val todas = mutableListOf<Pasta>()
    readableDatabase.rawQuery("SELECT caminho,criado FROM pasta ORDER BY caminho", null).use { c ->
      while (c.moveToNext()) todas += Pasta(c.getString(0), c.getLong(1))
    }
    return todas.filter { it.pai == pai && it.caminho.isNotEmpty() }
  }

  /** Todas as pastas do disco, em ordem, para a tela de escolher destino. */
  fun todasPastas(): List<Pasta> {
    val fora = mutableListOf<Pasta>()
    readableDatabase.rawQuery("SELECT caminho,criado FROM pasta ORDER BY caminho", null).use { c ->
      while (c.moveToNext()) fora += Pasta(c.getString(0), c.getLong(1))
    }
    return fora
  }

  fun pastaExiste(caminho: String): Boolean =
    readableDatabase.rawQuery(
      "SELECT 1 FROM pasta WHERE caminho=?", arrayOf(caminho)
    ).use { it.moveToNext() }

  /** Tudo que esta dentro da pasta, inclusive nas de dentro dela. */
  fun arquivosAbaixo(caminho: String): List<Guardado> {
    val fora = mutableListOf<Guardado>()
    readableDatabase.rawQuery(
      "$colunas WHERE caminho=? OR caminho LIKE ?", arrayOf(caminho, "$caminho/%")
    ).use { c -> while (c.moveToNext()) fora += ler(c) }
    return fora
  }

  fun apagarPasta(caminho: String) {
    writableDatabase.delete("pasta", "caminho=? OR caminho LIKE ?", arrayOf(caminho, "$caminho/%"))
  }

  fun marcarFixado(id: String, fixado: Boolean) {
    writableDatabase.update(
      "arquivo", ContentValues().apply { put("fixado", if (fixado) 1 else 0) },
      "id=?", arrayOf(id),
    )
  }

  /** O que esta guardado no aparelho e abre sem internet. */
  fun fixados(): List<Guardado> {
    val fora = mutableListOf<Guardado>()
    readableDatabase.rawQuery("$colunas WHERE fixado=1", null)
      .use { c -> while (c.moveToNext()) fora += ler(c) }
    return fora
  }

  /** Muda a pasta de um arquivo. */
  fun mover(id: String, destino: String) {
    writableDatabase.update(
      "arquivo", ContentValues().apply { put("caminho", destino) }, "id=?", arrayOf(id)
    )
    if (destino.isNotEmpty()) criarPasta(destino)
  }

  // ---- links publicos ----

  fun guardarLink(arquivo: String, msgId: Long, url: String) {
    writableDatabase.insertWithOnConflict(
      "link", null,
      ContentValues().apply { put("arquivo", arquivo); put("msg", msgId); put("url", url) },
      SQLiteDatabase.CONFLICT_REPLACE,
    )
  }

  /** O link publico do arquivo, se ele tiver um. */
  fun link(arquivo: String): Pair<Long, String>? =
    readableDatabase.rawQuery(
      "SELECT msg,url FROM link WHERE arquivo=?", arrayOf(arquivo)
    ).use { c -> if (c.moveToNext()) c.getLong(0) to c.getString(1) else null }

  fun apagarLink(arquivo: String) {
    writableDatabase.delete("link", "arquivo=?", arrayOf(arquivo))
  }

  fun limpar() {
    writableDatabase.run {
      delete("parte", null, null)
      delete("arquivo", null, null)
      delete("pasta", null, null)
      // "link" fica: ele nao se reconstroi varrendo o chat.
    }
  }
}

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
)

/** Uma parte: um arquivo grande vira varias mensagens no Telegram. */
data class Parte(
  val arquivo: String,
  val indice: Int,
  val msgId: Long,
  val tamanho: Long,
)

/**
 * O catalogo local. A verdade mora no Telegram (cada parte leva a ficha na
 * legenda); isto aqui e so o atalho para nao varrer o chat toda vez.
 */
class Indice(ctx: Context) : SQLiteOpenHelper(ctx, "meudisco.db", null, 1) {

  override fun onCreate(db: SQLiteDatabase) {
    db.execSQL(
      """
      CREATE TABLE arquivo(
        id TEXT PRIMARY KEY,
        nome TEXT NOT NULL,
        tamanho INTEGER NOT NULL,
        mime TEXT NOT NULL,
        partes INTEGER NOT NULL,
        criado INTEGER NOT NULL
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
  }

  override fun onUpgrade(db: SQLiteDatabase, antes: Int, agora: Int) {
    // Versao 1: nada a migrar ainda.
  }

  fun guardar(a: Guardado) {
    writableDatabase.insertWithOnConflict(
      "arquivo", null,
      ContentValues().apply {
        put("id", a.id); put("nome", a.nome); put("tamanho", a.tamanho)
        put("mime", a.mime); put("partes", a.partes); put("criado", a.criado)
      },
      SQLiteDatabase.CONFLICT_REPLACE,
    )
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

  fun lista(): List<Guardado> {
    val fora = mutableListOf<Guardado>()
    readableDatabase.rawQuery(
      "SELECT id,nome,tamanho,mime,partes,criado FROM arquivo ORDER BY criado DESC", null
    ).use { c ->
      while (c.moveToNext()) {
        fora += Guardado(c.getString(0), c.getString(1), c.getLong(2), c.getString(3), c.getInt(4), c.getLong(5))
      }
    }
    return fora
  }

  fun pegar(id: String): Guardado? =
    readableDatabase.rawQuery(
      "SELECT id,nome,tamanho,mime,partes,criado FROM arquivo WHERE id=?", arrayOf(id)
    ).use { c ->
      if (c.moveToNext())
        Guardado(c.getString(0), c.getString(1), c.getLong(2), c.getString(3), c.getInt(4), c.getLong(5))
      else null
    }

  fun partes(arquivo: String): List<Parte> {
    val fora = mutableListOf<Parte>()
    readableDatabase.rawQuery(
      "SELECT arquivo,indice,msg,tamanho FROM parte WHERE arquivo=? ORDER BY indice", arrayOf(arquivo)
    ).use { c ->
      while (c.moveToNext()) fora += Parte(c.getString(0), c.getInt(1), c.getLong(2), c.getLong(3))
    }
    return fora
  }

  /** Esta completo quando todas as partes prometidas chegaram. */
  fun completo(a: Guardado): Boolean = partes(a.id).size == a.partes

  fun apagar(arquivo: String) {
    writableDatabase.run {
      delete("parte", "arquivo=?", arrayOf(arquivo))
      delete("arquivo", "id=?", arrayOf(arquivo))
    }
  }

  fun limpar() {
    writableDatabase.run {
      delete("parte", null, null)
      delete("arquivo", null, null)
    }
  }
}

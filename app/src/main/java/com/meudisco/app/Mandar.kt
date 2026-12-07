package com.meudisco.app

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File

/** Abre o Compartilhar do Android com o arquivo ja pronto. */
object Mandar {

  fun compartilhar(ctx: Context, f: File, mime: String, nome: String) {
    val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.arquivos", f)
    val envio = Intent(Intent.ACTION_SEND).apply {
      type = mime.ifBlank { "*/*" }
      putExtra(Intent.EXTRA_STREAM, uri)
      putExtra(Intent.EXTRA_TITLE, nome)
      addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    ctx.startActivity(
      Intent.createChooser(envio, "Enviar $nome").apply {
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
      }
    )
  }

  fun abrir(ctx: Context, f: File, mime: String) {
    val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.arquivos", f)
    ctx.startActivity(
      Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, mime.ifBlank { "*/*" })
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
      }
    )
  }
}

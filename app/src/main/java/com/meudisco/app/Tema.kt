package com.meudisco.app

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** Azul escuro, como o desenho: fundo quase preto puxando para o azul. */
private val Fundo = Color(0xFF060B1C)
private val Carta = Color(0xFF111B3A)
private val CartaAlta = Color(0xFF17234A)
private val Azul = Color(0xFF1E90FF)
private val AzulClaro = Color(0xFF4FC3FF)
private val Letra = Color(0xFFE8EEFF)
private val LetraFraca = Color(0xFF9AA7C7)

internal val Verde = Color(0xFF22C55E)
internal val Roxo = Color(0xFF8B5CF6)
internal val Laranja = Color(0xFFFF6B35)

private val cores = darkColorScheme(
  primary = Azul,
  onPrimary = Color.White,
  primaryContainer = Azul,
  onPrimaryContainer = Color.White,
  secondary = AzulClaro,
  onSecondary = Color(0xFF04203A),
  secondaryContainer = CartaAlta,
  onSecondaryContainer = Letra,
  tertiary = AzulClaro,
  background = Fundo,
  onBackground = Letra,
  surface = Fundo,
  onSurface = Letra,
  surfaceVariant = Carta,
  onSurfaceVariant = LetraFraca,
  surfaceContainer = Carta,
  surfaceContainerHigh = CartaAlta,
  surfaceContainerHighest = CartaAlta,
  surfaceContainerLow = Carta,
  surfaceContainerLowest = Fundo,
  outline = Color(0xFF2B3A63),
  outlineVariant = Color(0xFF1C2847),
  error = Color(0xFFFF5A5A),
  errorContainer = Color(0xFF3A1020),
  onErrorContainer = Color(0xFFFFC9C9),
)

@Composable
internal fun TemaMeuDisco(conteudo: @Composable () -> Unit) {
  MaterialTheme(colorScheme = cores, typography = Typography(), content = conteudo)
}

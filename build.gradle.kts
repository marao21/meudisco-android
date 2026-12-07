plugins {
  // O AGP 9 ja traz o Kotlin embutido: so o plugin do Compose entra aqui.
  alias(libs.plugins.android.application) apply false
  alias(libs.plugins.kotlin.compose) apply false
}

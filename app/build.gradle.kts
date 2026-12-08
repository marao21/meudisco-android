import java.util.Properties

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
}

// apiId/apiHash ficam em local.properties, fora do controle de versao.
val segredos = Properties().apply {
  val f = rootProject.file("local.properties")
  if (f.exists()) f.inputStream().use { load(it) }
}
val apiId = (segredos.getProperty("telegram.apiId") ?: "0").trim().ifEmpty { "0" }
val apiHash = (segredos.getProperty("telegram.apiHash") ?: "").trim()

android {
  namespace = "com.meudisco.app"
  compileSdk = 36

  defaultConfig {
    applicationId = "com.meudisco.app"
    minSdk = 24
    targetSdk = 36
    versionCode = 22
    versionName = "1.12"

    buildConfigField("int", "TG_API_ID", apiId)
    buildConfigField("String", "TG_API_HASH", "\"$apiHash\"")

    // O TDLib pesa ~20 MB por ABI. Celular e tablet sao ARM; os x86
    // ficam de fora para o APK nao dobrar de tamanho.
    ndk {
      abiFilters += listOf("arm64-v8a", "armeabi-v7a")
    }
  }

  buildTypes {
    release {
      isMinifyEnabled = false
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
    }
  }

  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
  }

  buildFeatures {
    compose = true
    buildConfig = true
  }

  packaging {
    resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    // O .so do TDLib nao pode ser comprimido duas vezes.
    jniLibs.useLegacyPackaging = false
  }
}

dependencies {
  implementation(libs.tdlib)
  implementation(libs.zxing.core)
  implementation(libs.androidx.media3.exoplayer)
  implementation(libs.androidx.media3.ui)
  implementation(libs.androidx.media3.datasource)
  implementation(libs.androidx.media3.transformer)
  implementation(libs.androidx.media3.effect)
  implementation(libs.coil.compose)

  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.activity.compose)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  implementation(libs.androidx.documentfile)

  implementation(platform(libs.androidx.compose.bom))
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.graphics)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.material.icons.extended)
  debugImplementation(libs.androidx.compose.ui.tooling)

  implementation(libs.kotlinx.coroutines.android)

  testImplementation(libs.junit)
}

import java.util.Properties

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.compose.compiler)
  alias(libs.plugins.kotlin.serialization)
}

val keystorePropsFile = rootProject.file("keystore.properties")
val keystoreProps = Properties().apply {
  if (keystorePropsFile.exists()) {
    keystorePropsFile.inputStream().use { load(it) }
  }
}

val ksFile = (keystoreProps.getProperty("storeFile") ?: System.getenv("WELOAD_KEYSTORE_PATH"))
  ?.takeIf { it.isNotBlank() }
  ?.let { rootProject.file(it) }
  ?.takeIf { it.exists() }
val ksPassword = keystoreProps.getProperty("storePassword") ?: System.getenv("WELOAD_KEYSTORE_PASSWORD")
val ksAlias = keystoreProps.getProperty("keyAlias") ?: System.getenv("WELOAD_KEY_ALIAS")
val ksKeyPassword = keystoreProps.getProperty("keyPassword") ?: System.getenv("WELOAD_KEY_PASSWORD")
val hasReleaseKeystore = ksFile != null && !ksPassword.isNullOrBlank() && !ksAlias.isNullOrBlank() && !ksKeyPassword.isNullOrBlank()

android {
  namespace = "com.weload.app"
  compileSdk = 37
  defaultConfig {
    applicationId = "com.weload.app"
    minSdk = 24
    targetSdk = 34
    versionCode = 10
    versionName = "1.6.6"
  }

  signingConfigs {
    if (hasReleaseKeystore) {
      create("release") {
        storeFile = ksFile
        storePassword = ksPassword
        keyAlias = ksAlias
        keyPassword = ksKeyPassword
        enableV1Signing = true
        enableV2Signing = true
        enableV3Signing = true
      }
    }
  }

  buildTypes {
    debug {
      if (hasReleaseKeystore) {
        signingConfig = signingConfigs.getByName("release")
      }
    }
    release {
      isMinifyEnabled = false
      signingConfig = if (hasReleaseKeystore) {
        signingConfigs.getByName("release")
      } else {
        signingConfigs.getByName("debug")
      }
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
    }
  }

  compileOptions {
    isCoreLibraryDesugaringEnabled = true
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }

  buildFeatures {
    compose = true
    aidl = false
    buildConfig = false
    shaders = false
  }

  packaging {
    resources {
      excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
    dex {
      useLegacyPackaging = true
    }
  }
}

kotlin {
  jvmToolchain(17)
}

dependencies {
  val composeBom = platform(libs.androidx.compose.bom)
  implementation(composeBom)
  androidTestImplementation(composeBom)

  coreLibraryDesugaring(libs.desugar.jdk.libs.nio)
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.activity.compose)

  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.viewmodel.compose)

  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.material.icons.core)
  implementation(libs.androidx.compose.material.icons.extended)
  debugImplementation(libs.androidx.compose.ui.tooling)

  implementation(libs.newpipe.extractor)
  implementation(libs.okhttp)

  implementation(libs.coil.compose)
  implementation(libs.coil.network.okhttp)

  implementation(libs.kotlinx.serialization.json)

  testImplementation(libs.junit)
}

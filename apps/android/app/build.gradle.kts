plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.compose.compiler)
  alias(libs.plugins.kotlin.serialization)
}

android {
  namespace = "dev.pidesk.app"
  compileSdk {
    version = release(37) {
      minorApiLevel = 1
    }
  }

  val pideskVersion = (findProperty("pideskVersion") as String?) ?: "0.1.0-beta.2"
  val pideskVersionCode = (findProperty("pideskVersionCode") as String?)?.toIntOrNull() ?: 2

  defaultConfig {
    applicationId = "dev.pidesk.app"
    minSdk = 26
    targetSdk = 37
    versionCode = pideskVersionCode
    versionName = pideskVersion
  }

  dependenciesInfo {
    includeInApk = false
    includeInBundle = false
  }

  flavorDimensions += "distribution"
  productFlavors {
    create("github") {
      dimension = "distribution"
      buildConfigField("Boolean", "ENABLE_UPDATE_CHECK", "true")
    }
    create("fdroid") {
      dimension = "distribution"
      buildConfigField("Boolean", "ENABLE_UPDATE_CHECK", "false")
    }
  }

  signingConfigs {
    val ksPath = System.getenv("ANDROID_KEYSTORE_PATH")
    if (!ksPath.isNullOrBlank() && file(ksPath).exists()) {
      create("release") {
        storeFile = file(ksPath)
        storePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD") ?: ""
        keyAlias = System.getenv("ANDROID_KEY_ALIAS") ?: ""
        keyPassword = System.getenv("ANDROID_KEY_PASSWORD") ?: ""
      }
    }
  }

  buildTypes {
    debug {
      applicationIdSuffix = ".debug"
      versionNameSuffix = "-dev"
      resValue("string", "app_name", "Pi-Desk Dev")
    }
    release {
      resValue("string", "app_name", "Pi-Desk")
      isMinifyEnabled = false
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      signingConfigs.findByName("release")?.let { signingConfig = it }
    }
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }
  buildFeatures {
    compose = true
    aidl = false
    buildConfig = true
    resValues = true
    shaders = false
  }

  val hasNativeFfi = file("src/main/java/uniffi/pidesk_ffi/pidesk_ffi.kt").exists()
  sourceSets {
    getByName("main") {
      kotlin.srcDir(if (hasNativeFfi) "src/ffi/kotlin" else "src/noffi/kotlin")
    }
  }

  packaging {
    resources {
      excludes += "/META-INF/{AL2.0,LGPL2.1}"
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

  // Core Android dependencies
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.activity.compose)

  // Arch Components
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.viewmodel.compose)

  // Compose
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.compose.material3)
  implementation("androidx.compose.material:material-icons-core")
  implementation("net.java.dev.jna:jna:5.18.1@aar")
  // Tooling
  debugImplementation(libs.androidx.compose.ui.tooling)
  // Instrumented tests
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  debugImplementation(libs.androidx.compose.ui.test.manifest)

  // Local tests: jUnit, coroutines, Android runner
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation("org.json:json:20250517")

  // Instrumented tests: jUnit rules and runners
  androidTestImplementation(libs.androidx.test.core)
  androidTestImplementation(libs.androidx.test.ext.junit)
  androidTestImplementation(libs.androidx.test.runner)
  androidTestImplementation(libs.androidx.test.espresso.core)

  // Navigation
  implementation(libs.androidx.navigation3.ui)
  implementation(libs.androidx.navigation3.runtime)
  implementation(libs.androidx.lifecycle.viewmodel.navigation3)
}

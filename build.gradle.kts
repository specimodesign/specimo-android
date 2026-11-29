// Specimo shipped parity helper for Compose tests (DSGN-216). Published through JitPack:
//   repositories { maven("https://jitpack.io") }
//   testImplementation("com.github.specimodesign:specimo-android:0.1.0")
plugins {
  id("com.android.library") version "8.11.0"
  id("org.jetbrains.kotlin.android") version "2.1.20"
  id("org.jetbrains.kotlin.plugin.compose") version "2.1.20"
  `maven-publish`
}

group = "com.github.specimodesign"
version = System.getenv("VERSION") ?: "0.1.0"

android {
  namespace = "design.specimo.snapshot"
  compileSdk = 36
  defaultConfig { minSdk = 24 }
  buildFeatures { compose = true }
  compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
  publishing { singleVariant("release") { withSourcesJar() } }
}
kotlin { jvmToolchain(17) }

dependencies {
  val bom = platform("androidx.compose:compose-bom:2025.10.00")
  implementation(bom)
  implementation("androidx.compose.ui:ui")
  implementation("androidx.compose.ui:ui-test-junit4")
  implementation("androidx.activity:activity-compose:1.10.1")
}

afterEvaluate {
  publishing {
    publications {
      create<MavenPublication>("release") {
        from(components["release"])
        artifactId = "specimo-android"
        pom {
          name.set("Specimo shipped parity for Android")
          description.set("Writes Specimo snapshots of Compose screens for `specimo check --native android`.")
          url.set("https://github.com/specimodesign/specimo-android")
          licenses { license { name.set("MIT"); url.set("https://opensource.org/licenses/MIT") } }
        }
      }
    }
  }
}

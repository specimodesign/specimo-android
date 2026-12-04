// Specimo capture helper for Compose and Android Views tests (shipped parity and import). Published through JitPack:
//   repositories { maven("https://jitpack.io") }
//   testImplementation("com.github.specimodesign:specimo-android:0.3.0")
plugins {
  id("com.android.library") version "8.11.0"
  id("org.jetbrains.kotlin.android") version "2.1.20"
  id("org.jetbrains.kotlin.plugin.compose") version "2.1.20"
  `maven-publish`
}

group = "com.github.specimodesign"
version = System.getenv("VERSION") ?: "0.3.0"

android {
  namespace = "design.specimo.snapshot"
  compileSdk = 36
  defaultConfig { minSdk = 24 }
  buildFeatures { compose = true }
  testOptions { unitTests { isIncludeAndroidResources = true } }
  compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
  publishing { singleVariant("release") { withSourcesJar() } }
}
kotlin { jvmToolchain(17) }

dependencies {
  val bom = platform("androidx.compose:compose-bom:2025.10.00")
  implementation(bom)
  implementation("androidx.compose.ui:ui")
  implementation("androidx.compose.ui:ui-test-junit4")
  implementation("androidx.compose.ui:ui-tooling-data")
  implementation("androidx.compose.foundation:foundation")
  implementation("androidx.activity:activity-compose:1.10.1")
  testImplementation(bom)
  testImplementation("junit:junit:4.13.2")
  testImplementation("org.robolectric:robolectric:4.15.1")
  testImplementation("androidx.compose.material3:material3")
  debugImplementation("androidx.compose.ui:ui-test-manifest")
}

afterEvaluate {
  publishing {
    publications {
      create<MavenPublication>("release") {
        from(components["release"])
        artifactId = "specimo-android"
        pom {
          name.set("Specimo shipped parity for Android")
          description.set("Writes Specimo snapshots of Compose and Android Views screens for `specimo check --native android` and `specimo import screens --native android`.")
          url.set("https://github.com/specimodesign/specimo-android")
          licenses { license { name.set("MIT"); url.set("https://opensource.org/licenses/MIT") } }
        }
      }
    }
  }
}

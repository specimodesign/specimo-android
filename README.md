# Specimo shipped parity for Android (Jetpack Compose)

## Install

```kotlin
// settings.gradle.kts
dependencyResolutionManagement { repositories { google(); mavenCentral(); maven("https://jitpack.io") } }
// your module's build.gradle.kts
testImplementation("com.github.specimodesign:specimo-android:0.2.0")
```

Docs: https://specimo.design/docs/shipped-parity

Compares the screens your Compose code renders with the approved designs in Specimo, in a JVM test (Robolectric), with
no emulator. `SpecimoSnapshot.capture(rule, screen)` reads the semantics tree (testTag, role, text, bounds in dp) and a
1× image, and writes a snapshot.

```kotlin
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w402dp-h778dp-xxhdpi", sdk = [35])
class ParityTest {
  @get:Rule val rule = createComposeRule()
  @Test fun signIn() {
    rule.setContent { SignInScreen() }
    SpecimoSnapshot.capture(rule, screen = "sign-in")
  }
}
```

Test dependencies: `androidx.compose.ui:ui-test-junit4`, `ui-test-manifest`, `androidx.activity:activity-compose`,
`org.robolectric:robolectric` (4.15+), and in `android.testOptions.unitTests`:
`isIncludeAndroidResources = true` and `all { it.systemProperty("specimo.snapshots", "<dir>") }`.

```bash
./gradlew testDebugUnitTest
npx @specimo/check --native android --snapshots <dir>
```

Give important composables `Modifier.testTag("<id>")`: Specimo's Compose export already does, with the design's ids.

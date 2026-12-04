# Specimo for Android (Jetpack Compose and Views)

Captures the screens your Android code renders, in a JVM test (Robolectric) with no emulator, for two things:

- **Shipped parity:** `specimo check --native android` compares them with the approved designs in Specimo.
- **Import:** `specimo import screens --native android` brings an existing app's screens into Specimo, with the
  layout, colours and type your code set.

`SpecimoSnapshot.capture` writes a snapshot: the screen's elements (id, role, text, bounds in dp), a 1× image and the
screen's measured tree.

## Install

From JitPack, in `settings.gradle.kts` add `maven("https://jitpack.io")` to `dependencyResolutionManagement.repositories`,
then in the app module:

```kotlin
testImplementation("com.github.specimodesign:specimo-android:0.3.0")
```

```kotlin
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w402dp-h778dp-xxhdpi", sdk = [35])
class ParityTest {
  @get:Rule val rule = createComposeRule()
  @Test fun signIn() {
    SpecimoSnapshot.setContent(rule) { SignInScreen() }
    SpecimoSnapshot.capture(rule, screen = "sign-in")
  }
}
```

`SpecimoSnapshot.setContent` is `rule.setContent` plus what the helper needs to read the screen as your code declares
it: every row, column and box with its arrangement, alignment and padding, sizes, backgrounds, borders, corner shapes,
text styles and the names of your composables. Imports then use those values in place of ones estimated from frames.
Tests that keep `rule.setContent` still work: the snapshot is the same as before, and imports estimate from frames.

## Android Views

```kotlin
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w402dp-h778dp-xxhdpi", sdk = [35])
class ViewsParityTest {
  @Test fun signIn() {
    val activity = Robolectric.buildActivity(SignInActivity::class.java).setup().get()
    shadowOf(Looper.getMainLooper()).idle()
    SpecimoSnapshot.capture(activity, screen = "sign-in")
  }
}
```

The screen is the activity's content view. Elements are the views with a role (text, button, text field, checkbox,
switch, image with a description) or an id. A view's id is its `tag` when that is a string, else the name of its
resource id (`@+id/login_submit` → `login_submit`).

The measured tree reads `LinearLayout` and `FrameLayout` settings, padding, margins and weights, colour and shape
drawables (also behind ripples, state lists and insets), `CardView` and Material shapes, text styles, and your own
view classes by name.

## What is measured and what is estimated

- Layouts the helper can't read (`ConstraintLayout`, `RelativeLayout`, custom layouts, lazy lists) get their direction
  and gap from where their children are, and are marked as estimated. When more than half of a screen's containers are
  like that, the snapshot has no measured tree and the test prints one line saying so.
- Not read: Compose content an activity sets itself, Compose inside views and views inside Compose, gradients, bitmap
  backgrounds, elevation, rotation and scale, the outline a Compose text field draws, and the parameters of a
  composable. What the helper sees and can't carry over is counted by name in the snapshot.
- A border is drawn over the padding on Android and takes no space; the tree takes the border's width off the padding
  so the imported box has the same size.
- Pass `tree = false` to `capture` to leave the measured tree out.
- Reading rows, columns and boxes in Compose uses reflection on Compose's own layout classes (tested with the Compose
  BOM 2025.10.00). With a version it does not recognise, those layouts are estimated as above; nothing fails.

Test dependencies: `androidx.compose.ui:ui-test-junit4`, `ui-test-manifest`, `androidx.activity:activity-compose`,
`org.robolectric:robolectric` (4.15+), and in `android.testOptions.unitTests`:
`isIncludeAndroidResources = true` and `all { it.systemProperty("specimo.snapshots", rootProject.file("specimo-snapshots").path) }`.

```bash
./gradlew testDebugUnitTest
npx @specimo/check --native android --snapshots specimo-snapshots
```

Give important composables `Modifier.testTag("<id>")`: Specimo's Compose export already does, with the design's ids.
## Tell Specimo which component this is

When a composable is one of your design-system components, say so in its test tag. Imports then place a real
component instance (with its variant) and not loose markup, and shipped-parity checks know which component to compare
with.

```kotlin
PrimaryButton(text = "Pay", modifier = Modifier.testTag("submit@button:primary"))
```

The tag is `id@component:variant`; the variant and the id are optional (`"@button"`). Keys are the component and
variant keys in Specimo: lowercase letters, digits and dashes. There is no helper function for this on Android: this
library is a test dependency, and a tag in your app code must not depend on it. Changing a tag can break your own UI
tests that look the node up by it, so keep the part before `@` as the id they use, or use the file below.

On Android Views, write the same grammar in the view's `tag` (`button.tag = "submit@button:primary"`).

Composables and view classes can also be matched by name, with no change to the app: list them under `"types"` in
`specimo.components.json` (`"types": { "PrimaryButton": "button" }`).

If you would rather not touch the app's ids, map the ids it already has in `specimo.components.json` at the root of
the repo. The CLI reads it on every import:

```json
{ "version": 1, "ids": { "login-submit": "button:primary", "*-card": "card" } }
```

An exact id wins over a pattern, and the longer pattern over the shorter. The same file can say where each component
lives in code (`"code"`), which `specimo import mappings` proposes for review. See
[Import](https://specimo.design/docs/import).


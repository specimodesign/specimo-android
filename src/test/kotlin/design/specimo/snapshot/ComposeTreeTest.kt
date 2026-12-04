package design.specimo.snapshot

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.tooling.CompositionData
import androidx.compose.ui.tooling.data.UiToolingDataApi
import androidx.compose.ui.tooling.data.asTree
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.PrintStream

/** Three children stacked 10 dp apart by a layout the reader has never heard of. */
@Composable
private fun Stack(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Layout(content, modifier) { measurables, constraints ->
        val placeables = measurables.map { it.measure(constraints.copy(minWidth = 0, minHeight = 0)) }
        val gap = 10.dp.roundToPx()
        layout(constraints.maxWidth, placeables.sumOf { it.height } + gap * (placeables.size - 1).coerceAtLeast(0)) {
            var y = 0
            for (p in placeables) { p.place(0, y); y += p.height + gap }
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w393dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ComposeTreeTest {
    @get:Rule val rule = createComposeRule()
    @get:Rule val tmp = TemporaryFolder()

    private fun tree(content: @Composable () -> Unit): JSONObject {
        SpecimoSnapshot.setContent(rule, content)
        rule.waitForIdle()
        val t = readComposeTree(SpecimoSnapshot.tablesOf(rule)!!, rule.onRoot(useUnmergedTree = true).fetchSemanticsNode(), null)
        assertNotNull(t)
        return t!!.toJson().also { j -> System.getProperty("specimo.dump")?.let { java.io.File(it).appendText(j.toString(2) + "\n---\n") } }
    }
    private fun JSONObject.child(vararg path: Int): JSONObject = path.fold(this) { n, i -> n.getJSONArray("children").getJSONObject(i) }
    private fun find(n: JSONObject, id: String): JSONObject? {
        if (n.optString("id") == id) return n
        val kids = n.optJSONArray("children") ?: return null
        for (i in 0 until kids.length()) find(kids.getJSONObject(i), id)?.let { return it }
        return null
    }
    private fun printed(block: () -> Unit): String {
        val old = System.out
        val buf = ByteArrayOutputStream()
        System.setOut(PrintStream(buf, true))
        try { block() } finally { System.setOut(old) }
        return buf.toString()
    }

    @Test fun theReferenceCardReadsAsTheFixture() {
        val t = tree { ComposeScreen() }
        assertEquals(canon(JSONObject(resource("fixtures-android-compose-tree.json"))), canon(withoutFrames(t)))
    }

    @Test fun captureWritesFormat2WithTheTreeAndTheSameElements() {
        SpecimoSnapshot.setContent(rule) { ComposeScreen() }
        val out = printed { SpecimoSnapshot.capture(rule, screen = "event", directory = tmp.root) }
        val snap = JSONObject(tmp.root.resolve("event.default.light.android.specimo.json").readText())
        assertEquals(2, snap.getInt("format"))
        assertEquals("view", snap.getJSONObject("tree").getString("type"))
        assertTrue(snap.getJSONObject("tree").getJSONArray("frame").length() == 4)
        assertFalse(out.contains("no measured tree"))
        assertEquals(canon(JSONArray(resource("compose-elements-0.2.1.json"))), canon(snap.getJSONArray("elements")))
    }

    @Test fun aTestThatKeepsRuleSetContentWritesTheSameFormat1SnapshotAsBefore() {
        rule.setContent { ComposeScreen() }
        val out = printed { SpecimoSnapshot.capture(rule, screen = "event", directory = tmp.root) }
        val snap = JSONObject(tmp.root.resolve("event.default.light.android.specimo.json").readText())
        assertEquals(1, snap.getInt("format"))
        assertFalse(snap.has("tree"))
        assertEquals(canon(JSONArray(resource("compose-elements-0.2.1.json"))), canon(snap.getJSONArray("elements")))
        assertTrue(out, out.contains("specimo: event: no measured tree (use SpecimoSnapshot.setContent); snapshot is estimated from frames"))
    }

    @OptIn(UiToolingDataApi::class)
    @Test fun callsMadeInsideTheFrameworkAreRecognisedByPackage() {
        // The composition records where a composable is called from. Surface is called by Material's own Button, so it
        // carries Material's package; Column and ComposeCard are called from this test's code and carry its package,
        // which is why names the app calls directly (Column, Text, Button) are on a list as well.
        SpecimoSnapshot.setContent(rule) { ComposeScreen() }
        rule.waitForIdle()
        val hashes = mutableMapOf<String, Int?>()
        fun walk(g: androidx.compose.ui.tooling.data.Group) { g.name?.let { if (it !in hashes) hashes[it] = g.location?.packageHash }; g.children.forEach(::walk) }
        SpecimoSnapshot.tablesOf(rule)!!.forEach { walk(it.asTree()) }
        assertEquals(packageHash("androidx.compose.material3"), hashes["Surface"])
        assertTrue(hashes["Surface"] in FRAMEWORK_PACKAGE_HASHES)
        assertFalse(hashes["ComposeCard"] in FRAMEWORK_PACKAGE_HASHES)
        assertEquals(hashes["ComposeCard"], hashes["Column"])
    }

    @Test fun captureCanBeToldNotToWriteATree() {
        SpecimoSnapshot.setContent(rule) { ComposeScreen() }
        val out = printed { SpecimoSnapshot.capture(rule, screen = "event", directory = tmp.root, tree = false) }
        val snap = JSONObject(tmp.root.resolve("event.default.light.android.specimo.json").readText())
        assertEquals(1, snap.getInt("format"))
        assertFalse(snap.has("tree"))
        assertTrue(out, out.contains("specimo: event: no measured tree (turned off); snapshot is estimated from frames"))
    }

    @Test fun paddingWithoutAnythingDrawnIsPadding() {
        val t = tree { Column { Text("a", Modifier.testTag("t").padding(8.dp)); Text("b") } }
        val text = find(t, "t")!!
        assertEquals("[8,8,8,8]", canon(text.getJSONObject("layout").getJSONArray("padding")))
        assertFalse(text.has("margin"))
    }

    @Test fun anUnknownLayoutIsEstimatedFromFramesAndSaysSo() {
        val t = tree { Column { Text("top"); Stack(Modifier.testTag("stack")) { Text("a"); Text("b"); Text("c") } } }
        val stack = find(t, "stack")!!
        assertEquals("column", stack.getJSONObject("layout").getString("direction"))
        assertEquals(10, stack.getJSONObject("layout").getInt("gap"))
        assertEquals("""["layout"]""", canon(stack.getJSONArray("inferred")))
        assertEquals(3, stack.getJSONArray("children").length())
    }

    @Test fun aScreenOfUnknownLayoutsFallsBackToFormat1() {
        SpecimoSnapshot.setContent(rule) { Stack { Stack { Text("a"); Text("b") }; Stack { Text("c"); Text("d") } } }
        val out = printed { SpecimoSnapshot.capture(rule, screen = "odd", directory = tmp.root) }
        val snap = JSONObject(tmp.root.resolve("odd.default.light.android.specimo.json").readText())
        assertEquals(1, snap.getInt("format"))
        assertFalse(snap.has("tree"))
        assertTrue(out, out.contains("specimo: odd: no measured tree (this Compose version's layouts could not be read); snapshot is estimated from frames"))
    }

    @Test fun overlappingChildrenOfABoxArePinned() {
        val t = tree {
            Box(Modifier.testTag("box").size(200.dp).background(Color.White)) {
                Box(Modifier.fillMaxSize().background(Color.Red))
                Box(Modifier.padding(start = 20.dp, top = 30.dp).size(40.dp).background(Color.Blue))
            }
        }
        val box = find(t, "box") ?: t
        val second = box.child(1)
        assertTrue(second.toString(), second.has("position"))
        assertEquals(30, second.getJSONObject("position").getInt("top"))
        assertEquals(20, second.getJSONObject("position").getInt("left"))
        assertFalse(box.has("inferred"))
    }

    @Test fun startPaddingLandsOnTheRightInRightToLeft() {
        val t = tree {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                Column(Modifier.testTag("c").fillMaxWidth().background(Color.White).padding(start = 24.dp)) { Text("a"); Text("b") }
            }
        }
        assertEquals("[0,24,0,0]", canon(find(t, "c")!!.getJSONObject("layout").getJSONArray("padding")))
    }

    @Test fun aGradientBackgroundIsCountedNotGuessed() {
        val t = tree { Column(Modifier.testTag("g").fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Red, Color.Blue)))) { Text("a"); Text("b") } }
        val g = find(t, "g")!!
        assertEquals(1, g.getJSONObject("untranslated").getInt("background brush"))
        assertFalse(g.optJSONObject("style")?.has("background") ?: false)
    }

    @Test fun aLazyListReportsOnlyWhatIsComposed() {
        val t = tree { LazyColumn(Modifier.testTag("list").fillMaxSize()) { items(200) { Text("Row $it", Modifier.height(40.dp)) } } }
        val list = find(t, "list") ?: t
        assertEquals("scroll", list.getString("type"))
        val n = list.getJSONArray("children").length()
        assertTrue("children: $n", n in 2..199)
        assertEquals("Row 0", list.child(0).getString("text"))
        assertEquals("Row 1", list.child(1).getString("text"))
    }

    @Test fun aSpacerKeepsItsHeight() {
        val t = tree { Column { Text("a"); Spacer(Modifier.height(16.dp)); Text("b") } }
        assertEquals(3, t.getJSONArray("children").length())
        assertEquals(16, t.child(1).getJSONObject("size").getInt("height"))
    }

    @Test fun aFrameworkButtonIsNotAComponentAndAWrappedOneIs() {
        val t = tree {
            Column {
                androidx.compose.material3.Button(onClick = {}, modifier = Modifier.testTag("plain")) { Text("Plain") }
                androidx.compose.material3.OutlinedTextField(value = "", onValueChange = {}, label = { Text("Email") }, modifier = Modifier.testTag("email"))
                PrimaryButton("Wrapped", Modifier.testTag("wrapped"))
            }
        }
        val plain = find(t, "plain")!!
        assertEquals("button", plain.getString("type"))
        assertFalse(plain.toString(), plain.has("component"))
        assertEquals("PrimaryButton", find(t, "wrapped")!!.getJSONObject("component").getString("name"))
        val email = find(t, "email")!!
        assertEquals("input", email.getString("type"))
        assertEquals("Email", email.getString("label"))
        assertFalse(email.has("children"))
        assertFalse(t.toString(), t.toString().contains("\"component\":{\"name\":\"Outlined"))
    }

    @Test fun aSmallButtonKeepsTheTouchTargetSpaceMaterialReserves() {
        // Material reserves 48 dp around a control that is drawn smaller; the space is real layout, the drawing is not bigger.
        val t = tree { Column { PrimaryButton("Go", Modifier.testTag("go")); Text("below") } }
        val go = find(t, "go")!!
        assertEquals(48.0, go.getJSONArray("frame").getDouble(3), 0.01)
        // drawn 44 high (12 + a 20 sp line + 12), so 2 above and 2 below
        assertEquals("[2,0,2,0]", canon(go.getJSONArray("margin")))
    }

    @Test fun frameworkNamesAreNotComponents() {
        assertTrue("Column" in FRAMEWORK_COMPOSABLES && "Text" in FRAMEWORK_COMPOSABLES && "Button" in FRAMEWORK_COMPOSABLES)
        assertFalse("PrimaryButton" in FRAMEWORK_COMPOSABLES)
    }
}

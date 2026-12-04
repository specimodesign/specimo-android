package design.specimo.snapshot

import android.graphics.Bitmap
import android.app.Activity
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.currentComposer
import androidx.compose.runtime.tooling.CompositionData
import androidx.compose.runtime.tooling.LocalInspectionTables
import androidx.compose.ui.platform.isDebugInspectorInfoEnabled
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.onRoot
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Collections
import java.util.WeakHashMap

/**
 * Writes a Specimo snapshot of a Compose screen for `specimo check --native android` (DSGN-216, ADR-025).
 *
 * In a JVM test with Robolectric (no emulator):
 *
 *     @RunWith(AndroidJUnit4::class)
 *     @GraphicsMode(GraphicsMode.Mode.NATIVE)
 *     @Config(qualifiers = "w411dp-h891dp")
 *     class ParityTest {
 *       @get:Rule val rule = createComposeRule()
 *       @Test fun signIn() {
 *         rule.setContent { SignInScreen() }
 *         SpecimoSnapshot.capture(rule, screen = "sign-in")
 *       }
 *     }
 *
 * Set the content with `SpecimoSnapshot.setContent(rule) { SignInScreen() }` and the snapshot also carries the screen's
 * measured tree (format 2): the layout, colours and type the code set, which `specimo import` uses in place of values
 * estimated from frames. With `rule.setContent` the snapshot is format 1, as before.
 *
 * Elements come from the semantics tree: give important composables `Modifier.testTag("<id>")` (Specimo's Compose export
 * does, with the design's ids). Snapshots go to the `specimo.snapshots` system property or `SPECIMO_SNAPSHOTS_DIR`,
 * else `build/specimo-snapshots`.
 */
object SpecimoSnapshot {
    private val inspected = Collections.synchronizedMap(WeakHashMap<ComposeContentTestRule, MutableSet<CompositionData>>())

    internal fun tablesOf(rule: ComposeContentTestRule): Set<CompositionData>? = inspected[rule]

    /**
     * Sets the rule's content so that `capture` can read the screen's measured tree: every layout with its padding,
     * arrangement, colours and type, and the names of your composables. Use it in place of `rule.setContent`.
     */
    @JvmStatic
    fun setContent(rule: ComposeContentTestRule, content: @Composable () -> Unit) {
        val tables: MutableSet<CompositionData> = Collections.newSetFromMap(WeakHashMap())
        inspected[rule] = tables
        // Modifiers record what they were given (background colour, sizes…) only while this is on.
        isDebugInspectorInfoEnabled = true
        rule.setContent {
            currentComposer.collectParameterInformation()
            tables.add(currentComposer.compositionData)
            CompositionLocalProvider(LocalInspectionTables provides tables) { content() }
        }
    }

    /** The measured tree, or the reason there is none. */
    private fun measuredTree(rule: ComposeContentTestRule, root: SemanticsNode, wanted: Boolean): Pair<TreeNode?, String?> {
        if (!wanted) return null to "turned off"
        val tables = inspected[rule] ?: return null to "use SpecimoSnapshot.setContent"
        val activity = (rule as? AndroidComposeTestRule<*, *>)?.activity as? ComponentActivity
        val tree = runCatching { rule.runOnIdle { readComposeTree(tables, root, activity) } }.getOrNull()
        return if (tree != null && unreadableShare(tree) <= 0.5) tree to null else null to "this Compose version's layouts could not be read"
    }

    @JvmStatic
    @JvmOverloads
    fun capture(rule: ComposeContentTestRule, screen: String, state: String = "default", dark: Boolean = false, directory: File? = null, locale: String? = null, tree: Boolean = true): File {
        // DSGN-285: `locale` records the language this test runs in (set it with Robolectric, e.g. @Config(qualifiers = "fr"));
        // the check compares with the design in the same locale.
        rule.waitForIdle()
        val root = rule.onRoot(useUnmergedTree = true).fetchSemanticsNode()
        val density = rule.density.density
        val elements = JSONArray()
        entry(root, density)?.let { elements.put(it) }
        for (e in readingOrder(root, density)) elements.put(e)

        val bounds = root.boundsInRoot
        val image = drawContent(rule) ?: rule.onRoot().captureToImage().asAndroidBitmap()
        val (measured, why) = measuredTree(rule, root, tree)
        return write(screen, state, dark, directory, locale, bounds.width / density, bounds.height / density, image, elements, measured, why)
    }

    /**
     * Writes a snapshot of an Android Views screen: the activity's content, in a JVM test with Robolectric.
     *
     *     val activity = Robolectric.buildActivity(SignInActivity::class.java).setup().get()
     *     SpecimoSnapshot.capture(activity, screen = "sign-in")
     *
     * Elements are the views with a role (text, button, text field…) or an id. A view's id is its `tag` when that is a
     * string (`"submit@button:primary"`), else the name of its resource id (`@+id/login_submit` → `login_submit`).
     */
    @JvmStatic
    @JvmOverloads
    fun capture(activity: Activity, screen: String, state: String = "default", dark: Boolean = false, directory: File? = null, locale: String? = null, tree: Boolean = true): File {
        val content = activity.findViewById<ViewGroup>(android.R.id.content)
        val root = checkNotNull(content?.getChildAt(0)) { "specimo: the activity has no content view yet (call setContentView and let it lay out first)" }
        check(root.width > 0 && root.height > 0) { "specimo: the content view has no size yet (let the activity lay out before the capture)" }
        val density = root.resources.displayMetrics.density
        val image = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888).also { root.draw(Canvas(it)) }
        val read = if (tree) runCatching { readViewTree(root, activity) }.getOrNull()?.takeIf { unreadableShare(it) <= 0.5 } else null
        val why = if (!tree) "turned off" else "most of this screen's layouts could not be read"
        return write(screen, state, dark, directory, locale, root.width / density, root.height / density, image, readViewElements(root), read, why)
    }

    private fun write(screen: String, state: String, dark: Boolean, directory: File?, locale: String?, widthDp: Float, heightDp: Float, image: Bitmap, elements: JSONArray, measured: TreeNode?, why: String?): File {
        val oneX = Bitmap.createScaledBitmap(image, Math.round(widthDp), Math.round(heightDp), true)
        val dir = directory ?: File(System.getProperty("specimo.snapshots") ?: System.getenv("SPECIMO_SNAPSHOTS_DIR") ?: "build/specimo-snapshots")
        dir.mkdirs()
        val base = "$screen.$state.${if (dark) "dark" else "light"}${locale?.let { ".$it" } ?: ""}.android"
        File(dir, "$base.png").outputStream().use { oneX.compress(Bitmap.CompressFormat.PNG, 100, it) }
        if (measured == null) println("specimo: $screen: no measured tree ($why); snapshot is estimated from frames")
        val json = JSONObject()
            .put("format", if (measured != null) 2 else 1).put("platform", "android").put("screen", screen).put("state", state)
            .put("theme", if (dark) "dark" else "light").put("width", widthDp.toDouble()).put("height", heightDp.toDouble())
            .put("image", "$base.png").put("elements", elements)
        if (locale != null) json.put("locale", locale)
        if (measured != null) json.put("tree", measured.toJson())
        val file = File(dir, "$base.specimo.json")
        file.writeText(json.toString(2))
        return file
    }

    /** Draws the activity's content view into a bitmap (works under Robolectric's native graphics without a window redraw). */
    private fun drawContent(rule: ComposeContentTestRule): Bitmap? {
        val activity = (rule as? AndroidComposeTestRule<*, *>)?.activity as? ComponentActivity ?: return null
        var bmp: Bitmap? = null
        rule.runOnIdle {
            val v: View = activity.findViewById(android.R.id.content) ?: return@runOnIdle
            if (v.width <= 0 || v.height <= 0) return@runOnIdle
            bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888).also { v.draw(Canvas(it)) }
        }
        return bmp
    }

    private fun role(n: SemanticsNode): String? {
        val c = n.config
        if (c.getOrNull(SemanticsProperties.EditableText) != null) return "textbox"
        if (c.getOrNull(SemanticsProperties.Heading) != null) return "heading"
        return when (c.getOrNull(SemanticsProperties.Role)) {
            Role.Button -> "button"
            Role.Checkbox -> "checkbox"
            Role.Switch -> "switch"
            Role.Image -> "image"
            Role.RadioButton -> "radio"
            Role.DropdownList -> "combobox"
            else -> if (c.getOrNull(SemanticsProperties.Text) != null) "text" else null
        }
    }

    /** A button's label lives in its child Text nodes in the unmerged tree. */
    private fun descendantText(n: SemanticsNode): String =
        n.children.flatMap { c -> listOfNotNull(c.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text }) + descendantText(c) }
            .filter { it.isNotBlank() }.joinToString(" ")

    /** One element of the snapshot, or null for nodes that are neither tagged nor have a role. */
    private fun entry(n: SemanticsNode, density: Float): JSONObject? {
        val c = n.config
        val tag = c.getOrNull(SemanticsProperties.TestTag)
        val text = c.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text }
        val desc = c.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ")
        val r = role(n)
        if (tag == null && r == null) return null
        val b = n.boundsInRoot
        val e = JSONObject()
            .put("role", r ?: JSONObject.NULL)
            .put("label", desc ?: text ?: if (r == "button" || r == "checkbox" || r == "switch") descendantText(n) else "")
            .put("frame", JSONArray(listOf(b.left / density, b.top / density, b.width / density, b.height / density).map { it.toDouble() }))
        if (tag != null) e.put("id", tag)
        if (text != null && (r == null || r == "text" || r == "heading")) e.put("text", text)
        c.getOrNull(SemanticsProperties.EditableText)?.let { if (it.text.isNotEmpty()) e.put("value", it.text) }
        return e
    }

    /**
     * DSGN-290: the elements of a traversal group in TalkBack's order: by traversalIndex, then rows top to bottom, then
     * start to end. Containers that aren't traversal groups are flattened; nested groups stay together.
     */
    private fun readingOrder(group: SemanticsNode, density: Float): List<JSONObject> {
        val units = mutableListOf<ReadingUnit>()
        fun collect(n: SemanticsNode) {
            val b = n.boundsInRoot
            val index = n.config.getOrElse(SemanticsProperties.TraversalIndex) { 0f }
            if (n.config.getOrElse(SemanticsProperties.IsTraversalGroup) { false }) {
                units += ReadingUnit(b.top, b.bottom, b.left, index, listOfNotNull(entry(n, density)) + readingOrder(n, density))
                return
            }
            entry(n, density)?.let { units += ReadingUnit(b.top, b.bottom, b.left, index, listOf(it)) }
            for (child in n.children) collect(child)
        }
        for (child in group.children) collect(child)
        return inReadingOrder(units)
    }
}

/** One thing TalkBack stops at (or a group of them that stays together), with where it is. */
internal class ReadingUnit(val top: Float, val bottom: Float, val left: Float, val index: Float, val entries: List<JSONObject>)

private fun sameRow(a: ReadingUnit, b: ReadingUnit): Boolean {
    val ha = a.bottom - a.top
    val hb = b.bottom - b.top
    val overlap = minOf(a.bottom, b.bottom) - maxOf(a.top, b.top)
    val contains = (b.top >= a.top && b.bottom <= a.bottom && ha > hb * 1.5f) || (a.top >= b.top && a.bottom <= b.bottom && hb > ha * 1.5f)
    return overlap > minOf(ha, hb) / 2 && !contains
}

/** By traversal index, then rows top to bottom, then start to end (shared by the Compose and the Views capture). */
internal fun inReadingOrder(units: List<ReadingUnit>): List<JSONObject> {
    val sorted = units.sortedWith(compareBy<ReadingUnit> { it.index }.thenBy { it.top }.thenBy { it.left })
    val out = mutableListOf<JSONObject>()
    var i = 0
    while (i < sorted.size) {
        // a row: units overlapping the row's first unit by more than half the smaller height, read start to end
        // (a much taller box that contains the other, like a card around its text, is not on the same row)
        val first = sorted[i]
        var j = i + 1
        while (j < sorted.size && sorted[j].index == first.index && sameRow(first, sorted[j])) j++
        sorted.subList(i, j).sortedBy { it.left }.forEach { out += it.entries }
        i = j
    }
    return out
}


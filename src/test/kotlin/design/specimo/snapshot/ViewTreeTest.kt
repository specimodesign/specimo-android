package design.specimo.snapshot

import android.app.Activity
import android.content.Context
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.PixelFormat
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.RelativeLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** An app's own button class: reported as a component by its class name. */
class PrimaryActionButton(c: Context) : Button(c)

/** Stands in for androidx.cardview's CardView, which is read by class name through its public getters. */
class CardView(c: Context) : FrameLayout(c) {
    fun getRadius(): Float = 16f * resources.displayMetrics.density
    fun getCardBackgroundColor(): ColorStateList = ColorStateList.valueOf(0xFFEEEEEE.toInt())
}

/** Stands in for Material's MaterialShapeDrawable, read the same way. */
class MaterialShapeDrawable(private val density: Float) : Drawable() {
    fun getFillColor(): ColorStateList = ColorStateList.valueOf(0xFF112233.toInt())
    fun getTopLeftCornerResolvedSize(): Float = 20f * density
    fun getStrokeWidth(): Float = 2f * density
    fun getStrokeColor(): ColorStateList = ColorStateList.valueOf(0xFF445566.toInt())
    override fun draw(canvas: Canvas) {}
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Deprecated("Deprecated in Java") override fun getOpacity(): Int = PixelFormat.OPAQUE
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w393dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ViewTreeTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun show(rtl: Boolean = false, build: (Activity) -> View): Pair<Activity, View> {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).create()
        val a = controller.get()
        if (rtl) a.applicationInfo.flags = a.applicationInfo.flags or ApplicationInfo.FLAG_SUPPORTS_RTL
        val v = build(a)
        if (rtl) v.layoutDirection = View.LAYOUT_DIRECTION_RTL
        a.setContentView(v)
        controller.start().resume().visible()
        shadowOf(Looper.getMainLooper()).idle()
        return a to v
    }
    private fun tree(rtl: Boolean = false, build: (Activity) -> View): JSONObject {
        val (a, v) = show(rtl, build)
        return readViewTree(v, a).toJson().also { j -> System.getProperty("specimo.dump")?.let { java.io.File(it).appendText(j.toString(2) + "\n---\n") } }
    }
    private fun dp(c: Context, v: Int) = (v * c.resources.displayMetrics.density).toInt()
    private fun column(c: Context, vararg kids: View) = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; kids.forEach { addView(it) } }
    private fun label(c: Context, t: String) = TextView(c).apply { text = t }
    private fun JSONObject.child(vararg path: Int): JSONObject = path.fold(this) { n, i -> n.getJSONArray("children").getJSONObject(i) }
    private fun elements(snap: JSONObject): List<JSONObject> = snap.getJSONArray("elements").let { a -> (0 until a.length()).map(a::getJSONObject) }

    @Test fun theReferenceCardReadsAsTheFixture() {
        val t = tree { viewsScreen(it) }
        assertEquals(canon(JSONObject(resource("fixtures-android-views-tree.json"))), canon(withoutFrames(t)))
    }

    @Test fun captureWritesAFormat2SnapshotWithElementsAndAnImage() {
        val (a, _) = show { viewsScreen(it) }
        val file = SpecimoSnapshot.capture(a, screen = "event", directory = tmp.root)
        assertEquals("event.default.light.android.specimo.json", file.name)
        val snap = JSONObject(file.readText())
        assertEquals(2, snap.getInt("format"))
        assertEquals("android", snap.getString("platform"))
        assertEquals("view", snap.getJSONObject("tree").getString("type"))
        assertEquals(393, snap.getInt("width"))
        val png = BitmapFactory.decodeFile(tmp.root.resolve(snap.getString("image")).path)
        assertEquals(393, png.width)
        assertEquals(snap.getInt("height"), png.height)
        val e = elements(snap)
        assertEquals("event-card", e[0].getString("id"))
        assertEquals(listOf("Jazz night", "Piec Art, 20:00", "From 40 zł"), e.filter { it.optString("role") == "text" }.map { it.getString("text") })
        val buy = e.single { it.optString("role") == "button" }
        assertEquals("buy@button:primary", buy.getString("id"))
        assertEquals("Buy ticket", buy.getString("label"))
        assertEquals(4, buy.getJSONArray("frame").length())
    }

    @Test fun aResourceIdIsTheElementsIdWhenThereIsNoTag() {
        val (a, v) = show { c -> column(c, label(c, "Sign in").apply { id = androidx.compose.ui.R.id.compose_view_saveable_id_tag }, label(c, "Other").apply { id = android.R.id.text1 }) }
        val e = readViewElements(v)
        assertEquals("compose_view_saveable_id_tag", e.getJSONObject(0).getString("id"))
        assertFalse("a framework id is not the app's", e.getJSONObject(1).has("id"))
        assertEquals("compose_view_saveable_id_tag", readViewTree(v, a).toJson().child(0).getString("id"))
    }

    @Test fun whatIsNotShownIsNotReported() {
        val (a, v) = show { c ->
            column(c, label(c, "Shown"), label(c, "Gone").apply { visibility = View.GONE }, label(c, "Invisible").apply { visibility = View.INVISIBLE },
                View(c).apply { tag = "empty"; layoutParams = LinearLayout.LayoutParams(0, 0) }, label(c, "Also shown"))
        }
        val all = readViewTree(v, a).toJson().toString() + readViewElements(v).toString()
        assertTrue(all.contains("Shown") && all.contains("Also shown"))
        assertFalse(all.contains("Gone") || all.contains("Invisible") || all.contains("\"empty\""))
    }

    @Test fun startPaddingLandsOnTheRightInRightToLeft() {
        val t = tree(rtl = true) { c -> column(c, label(c, "a"), label(c, "b")).apply { setBackgroundColor(Color.WHITE); setPaddingRelative(dp(c, 24), 0, 0, 0) } }
        assertEquals("[0,24,0,0]", canon(t.getJSONObject("layout").getJSONArray("padding")))
    }

    @Test fun rippleAndLayerDrawablesAreLookedThrough() {
        val t = tree { c ->
            val shape = GradientDrawable().apply { setColor(0xFF3355FF.toInt()); cornerRadius = dp(c, 8).toFloat() }
            val bitmap = BitmapDrawable(c.resources, Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888))
            column(c,
                label(c, "ripple").apply { background = RippleDrawable(ColorStateList.valueOf(Color.GRAY), shape, null) },
                label(c, "layers").apply { background = LayerDrawable(arrayOf(ColorDrawable(0xFF00AA00.toInt()), bitmap)) },
                label(c, "bitmap").apply { background = bitmap },
                label(c, "material").apply { background = MaterialShapeDrawable(c.resources.displayMetrics.density) })
        }
        assertEquals("""{"background":"#3355FF","radius":8}""", canon(t.child(0).getJSONObject("style")))
        assertEquals("#00AA00", t.child(1).getJSONObject("style").getString("background"))
        assertEquals(1, t.child(1).getJSONObject("untranslated").getInt("layer"))
        assertEquals(1, t.child(2).getJSONObject("untranslated").getInt("BitmapDrawable"))
        assertFalse(t.child(2).has("style"))
        assertEquals("""{"background":"#112233","borderColor":"#445566","borderWidth":2,"radius":20}""", canon(t.child(3).getJSONObject("style")))
    }

    @Test fun aLayoutTheReaderDoesNotKnowIsEstimatedFromFrames() {
        val t = tree { c ->
            RelativeLayout(c).apply {
                val first = label(c, "first").apply { id = View.generateViewId() }
                addView(first)
                addView(label(c, "second"), RelativeLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { addRule(RelativeLayout.BELOW, first.id); topMargin = dp(c, 10) })
            }
        }
        assertEquals("column", t.getJSONObject("layout").getString("direction"))
        assertEquals("""["layout"]""", canon(t.getJSONArray("inferred")))
        assertEquals(2, t.getJSONArray("children").length())
    }

    @Test fun aScreenOfUnknownLayoutsFallsBackToFormat1() {
        val (a, _) = show { c -> RelativeLayout(c).apply { addView(label(c, "only")); addView(label(c, "two"), RelativeLayout.LayoutParams(-2, -2).apply { addRule(RelativeLayout.ALIGN_PARENT_BOTTOM) }) } }
        val snap = JSONObject(SpecimoSnapshot.capture(a, screen = "odd", directory = tmp.root).readText())
        assertEquals(1, snap.getInt("format"))
        assertFalse(snap.has("tree"))
        assertEquals(2, snap.getJSONArray("elements").length())
    }

    @Test fun anAppsOwnViewClassIsAComponentAndCardsAreRead() {
        val t = tree { c -> column(c, PrimaryActionButton(c).apply { text = "Go" }, CardView(c).apply { addView(label(c, "in a card")) }, Button(c).apply { text = "Plain" }) }
        assertEquals("PrimaryActionButton", t.child(0).getJSONObject("component").getString("name"))
        assertEquals("button", t.child(0).getString("type"))
        assertEquals("""{"background":"#EEEEEE","radius":16}""", canon(t.child(1).getJSONObject("style")))
        assertFalse(t.child(2).has("component"))
    }

    @Test fun aTextFieldReportsItsHintAsTheLabel() {
        val (a, v) = show { c -> column(c, EditText(c).apply { hint = "Email" }, EditText(c).apply { hint = "Name"; setText("Ada") }) }
        val t = readViewTree(v, a).toJson()
        assertEquals("input", t.child(0).getString("type"))
        assertEquals("Email", t.child(0).getString("label"))
        assertFalse(t.child(0).has("text"))
        assertEquals("Ada", t.child(1).getString("text"))
        val e = readViewElements(v)
        assertEquals("textbox", e.getJSONObject(0).getString("role"))
        assertEquals("Email", e.getJSONObject(0).getString("label"))
        assertEquals("Ada", e.getJSONObject(1).getString("value"))
    }

    @Test fun aTextViewsLineHeightIsTheBoxItTakes() {
        // A TextView is taller than its line height (font padding): the next view starts below the box, not the line.
        val (a, v) = show { c -> column(c, label(c, "one line"), label(c, "next")) }
        val first = (v as ViewGroup).getChildAt(0) as TextView
        val t = readViewTree(v, a).toJson()
        val d = a.resources.displayMetrics.density
        assertTrue(first.height > first.lineHeight)
        assertEquals((first.height / d).toDouble(), t.child(0).getJSONObject("font").getDouble("lineHeight"), 0.01)
    }

    @Test fun allCapsButtonsReportWhatIsDrawn() {
        val t = tree { c -> column(c, Button(c).apply { text = "Buy"; isAllCaps = true }, label(c, "x")) }
        assertEquals("BUY", t.child(0).getString("text"))
    }
}

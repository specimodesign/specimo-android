package design.specimo.snapshot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class TreeNodeTest {
    private fun f(x: Number, y: Number, w: Number, h: Number) = floatArrayOf(x.toFloat(), y.toFloat(), w.toFloat(), h.toFloat())
    private fun view(vararg kids: TreeNode, init: TreeNode.() -> Unit = {}) = TreeNode("view").apply { children += kids; init() }
    private fun text(t: String) = TreeNode("text").apply { text = t }

    @Test fun hexWritesAlphaOnlyWhenNotOpaque() {
        assertEquals("#3355FF", hex(0xFF3355FF.toInt()))
        assertEquals("#3355FF80", hex(0x803355FF.toInt()))
    }

    @Test fun jsonHasOnlyWhatWasSet() {
        assertEquals("""{"text":"Hi","type":"text"}""", canon(text("Hi").toJson()))
        val padded = text("Hi").apply { padding = floatArrayOf(16f, 16f, 16f, 16f) }
        assertEquals("""{"layout":{"padding":[16,16,16,16]},"text":"Hi","type":"text"}""", canon(padded.toJson()))
        val box = view(text("a"), text("b")) { direction = "column"; gap = 12.5f }
        assertEquals("""{"align":"start","direction":"column","gap":12.5,"justify":"start","padding":[0,0,0,0]}""", canon(box.toJson().getJSONObject("layout")))
    }

    @Test fun layoutFromFramesFindsRowsAndColumns() {
        assertEquals(FrameLayoutGuess.Flow("column", 12f), layoutFromFrames(listOf(f(0, 0, 100, 20), f(0, 32, 100, 20), f(0, 64, 100, 20))))
        assertEquals(FrameLayoutGuess.Flow("row", 8f), layoutFromFrames(listOf(f(0, 0, 40, 20), f(48, 0, 40, 20))))
        assertEquals(FrameLayoutGuess.Flow("column", 0f), layoutFromFrames(listOf(f(0, 0, 40, 20))))
        assertEquals(FrameLayoutGuess.Layered, layoutFromFrames(listOf(f(0, 0, 40, 20), f(10, 5, 40, 20))))
        assertEquals(FrameLayoutGuess.Layered, layoutFromFrames(listOf(f(0, 0, 40, 20), f(48, 0, 40, 20), f(0, 28, 40, 20), f(48, 28, 40, 20))))
    }

    @Test fun collapseDropsBareWrappers() {
        val wrapped = view(view(text("a")) { padding = floatArrayOf(8f, 8f, 8f, 8f) }, text("b")).collapse()
        assertEquals("text", wrapped.children[0].type)
        assertEquals(listOf(8f, 8f, 8f, 8f), wrapped.children[0].margin!!.toList())
        val kept = view(view(text("a")) { id = "keep" }, text("b")).collapse()
        assertEquals("view", kept.children[0].type)
    }

    @Test fun collapseGivesAButtonItsInnerLayout() {
        val inner = view(text("Buy")) { direction = "row"; justify = "center"; align = "center"; padding = floatArrayOf(12f, 20f, 12f, 20f) }
        val button = TreeNode("button").apply { children += inner }
        val root = view(button, text("x")).collapse()
        val b = root.children[0]
        assertEquals("button", b.type)
        assertEquals(listOf(12f, 20f, 12f, 20f), b.padding.toList())
        assertEquals("center", b.justify)
        assertEquals(listOf("text"), b.children.map { it.type })
    }

    @Test fun collapseDropsEmptyViewsButKeepsSpacers() {
        val root = view(text("a"), view(), view { size["grow"] = 1 }, view { size["height"] = 16f }).collapse()
        assertEquals(3, root.children.size)
    }

    @Test fun aBorderDrawnInsideTakesItsWidthFromThePadding() {
        // On Android a border is drawn over the padding and takes no space; in the imported screen a border does.
        val card = view(text("a"), text("b")) { padding = floatArrayOf(16f, 16f, 16f, 16f); style["borderWidth"] = 1f }
        card.borderInside()
        assertEquals(listOf(15f, 15f, 15f, 15f), card.padding.toList())
        val tight = view(text("a"), text("b")) { padding = floatArrayOf(0f, 4f, 0f, 4f); style["borderWidth"] = 2f }
        tight.borderInside()
        assertEquals(listOf(0f, 2f, 0f, 2f), tight.padding.toList())
    }

    @Test fun unreadableShareCountsContainers() {
        val root = view(view(text("a"), text("b")) { inferred += "layout" }, view(text("c"), text("d")), view(text("e"), text("f")) { inferred += "layout" })
        assertEquals(0.5, unreadableShare(root), 0.0001)
        assertTrue(unreadableShare(text("x")) == 0.0)
    }
}

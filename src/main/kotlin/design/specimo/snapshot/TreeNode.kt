package design.specimo.snapshot

import org.json.JSONArray
import org.json.JSONObject

/**
 * One node of a snapshot's measured tree (format 2): the screen as the code declares it. The readers (Compose, Views)
 * fill these; `@specimo/check` validates and imports them. Numbers are dp (sp for type), colours #RRGGBB or #RRGGBBAA,
 * four-value lists are top, right, bottom, left.
 */
internal class TreeNode(var type: String) {
    var id: String? = null
    var text: String? = null
    var label: String? = null
    /** x, y, width, height relative to the screen. */
    var frame: FloatArray? = null
    var componentName: String? = null
    val componentProps = linkedMapOf<String, Any>()

    var direction = "column"
    var gap = 0f
    var padding = FloatArray(4)
    var justify = "start"
    var align = "start"

    val style = linkedMapOf<String, Any>()
    val font = linkedMapOf<String, Any>()
    /** Only what is not "hug": width / height (`fill` or a number), grow, min and max sizes, self. */
    val size = linkedMapOf<String, Any>()
    var margin: FloatArray? = null
    /** Present when the node is taken out of the flow and pinned to its parent. */
    var position: Map<String, Float>? = null

    /** What the reader saw and this format has no place for, by name. */
    val untranslated = sortedMapOf<String, Int>()
    /** Groups (layout, style, font, size) the reader could not read. */
    val inferred = sortedSetOf<String>()
    val children = mutableListOf<TreeNode>()

    fun miss(name: String) { untranslated[name] = (untranslated[name] ?: 0) + 1 }

    fun addPadding(p: FloatArray) { padding = FloatArray(4) { padding[it] + p[it] } }
    fun addMargin(m: FloatArray) { val cur = margin ?: FloatArray(4); margin = FloatArray(4) { cur[it] + m[it] } }
    val hasPadding get() = padding.any { it != 0f }

    fun toJson(): JSONObject {
        val o = JSONObject().put("type", type)
        id?.let { o.put("id", it) }
        text?.let { o.put("text", it) }
        label?.let { o.put("label", it) }
        frame?.let { o.put("frame", numbers(it)) }
        componentName?.let { o.put("component", JSONObject().put("name", it).put("props", JSONObject().also { p -> componentProps.forEach { (k, v) -> p.put(k, jsonValue(v)) } })) }
        if (children.isNotEmpty()) {
            o.put("layout", JSONObject().put("direction", direction).put("gap", number(gap)).put("padding", numbers(padding)).put("justify", justify).put("align", align))
        } else if (hasPadding) {
            o.put("layout", JSONObject().put("padding", numbers(padding)))
        }
        for ((name, group) in listOf("style" to style, "font" to font, "size" to size)) {
            if (group.isNotEmpty()) o.put(name, JSONObject().also { g -> group.forEach { (k, v) -> g.put(k, jsonValue(v)) } })
        }
        margin?.takeIf { m -> m.any { it != 0f } }?.let { o.put("margin", numbers(it)) }
        position?.let { p -> o.put("position", JSONObject().also { j -> p.forEach { (k, v) -> j.put(k, number(v)) } }) }
        if (untranslated.isNotEmpty()) o.put("untranslated", JSONObject().also { u -> untranslated.forEach { (k, v) -> u.put(k, v) } })
        if (inferred.isNotEmpty()) o.put("inferred", JSONArray(inferred.toList()))
        if (children.isNotEmpty()) o.put("children", JSONArray().also { a -> children.forEach { a.put(it.toJson()) } })
        return o
    }

    private fun jsonValue(v: Any): Any = when (v) {
        is Float -> number(v)
        is Double -> number(v.toFloat())
        is FloatArray -> numbers(v)
        is Map<*, *> -> JSONObject().also { j -> v.forEach { (k, x) -> j.put(k.toString(), jsonValue(x!!)) } }
        else -> v
    }
}

/** Whole numbers are written without a fraction; others keep two decimals at most. */
internal fun number(v: Float): Any {
    val r = Math.round(v * 100f) / 100.0
    return if (r == Math.rint(r)) r.toInt() else r
}
private fun numbers(a: FloatArray) = JSONArray().also { j -> a.forEach { j.put(number(it)) } }

/** #RRGGBB, or #RRGGBBAA when the colour is not opaque. */
internal fun hex(argb: Int): String {
    val a = argb ushr 24
    val rgb = "#%06X".format(argb and 0xFFFFFF)
    return if (a == 255) rgb else rgb + "%02X".format(a)
}

internal sealed class FrameLayoutGuess {
    data class Flow(val direction: String, val gap: Float) : FrameLayoutGuess()
    object Layered : FrameLayoutGuess()
}

/**
 * What a container's layout must be, judged from its children's frames ([x, y, w, h], in order): one column or one row
 * without overlap, with the median space between neighbours as the gap; anything else is layered.
 */
internal fun layoutFromFrames(children: List<FloatArray>): FrameLayoutGuess {
    if (children.size < 2) return FrameLayoutGuess.Flow("column", 0f)
    fun spaces(pos: Int, len: Int): List<Float>? {
        val out = mutableListOf<Float>()
        for (i in 1 until children.size) {
            val space = children[i][pos] - (children[i - 1][pos] + children[i - 1][len])
            if (space < -0.5f) return null
            out += maxOf(0f, space)
        }
        return out
    }
    fun median(v: List<Float>): Float { val s = v.sorted(); val m = if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2; return Math.round(m * 2f) / 2f }
    spaces(1, 3)?.let { return FrameLayoutGuess.Flow("column", median(it)) }
    spaces(0, 2)?.let { return FrameLayoutGuess.Flow("row", median(it)) }
    return FrameLayoutGuess.Layered
}

/**
 * Removes what a framework adds around the things a person designed: bare wrappers with one child, the row inside a
 * button, and empty views that draw nothing and take no space of their own.
 */
internal fun TreeNode.collapse(): TreeNode {
    val kids = children.map { it.collapse() }.mapNotNull { c ->
        when {
            // 3. nothing to show, nothing to hold open
            c.type == "view" && c.children.isEmpty() && c.bare() && c.text == null && c.label == null -> null
            // 1. a bare wrapper around one child (a button's inner row is handled below)
            type != "button" && c.type == "view" && c.children.size == 1 && c.bare() -> c.children[0].also { inner ->
                inner.addMargin(c.padding)
                c.margin?.let(inner::addMargin)
                c.untranslated.forEach { (k, v) -> inner.untranslated[k] = (inner.untranslated[k] ?: 0) + v }
            }
            else -> c
        }
    }
    children.clear()
    children += kids
    // 2. a button holding one row that holds its label
    if (type == "button" && children.size == 1) {
        val row = children[0]
        if (row.type == "view" && row.children.size == 1 && row.children[0].type == "text" && row.id == null && row.style.isEmpty()) {
            direction = row.direction; gap = row.gap; justify = row.justify; align = row.align
            addPadding(row.padding)
            children[0] = row.children[0]
        }
    }
    return this
}

/**
 * Compose and Android Views draw a border over the padding: it takes no space. In the imported screen a border takes
 * space, as on the web and in React Native, so the border's width comes off the padding and the box stays the same size.
 */
internal fun TreeNode.borderInside() {
    val w = style["borderWidth"] as? Float ?: return
    padding = FloatArray(4) { maxOf(0f, padding[it] - w) }
}

private fun TreeNode.bare() = id == null && componentName == null && style.isEmpty() && size.isEmpty() && position == null

/** The share of containers whose layout could not be read (0 when the tree has no containers). */
internal fun unreadableShare(root: TreeNode): Double {
    var containers = 0
    var unreadable = 0
    fun walk(n: TreeNode) {
        if (n.children.isNotEmpty()) { containers++; if ("layout" in n.inferred) unreadable++ }
        n.children.forEach(::walk)
    }
    walk(root)
    return if (containers == 0) 0.0 else unreadable.toDouble() / containers
}

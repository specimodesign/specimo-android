package design.specimo.snapshot

import android.app.Activity
import android.content.res.Resources
import android.graphics.drawable.ColorDrawable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.tooling.CompositionData
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.InspectableValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsConfiguration
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontListFontFamily
import androidx.compose.ui.text.font.GenericFontFamily
import androidx.compose.ui.text.font.ResourceFont
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.tooling.data.CallGroup
import androidx.compose.ui.tooling.data.Group
import androidx.compose.ui.tooling.data.NodeGroup
import androidx.compose.ui.tooling.data.UiToolingDataApi
import androidx.compose.ui.tooling.data.asTree
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.isSpecified
import java.util.IdentityHashMap

/**
 * E15 phase 2: a Compose screen as its code declares it. Every layout node comes from the composition data (the
 * tooling API the Layout Inspector uses), its modifiers from their inspector info, its type from the text layout.
 * Two things have no public route and are read by reflection: a node's row / column / box settings, and a
 * background's colour when it gives no inspector info. A failed read is never fatal: the layout is then derived from
 * the children's frames and marked as inferred.
 *
 * Returns null when the composition holds no layout node for this root.
 */
@OptIn(UiToolingDataApi::class)
internal fun readComposeTree(tables: Set<CompositionData>, root: SemanticsNode, activity: Activity?): TreeNode? {
    val reader = ComposeReader(root, activity?.resources)
    val tops = mutableListOf<TreeNode>()
    for (table in tables.toList()) tops += reader.walk(table.asTree(), emptyList())
    // A subcomposition (lazy list items, Scaffold slots, BoxWithConstraints) is its own table: hang its nodes under
    // the layout node that owns them, in the order they are laid out.
    val rootInfo = root.layoutInfo
    val roots = mutableListOf<TreeNode>()
    val adopted = IdentityHashMap<TreeNode, Boolean>()
    for (node in tops) {
        val parent = reader.infos[node]?.parentInfo
        val owner = parent?.let { reader.nodes[it] }
        when {
            owner != null -> { owner.children += node; adopted[owner] = true }
            parent == null || parent === rootInfo -> roots += node
        }
    }
    for (owner in adopted.keys) owner.children.sortWith(compareBy<TreeNode> { it.frame!![1] }.thenBy { it.frame!![0] })
    val top = when (roots.size) {
        0 -> return null
        1 -> roots[0]
        else -> TreeNode("view").apply { frame = floatArrayOf(0f, 0f, rootInfo.width / reader.d, rootInfo.height / reader.d); children += roots }
    }
    reader.finish(top)
    top.size["width"] = "fill"
    top.size["height"] = "fill"
    top.margin = null
    if (top.style["background"] == null) (activity?.window?.decorView?.background as? ColorDrawable)?.let { if (it.alpha == 255) top.style["background"] = hex(it.color) }
    return top.collapse()
}

@OptIn(UiToolingDataApi::class)
private class ComposeReader(root: SemanticsNode, private val resources: Resources?) {
    val d: Float = root.layoutInfo.density.density
    private val density: Density = root.layoutInfo.density
    private val semantics = HashMap<Int, SemanticsNode>().also { m -> fun index(n: SemanticsNode) { m[n.id] = n; n.children.forEach(::index) }; index(root) }
    val nodes = IdentityHashMap<LayoutInfo, TreeNode>()
    val infos = IdentityHashMap<TreeNode, LayoutInfo>()
    private val claimed = IdentityHashMap<Group, Boolean>()

    /** The layout nodes under a group, in composition order. `calls` are the app's own composables since the last node. */
    fun walk(g: Group, calls: List<CallGroup>): List<TreeNode> {
        val info = (g as? NodeGroup)?.node as? LayoutInfo
        if (info != null) {
            if (!info.isAttached || !info.isPlaced || (info.width <= 0 && info.height <= 0)) return emptyList()
            val node = build(info)
            calls.firstOrNull()?.takeIf { claimed.put(it, true) == null }?.let { call ->
                node.componentName = call.name
                for (p in call.parameters) {
                    val v = p.value
                    if (!p.fromDefault && !p.name.startsWith("$") && (v is String || v is Number || v is Boolean)) node.componentProps[p.name] = v!!
                }
            }
            nodes[info] = node
            infos[node] = info
            if (node.type != "input" && node.type != "image") for (child in g.children) node.children += walk(child, emptyList())
            else if (node.type == "input" && node.label == null) node.label = g.children.flatMap { walk(it, emptyList()) }.firstNotNullOfOrNull(::firstText)
            return listOf(node)
        }
        val next = if (g is CallGroup && isAppComposable(g)) calls + g else calls
        return g.children.flatMap { walk(it, next) }
    }

    private fun firstText(n: TreeNode): String? = n.text ?: n.children.firstNotNullOfOrNull(::firstText)

    private fun isAppComposable(g: CallGroup): Boolean {
        val name = g.name ?: return false
        if (name.isEmpty() || !name[0].isUpperCase() || name in FRAMEWORK_COMPOSABLES) return false
        val hash = g.location?.packageHash ?: return true
        return hash !in FRAMEWORK_PACKAGE_HASHES
    }

    private fun build(info: LayoutInfo): TreeNode {
        val cfg = semantics[info.semanticsId]?.config
        val node = TreeNode(typeOf(cfg))
        val at = info.coordinates.positionInRoot()
        node.frame = floatArrayOf(at.x / d, at.y / d, info.width / d, info.height / d)
        if (cfg != null) {
            cfg.getOrNull(SemanticsProperties.TestTag)?.let { node.id = it }
            cfg.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ")?.takeIf { it.isNotBlank() }?.let { node.label = it }
            when (node.type) {
                "text" -> {
                    node.text = cfg.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text }
                    textStyle(cfg)?.let { font(node, it, info.layoutDirection == LayoutDirection.Rtl) } ?: node.inferred.add("font")
                }
                "input" -> cfg.getOrNull(SemanticsProperties.EditableText)?.text?.takeIf { it.isNotEmpty() }?.let { node.text = it }
                "image" -> when (cfg.getOrNull(SemanticsProperties.Role)) {
                    Role.Checkbox -> node.miss("Checkbox")
                    Role.Switch -> node.miss("Switch")
                    Role.RadioButton -> node.miss("RadioButton")
                    else -> {}
                }
            }
        }
        modifiers(node, info)
        node.borderInside()
        return node
    }

    private fun typeOf(cfg: SemanticsConfiguration?): String {
        if (cfg == null) return "view"
        val role = cfg.getOrNull(SemanticsProperties.Role)
        return when {
            cfg.getOrNull(SemanticsProperties.EditableText) != null || cfg.getOrNull(SemanticsActions.SetText) != null -> "input"
            role == Role.Checkbox || role == Role.Switch || role == Role.RadioButton || role == Role.Image -> "image"
            cfg.getOrNull(SemanticsProperties.Text) != null -> "text"
            role == Role.Button || cfg.getOrNull(SemanticsActions.OnClick) != null -> "button"
            cfg.getOrNull(SemanticsProperties.VerticalScrollAxisRange) != null || cfg.getOrNull(SemanticsProperties.HorizontalScrollAxisRange) != null -> "scroll"
            else -> "view"
        }
    }

    // ---- type ----

    private fun textStyle(cfg: SemanticsConfiguration): TextStyle? = runCatching {
        val results = mutableListOf<TextLayoutResult>()
        cfg.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(results)
        results.firstOrNull()?.layoutInput?.style
    }.getOrNull()

    private fun font(node: TreeNode, s: TextStyle, rtl: Boolean) {
        // Text without a size is drawn at Compose's default, 14 sp.
        val size = s.fontSize.takeIf { it.isSpecified && it.isSp }?.value ?: 14f
        node.font["size"] = size
        fun unit(u: TextUnit): Float? = when { !u.isSpecified -> null; u.isSp -> u.value; u.isEm -> u.value * size; else -> null }
        node.font["weight"] = s.fontWeight?.weight ?: 400
        unit(s.lineHeight)?.let { node.font["lineHeight"] = it }
        unit(s.letterSpacing)?.takeIf { it != 0f }?.let { node.font["letterSpacing"] = it }
        family(s.fontFamily)?.let { node.font["family"] = it }
        when (s.textAlign) {
            TextAlign.Center -> "center"
            TextAlign.Justify -> "justify"
            TextAlign.Right -> "right"
            TextAlign.End -> if (rtl) null else "right"
            TextAlign.Start -> if (rtl) "right" else null
            else -> null
        }?.let { node.font["align"] = it }
        if (s.color.isSpecified) node.font["color"] = hex(s.color.toArgb())
        s.textDecoration?.let { dec ->
            if (dec.contains(TextDecoration.Underline)) node.font["decoration"] = "underline"
            else if (dec.contains(TextDecoration.LineThrough)) node.font["decoration"] = "line-through"
        }
    }

    private fun family(f: FontFamily?): String? = when (f) {
        null, FontFamily.Default -> null
        is GenericFontFamily -> f.name
        is FontListFontFamily -> (f.fonts.firstOrNull() as? ResourceFont)?.let { font -> runCatching { resources?.getResourceEntryName(font.resId) }.getOrNull() }
        else -> null
    }

    // ---- modifiers ----

    private class Mod(val name: String, val props: Map<String, Any?>, val value: Any?, val element: Any, val width: Int, val height: Int)

    private fun modifiers(node: TreeNode, info: LayoutInfo) {
        val rtl = info.layoutDirection == LayoutDirection.Rtl
        val mods = info.getModifierInfo().map { mi ->
            val e = mi.modifier
            val iv = e as? InspectableValue
            Mod(iv?.nameFallback ?: e.javaClass.simpleName, runCatching { iv?.inspectableElements?.associate { it.name to it.value } }.getOrNull() ?: emptyMap(), runCatching { iv?.valueOverride }.getOrNull(), e, mi.coordinates.size.width, mi.coordinates.size.height)
        }
        fun draws(m: Mod) = m.name in DRAWING || m.name == "BackgroundElement" || (m.name == "graphicsLayer" && (m.props["clip"] == true || ((m.props["alpha"] as? Float) ?: 1f) < 1f))
        val firstDrawn = mods.indexOfFirst(::draws)
        val px = Size(info.width.toFloat(), info.height.toFloat())
        mods.forEachIndexed { i, m ->
            when (m.name) {
                "padding", "absolutePadding" -> padding(m, rtl)?.let { if (i < firstDrawn) node.addMargin(it) else node.addPadding(it) } ?: node.miss("padding")
                "fillMaxWidth", "fillMaxHeight", "fillMaxSize" -> {
                    if (((m.props["fraction"] as? Float) ?: 1f) < 1f) node.miss("fill fraction")
                    else { if (m.name != "fillMaxHeight") node.size["width"] = "fill"; if (m.name != "fillMaxWidth") node.size["height"] = "fill" }
                }
                "width", "requiredWidth" -> dp(m.value ?: m.props["width"])?.let { node.size["width"] = it }
                "height", "requiredHeight" -> dp(m.value ?: m.props["height"])?.let { node.size["height"] = it }
                "size", "requiredSize" -> {
                    val both = m.value
                    val w = if (both is DpSize) both.width.value else dp(both) ?: dp(m.props["width"])
                    val h = if (both is DpSize) both.height.value else dp(both) ?: dp(m.props["height"])
                    w?.let { node.size["width"] = it }
                    h?.let { node.size["height"] = it }
                }
                "widthIn", "requiredWidthIn", "heightIn", "requiredHeightIn", "sizeIn", "requiredSizeIn", "defaultMinSize" -> {
                    val axis = if (m.name.contains("idth")) "Width" else if (m.name.contains("eight")) "Height" else null
                    for (side in listOf("min", "max")) for (a in listOfNotNull(axis) .ifEmpty { listOf("Width", "Height") }) {
                        dp(m.props[side + a] ?: if (axis != null) m.props[side] else null)?.takeIf { it > 0f }?.let { node.size[side + a] = it }
                    }
                }
                "weight" -> ((m.props["weight"] ?: m.value) as? Float)?.takeIf { it > 0f }?.let { node.size["grow"] = it }
                "align" -> self(m.props["alignment"] ?: m.props["horizontal"] ?: m.props["vertical"] ?: m.value, rtl)?.let { node.size["self"] = it }
                "background", "BackgroundElement" -> background(node, m, info, px, rtl)
                "border" -> {
                    val color = m.props["color"] as? Color
                    val width = dp(m.props["width"])
                    if (color != null && width != null && width > 0f) { node.style["borderWidth"] = width; node.style["borderColor"] = hex(color.toArgb()) }
                    else if (m.props["brush"] != null) node.miss("border brush")
                    shape(node, m.props["shape"], px, rtl)
                }
                "graphicsLayer" -> {
                    if (m.props["clip"] == true) shape(node, m.props["shape"], px, rtl)
                    (m.props["alpha"] as? Float)?.takeIf { it < 1f }?.let { node.style["opacity"] = it }
                    if (((m.props["shadowElevation"] as? Float) ?: 0f) > 0f) node.miss("elevation")
                    for (k in listOf("rotationX", "rotationY", "rotationZ", "translationX", "translationY")) if (((m.props[k] as? Float) ?: 0f) != 0f) node.miss(k)
                    for (k in listOf("scaleX", "scaleY")) if (((m.props[k] as? Float) ?: 1f) != 1f) node.miss(k)
                }
                "clip" -> shape(node, m.props["shape"] ?: m.value, px, rtl)
                "alpha" -> ((m.props["alpha"] ?: m.value) as? Float)?.takeIf { it < 1f }?.let { node.style["opacity"] = it }
                "shadow" -> node.miss("elevation")
                "offset", "absoluteOffset", "rotate", "scale" -> node.miss(m.name)
                "minimumInteractiveComponentSize" -> mods.getOrNull(i + 1)?.let { inner ->
                    // Material reserves a 48 dp touch target around a control drawn smaller: space, not drawing.
                    val w = maxOf(0, m.width - inner.width) / 2f / d
                    val h = maxOf(0, m.height - inner.height) / 2f / d
                    if (w > 0f || h > 0f) node.addMargin(floatArrayOf(h, w, h, w))
                }
                "paint" -> if (node.type == "view") node.type = "image"
                "testTag" -> if (node.id == null) ((m.props["tag"] ?: m.value) as? String)?.let { node.id = it }
            }
        }
    }

    private fun dp(v: Any?): Float? = when (v) {
        is Dp -> v.value.takeIf { v.isSpecified && it.isFinite() }
        is Float -> v.takeIf { it.isFinite() }
        else -> null
    }

    /** top, right, bottom, left */
    private fun padding(m: Mod, rtl: Boolean): FloatArray? {
        val p = m.props
        (p["paddingValues"] as? PaddingValues)?.let { v ->
            return floatArrayOf(v.calculateTopPadding().value, v.calculateRightPadding(if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr).value, v.calculateBottomPadding().value, v.calculateLeftPadding(if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr).value)
        }
        dp(m.value)?.let { return floatArrayOf(it, it, it, it) }
        if ("horizontal" in p || "vertical" in p) { val h = dp(p["horizontal"]) ?: 0f; val v = dp(p["vertical"]) ?: 0f; return floatArrayOf(v, h, v, h) }
        if ("left" in p || "right" in p) return floatArrayOf(dp(p["top"]) ?: 0f, dp(p["right"]) ?: 0f, dp(p["bottom"]) ?: 0f, dp(p["left"]) ?: 0f)
        if ("start" in p || "end" in p || "top" in p || "bottom" in p) {
            val start = dp(p["start"]) ?: 0f
            val end = dp(p["end"]) ?: 0f
            val relative = p["rtlAware"] != false && m.name != "absolutePadding"
            return floatArrayOf(dp(p["top"]) ?: 0f, if (rtl && relative) start else end, dp(p["bottom"]) ?: 0f, if (rtl && relative) end else start)
        }
        return null
    }

    private fun background(node: TreeNode, m: Mod, info: LayoutInfo, px: Size, rtl: Boolean) {
        var color = (m.props["color"] ?: m.value) as? Color
        var brush = m.props["brush"]
        var shape = m.props["shape"]
        var alpha = (m.props["alpha"] as? Float) ?: 1f
        if (color == null && brush == null) {
            // No inspector info (it is only recorded when the content was set with it turned on): the element's own fields.
            val fields = readBackgroundFields(m.element)
            if (fields == null) { node.inferred += "style"; return }
            color = fields.color; brush = fields.brush; shape = fields.shape; alpha = fields.alpha
        }
        if (brush is SolidColor) { color = brush.value; brush = null }
        if (color != null && color.isSpecified) node.style["background"] = hex(color.copy(alpha = color.alpha * alpha).toArgb())
        else if (brush != null) node.miss("background brush")
        shape(node, shape, px, rtl)
    }

    private class BackgroundFields(val color: Color?, val brush: Any?, val shape: Any?, val alpha: Float)

    private fun readBackgroundFields(element: Any): BackgroundFields? = runCatching {
        fun field(name: String): Any? = element.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(element)
        val raw = field("color")
        val color = when (raw) { is Color -> raw; is Long -> Color(raw.toULong()); else -> null }?.takeIf { it.isSpecified }
        BackgroundFields(color, field("brush"), field("shape"), (field("alpha") as? Float) ?: 1f)
    }.getOrNull()

    private fun shape(node: TreeNode, shape: Any?, px: Size, rtl: Boolean) {
        when (shape) {
            null, RectangleShape -> {}
            is RoundedCornerShape -> {
                val c = shape as CornerBasedShape
                val ts = c.topStart.toPx(px, density) / d; val te = c.topEnd.toPx(px, density) / d
                val be = c.bottomEnd.toPx(px, density) / d; val bs = c.bottomStart.toPx(px, density) / d
                val four = if (rtl) floatArrayOf(te, ts, bs, be) else floatArrayOf(ts, te, be, bs)
                if (four.all { it == four[0] }) { if (four[0] > 0f) node.style["radius"] = four[0] } else node.style["radius"] = four
            }
            else -> node.miss("shape")
        }
    }

    private fun self(a: Any?, rtl: Boolean): String? = when (a) {
        Alignment.Top -> "start"
        Alignment.CenterVertically, Alignment.CenterHorizontally -> "center"
        Alignment.Bottom -> "end"
        Alignment.Start -> if (rtl) "end" else "start"
        Alignment.End -> if (rtl) "start" else "end"
        else -> null
    }

    // ---- layout ----

    /** Fills in direction, gap and alignment of every container, children first. */
    fun finish(node: TreeNode) {
        node.children.forEach(::finish)
        if (node.children.isEmpty()) return
        val info = infos[node]
        val rtl = info?.layoutDirection == LayoutDirection.Rtl
        val policy = info?.let(::readPolicy)
        val kind = policy?.javaClass?.simpleName.orEmpty()
        fun field(name: String): Any? = runCatching { policy!!.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(policy) }.getOrNull()
        val read = when {
            kind.startsWith("RowMeasurePolicy") -> {
                val arrangement = field("horizontalArrangement") as? Arrangement.Horizontal
                val alignment = field("verticalAlignment")
                if (arrangement == null || alignment == null) false else {
                    node.direction = "row"
                    node.justify = justify(arrangement, rtl)
                    node.gap = arrangement.spacing.value
                    node.align = self(alignment, false) ?: "start"
                    true
                }
            }
            kind.startsWith("ColumnMeasurePolicy") -> {
                val arrangement = field("verticalArrangement") as? Arrangement.Vertical
                val alignment = field("horizontalAlignment")
                if (arrangement == null || alignment == null) false else {
                    node.direction = "column"
                    node.justify = justify(arrangement, false)
                    node.gap = arrangement.spacing.value
                    node.align = self(alignment, rtl) ?: "start"
                    true
                }
            }
            kind.startsWith("BoxMeasurePolicy") -> {
                val (h, v) = BOX[field("alignment")] ?: ("start" to "start")
                node.direction = "column"
                node.justify = v
                node.align = if (rtl) FLIP[h] ?: h else h
                pin(node, node.children.drop(1))
                true
            }
            else -> false
        }
        if (!read) {
            node.inferred += "layout"
            when (val guess = layoutFromFrames(node.children.map { it.frame!! })) {
                is FrameLayoutGuess.Flow -> { node.direction = guess.direction; node.gap = guess.gap }
                FrameLayoutGuess.Layered -> pin(node, node.children.drop(1))
            }
        }
        val main = if (node.direction == "row") "width" else "height"
        for (c in node.children) if (c.size["grow"] != null && c.position == null) c.size[main] = "fill"
    }

    private fun pin(parent: TreeNode, children: List<TreeNode>) {
        val p = parent.frame ?: return
        for (c in children) c.frame?.let { f -> c.position = mapOf("top" to f[1] - p[1], "left" to f[0] - p[0]); if (c.size["width"] == "fill") c.size["width"] = f[2]; if (c.size["height"] == "fill") c.size["height"] = f[3] }
    }

    private fun readPolicy(info: LayoutInfo): Any? = runCatching {
        generateSequence<Class<*>>(info.javaClass) { it.superclass }.firstNotNullOfOrNull { c -> runCatching { c.getDeclaredField("measurePolicy") }.getOrNull() }
            ?.apply { isAccessible = true }?.get(info)
    }.getOrNull()

    private fun justify(a: Any, rtl: Boolean): String = when (a) {
        Arrangement.Center -> "center"
        Arrangement.SpaceBetween -> "space-between"
        Arrangement.SpaceAround -> "space-around"
        Arrangement.SpaceEvenly -> "space-evenly"
        Arrangement.End -> if (rtl) "start" else "end"
        Arrangement.Start -> if (rtl) "end" else "start"
        Arrangement.Bottom, Arrangement.Absolute.Right -> "end"
        Arrangement.Absolute.Center -> "center"
        Arrangement.Absolute.SpaceBetween -> "space-between"
        Arrangement.Absolute.SpaceAround -> "space-around"
        Arrangement.Absolute.SpaceEvenly -> "space-evenly"
        Arrangement.Top, Arrangement.Absolute.Left -> "start"
        else -> if (rtl) "end" else "start" // spacedBy: the spacing is the gap
    }

    private companion object {
        val DRAWING = setOf("background", "border", "clip", "paint", "shadow")
        val FLIP = mapOf("start" to "end", "end" to "start")
        /** horizontal, vertical */
        val BOX: Map<Any?, Pair<String, String>> = mapOf(
            Alignment.TopStart to ("start" to "start"), Alignment.TopCenter to ("center" to "start"), Alignment.TopEnd to ("end" to "start"),
            Alignment.CenterStart to ("start" to "center"), Alignment.Center to ("center" to "center"), Alignment.CenterEnd to ("end" to "center"),
            Alignment.BottomStart to ("start" to "end"), Alignment.BottomCenter to ("center" to "end"), Alignment.BottomEnd to ("end" to "end"),
        )
    }
}

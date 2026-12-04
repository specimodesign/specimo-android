package design.specimo.snapshot

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Paint
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.DrawableContainer
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject

// E15 phase 2 / DSGN-320: an Android Views screen, read from the view tree. Classes of libraries the helper does not
// depend on (Material, CardView, RecyclerView, AppCompat) are recognised by name and read through their public getters.

private val VIEW_FRAMEWORK_PACKAGES = listOf("android.", "androidx.", "com.google.android.material.", "com.android.")

private fun View.isNamed(vararg names: String): Boolean = generateSequence<Class<*>>(javaClass) { it.superclass }.any { it.simpleName in names }
private fun View.shown() = visibility == View.VISIBLE && (width > 0 || height > 0)
private fun call(target: Any, method: String): Any? = runCatching { target.javaClass.getMethod(method).invoke(target) }.getOrNull()

/** The tag when the app wrote one, else the name of the view's resource id when the id is the app's own. */
private fun View.specimoId(): String? {
    (tag as? String)?.takeIf { it.isNotBlank() }?.let { return it }
    if (id == View.NO_ID || id ushr 24 == 0x01 || id ushr 24 == 0) return null
    return runCatching { resources.getResourceEntryName(id) }.getOrNull()
}

/** What is drawn: after the transformation a view applies (all caps, password dots). */
private fun TextView.shownText(): String = (transformationMethod?.getTransformation(text, this) ?: text)?.toString().orEmpty()

private fun frameOf(v: View, root: View): FloatArray {
    val d = root.resources.displayMetrics.density
    val a = IntArray(2).also(v::getLocationInWindow)
    val b = IntArray(2).also(root::getLocationInWindow)
    return floatArrayOf((a[0] - b[0]) / d, (a[1] - b[1]) / d, v.width / d, v.height / d)
}

private fun isSwitch(v: View) = v is Switch || v.isNamed("SwitchCompat", "MaterialSwitch", "SwitchMaterial")

// ---- elements (what shipped parity reads) ----

private fun roleOf(v: View): String? = when {
    v is EditText -> "textbox"
    isSwitch(v) -> "switch"
    v is CheckBox -> "checkbox"
    v is RadioButton -> "radio"
    v is Button -> "button"
    v is Spinner -> "combobox"
    v is ImageView -> if (v.contentDescription != null || v.specimoId() != null) "image" else null
    Build.VERSION.SDK_INT >= 28 && v.isAccessibilityHeading -> "heading"
    v is TextView -> "text"
    else -> null
}

private fun element(v: View, root: View): JSONObject? {
    val id = v.specimoId()
    val role = roleOf(v)
    if (id == null && role == null) return null
    val text = (v as? TextView)?.shownText()
    val label = v.contentDescription?.toString() ?: when {
        v is EditText -> v.hint?.toString() ?: ""
        else -> text ?: ""
    }
    val e = JSONObject().put("role", role ?: JSONObject.NULL).put("label", label).put("frame", JSONArray(frameOf(v, root).map { it.toDouble() }))
    if (id != null) e.put("id", id)
    if (text != null && (role == "text" || role == "heading")) e.put("text", text)
    if (v is EditText && !text.isNullOrEmpty()) e.put("value", text)
    return e
}

/** The screen's elements: the root when it is one, then rows top to bottom and start to end. */
internal fun readViewElements(root: View): JSONArray {
    val out = JSONArray()
    element(root, root)?.let(out::put)
    val units = mutableListOf<ReadingUnit>()
    fun collect(v: View) {
        if (!v.shown()) return
        if (v !== root) element(v, root)?.let { e -> val f = frameOf(v, root); units += ReadingUnit(f[1], f[1] + f[3], f[0], 0f, listOf(e)) }
        if (v is ViewGroup) for (i in 0 until v.childCount) collect(v.getChildAt(i))
    }
    collect(root)
    inReadingOrder(units).forEach(out::put)
    return out
}

// ---- the measured tree ----

internal fun readViewTree(root: View, activity: Activity?): TreeNode {
    val reader = ViewReader(root)
    val top = reader.read(root) ?: TreeNode("view")
    top.size.clear()
    top.size["width"] = "fill"
    top.size["height"] = "fill"
    top.margin = null
    if (top.style["background"] == null) (activity?.window?.decorView?.background as? ColorDrawable)?.let { if (it.alpha == 255 && it.color ushr 24 == 255) top.style["background"] = hex(it.color) }
    return top.collapse()
}

private class ViewReader(private val root: View) {
    private val d = root.resources.displayMetrics.density
    @Suppress("DEPRECATION")
    private val sd = root.resources.displayMetrics.scaledDensity

    fun read(v: View): TreeNode? {
        // An invisible view draws nothing but still takes its place (a Space between two things is one).
        if (v.visibility == View.INVISIBLE && (v.width > 0 || v.height > 0)) return TreeNode("view").also { hole ->
            hole.frame = frameOf(v, root)
            size(hole, v)
            if (hole.size["width"] == null) hole.size["width"] = v.width / d
            if (hole.size["height"] == null) hole.size["height"] = v.height / d
        }
        if (!v.shown()) return null
        val node = TreeNode(typeOf(v))
        node.frame = frameOf(v, root)
        node.id = v.specimoId()
        v.contentDescription?.toString()?.takeIf { it.isNotBlank() }?.let { node.label = it }
        val cls = v.javaClass
        if (VIEW_FRAMEWORK_PACKAGES.none { cls.name.startsWith(it) } && cls.simpleName.isNotEmpty()) node.componentName = cls.simpleName
        when {
            node.type == "image" && v is CompoundButton -> { node.miss(compoundName(v)); if (node.label == null) node.label = v.shownText().takeIf { it.isNotBlank() } }
            v is EditText -> { v.shownText().takeIf { it.isNotEmpty() }?.let { node.text = it }; if (node.label == null) node.label = v.hint?.toString(); font(node, v) }
            v is TextView -> { node.text = v.shownText(); font(node, v) }
            v.isNamed("ComposeView", "AbstractComposeView") -> { node.miss("ComposeView"); node.inferred += listOf("layout", "style", "font", "size") }
        }
        node.padding = floatArrayOf(v.paddingTop / d, v.paddingRight / d, v.paddingBottom / d, v.paddingLeft / d)
        size(node, v)
        style(node, v)
        node.borderInside()
        if (v is ViewGroup && node.type != "image" && node.type != "input" && "font" !in node.inferred) {
            val kids = (0 until v.childCount).map(v::getChildAt)
            val pairs = kids.mapNotNull { k -> read(k)?.let { k to it } }
            node.children += pairs.map { it.second }
            if (pairs.isNotEmpty()) layout(node, v, pairs)
        }
        return node
    }

    private fun typeOf(v: View): String = when {
        v is EditText -> "input"
        v is CompoundButton && (isSwitch(v) || v is CheckBox || v is RadioButton) -> "image"
        v is Button -> "button"
        v is TextView -> "text"
        v is ImageView -> "image"
        v is ScrollView || v is HorizontalScrollView || v.isNamed("NestedScrollView", "RecyclerView", "ListView", "ViewPager", "ViewPager2") -> "scroll"
        v is ViewGroup && v.hasOnClickListeners() -> "button"
        else -> "view"
    }

    private fun compoundName(v: View) = when { isSwitch(v) -> "Switch"; v is CheckBox -> "CheckBox"; else -> "RadioButton" }

    // ---- size and margin ----

    private fun size(node: TreeNode, v: View) {
        val lp = v.layoutParams ?: return
        val weight = (lp as? LinearLayout.LayoutParams)?.weight ?: 0f
        val parentRow = (v.parent as? LinearLayout)?.orientation == LinearLayout.HORIZONTAL
        fun axis(name: String, value: Int, main: Boolean) {
            when {
                weight > 0f && main -> node.size[name] = "fill"
                value == ViewGroup.LayoutParams.MATCH_PARENT -> node.size[name] = "fill"
                value >= 0 -> node.size[name] = value / d
            }
        }
        axis("width", lp.width, parentRow)
        axis("height", lp.height, v.parent is LinearLayout && !parentRow)
        if (weight > 0f) node.size["grow"] = weight
        val minW = maxOf(v.minimumWidth, (v as? TextView)?.minWidth ?: 0)
        val minH = maxOf(v.minimumHeight, (v as? TextView)?.minHeight ?: 0)
        if (minW > 0) node.size["minWidth"] = minW / d
        if (minH > 0) node.size["minHeight"] = minH / d
        (lp as? ViewGroup.MarginLayoutParams)?.let { m ->
            if (m.leftMargin != 0 || m.topMargin != 0 || m.rightMargin != 0 || m.bottomMargin != 0) node.margin = floatArrayOf(m.topMargin / d, m.rightMargin / d, m.bottomMargin / d, m.leftMargin / d)
        }
        (lp as? LinearLayout.LayoutParams)?.gravity?.takeIf { it > 0 }?.let { g ->
            val (h, vert) = gravity(g, v.layoutDirection)
            (if (parentRow) vert else h)?.let { node.size["self"] = it }
        }
    }

    /** horizontal, vertical; null where the gravity says nothing for that axis */
    private fun gravity(g: Int, direction: Int): Pair<String?, String?> {
        val abs = Gravity.getAbsoluteGravity(g, direction)
        val h = when (abs and Gravity.HORIZONTAL_GRAVITY_MASK) { Gravity.CENTER_HORIZONTAL -> "center"; Gravity.RIGHT -> "end"; Gravity.LEFT -> "start"; else -> null }
        val v = when (abs and Gravity.VERTICAL_GRAVITY_MASK) { Gravity.CENTER_VERTICAL -> "center"; Gravity.BOTTOM -> "end"; Gravity.TOP -> "start"; else -> null }
        return h to v
    }

    // ---- layout ----

    private fun layout(node: TreeNode, v: ViewGroup, kids: List<Pair<View, TreeNode>>) {
        when {
            v is LinearLayout -> {
                val (h, vert) = gravity(v.gravity, v.layoutDirection)
                if (v.orientation == LinearLayout.HORIZONTAL) { node.direction = "row"; node.justify = h ?: "start"; node.align = vert ?: "start" }
                else { node.direction = "column"; node.justify = vert ?: "start"; node.align = h ?: "start" }
            }
            v is FrameLayout -> {
                val g = (kids[0].first.layoutParams as? FrameLayout.LayoutParams)?.gravity ?: -1
                val (h, vert) = if (g > 0) gravity(g, v.layoutDirection) else (null to null)
                node.direction = "column"; node.justify = vert ?: "start"; node.align = h ?: "start"
                pin(node, kids.drop(1).map { it.second })
            }
            else -> {
                node.inferred += "layout"
                when (val guess = layoutFromFrames(kids.map { it.second.frame!! })) {
                    is FrameLayoutGuess.Flow -> { node.direction = guess.direction; node.gap = guess.gap; kids.forEach { it.second.margin = null } }
                    FrameLayoutGuess.Layered -> pin(node, kids.drop(1).map { it.second })
                }
            }
        }
    }

    private fun pin(parent: TreeNode, children: List<TreeNode>) {
        val p = parent.frame ?: return
        for (c in children) c.frame?.let { f ->
            c.position = mapOf("top" to f[1] - p[1], "left" to f[0] - p[0])
            c.margin = null
            if (c.size["width"] == "fill") c.size["width"] = f[2]
            if (c.size["height"] == "fill") c.size["height"] = f[3]
        }
    }

    // ---- colours and shape ----

    private fun style(node: TreeNode, v: View) {
        v.background?.let { background(node, v, it) }
        if (v.isNamed("CardView", "MaterialCardView")) {
            (call(v, "getCardBackgroundColor") as? ColorStateList)?.let { node.style["background"] = hex(it.getColorForState(v.drawableState, it.defaultColor)) }
            (call(v, "getRadius") as? Float)?.takeIf { it > 0f }?.let { node.style["radius"] = it / d }
            val strokeWidth = (call(v, "getStrokeWidth") as? Int) ?: 0
            if (strokeWidth > 0) (call(v, "getStrokeColor") as? Int)?.let { node.style["borderWidth"] = strokeWidth / d; node.style["borderColor"] = hex(it) }
        }
        if (v.alpha < 1f) node.style["opacity"] = v.alpha
        if (v.elevation > 0f) node.miss("elevation")
        if (v.rotation != 0f) node.miss("rotation")
        if (v.scaleX != 1f || v.scaleY != 1f) node.miss("scale")
        if (v.translationX != 0f || v.translationY != 0f) node.miss("translation")
    }

    private fun background(node: TreeNode, v: View, drawable: Drawable) {
        var dr: Drawable? = drawable
        // Look through what only reacts to touch or state, to the thing that is drawn at rest.
        var hops = 0
        while (dr != null && hops++ < 6) {
            dr = when {
                dr is RippleDrawable -> (0 until dr.numberOfLayers).firstOrNull { dr!!.let { r -> (r as RippleDrawable).getId(it) != android.R.id.mask } }?.let { i -> (dr as RippleDrawable).getDrawable(i) }
                dr is DrawableContainer -> dr.current
                dr is InsetDrawable -> { node.miss("inset"); dr.drawable }
                dr is LayerDrawable && !plain(dr) -> {
                    val layers = (0 until dr.numberOfLayers).map { i -> (dr as LayerDrawable).getDrawable(i) }
                    val pick = layers.firstOrNull { it != null && plain(it) } ?: layers.firstOrNull()
                    repeat(layers.count { it != null && it !== pick }) { node.miss("layer") }
                    if (pick != null && !plain(pick) && pick !is LayerDrawable && pick !is InsetDrawable && pick !is DrawableContainer) { node.miss(pick.javaClass.simpleName); null } else pick
                }
                else -> break
            }
        }
        val tint = v.backgroundTintList
        when {
            dr == null -> {}
            dr is ColorDrawable -> if (dr.alpha > 0 && dr.color ushr 24 > 0) node.style["background"] = hex(dr.color)
            dr is GradientDrawable -> gradient(node, v, dr)
            dr.javaClass.simpleName == "MaterialShapeDrawable" -> {
                (call(dr, "getFillColor") as? ColorStateList)?.let { node.style["background"] = hex(it.getColorForState(v.drawableState, it.defaultColor)) }
                (call(dr, "getTopLeftCornerResolvedSize") as? Float)?.takeIf { it > 0f }?.let { node.style["radius"] = it / d }
                val w = (call(dr, "getStrokeWidth") as? Float) ?: 0f
                val c = call(dr, "getStrokeColor") as? ColorStateList
                if (w > 0f && c != null) { node.style["borderWidth"] = w / d; node.style["borderColor"] = hex(c.getColorForState(v.drawableState, c.defaultColor)) }
            }
            else -> node.miss(dr.javaClass.simpleName.ifEmpty { "drawable" })
        }
        if (tint != null && node.style["background"] != null) node.style["background"] = hex(tint.getColorForState(v.drawableState, tint.defaultColor))
    }

    private fun plain(dr: Drawable) = dr is ColorDrawable || dr is GradientDrawable || dr.javaClass.simpleName == "MaterialShapeDrawable"

    private fun gradient(node: TreeNode, v: View, g: GradientDrawable) {
        val color = g.color
        if (color != null) hex(color.getColorForState(v.drawableState, color.defaultColor)).let { if (!it.endsWith("00") || it.length == 7) node.style["background"] = it }
        else if (g.colors != null) node.miss("gradient")
        if (g.shape == GradientDrawable.OVAL) node.style["radius"] = minOf(v.width, v.height) / d / 2f
        else {
            val radii = runCatching { g.cornerRadii }.getOrNull()
            if (radii != null && radii.size == 8) {
                val four = floatArrayOf(radii[0] / d, radii[2] / d, radii[4] / d, radii[6] / d)
                if (four.all { it == four[0] }) { if (four[0] > 0f) node.style["radius"] = four[0] } else node.style["radius"] = four
            } else if (g.cornerRadius > 0f) node.style["radius"] = g.cornerRadius / d
        }
        // A shape's stroke has no public getter.
        val stroke = runCatching {
            val state = GradientDrawable::class.java.getDeclaredField("mGradientState").apply { isAccessible = true }.get(g)!!
            val width = state.javaClass.getDeclaredField("mStrokeWidth").apply { isAccessible = true }.getInt(state)
            val colors = state.javaClass.getDeclaredField("mStrokeColors").apply { isAccessible = true }.get(state) as? ColorStateList
            width to colors
        }.getOrNull()
        when {
            stroke == null -> node.inferred += "style"
            stroke.first > 0 && stroke.second != null -> { node.style["borderWidth"] = stroke.first / d; node.style["borderColor"] = hex(stroke.second!!.getColorForState(v.drawableState, stroke.second!!.defaultColor)) }
        }
    }

    // ---- type ----

    private fun font(node: TreeNode, v: TextView) {
        val size = v.textSize / sd
        node.font["size"] = size
        val tf = v.typeface
        node.font["weight"] = when {
            tf == null -> 400
            Build.VERSION.SDK_INT >= 28 -> tf.weight
            tf.isBold -> 700
            else -> 400
        }
        // A TextView's box is taller than its line height (font padding): what follows starts below the box.
        val box = if (v.lineCount > 0) (v.height - v.compoundPaddingTop - v.compoundPaddingBottom).toFloat() / v.lineCount else 0f
        node.font["lineHeight"] = (if (box >= v.lineHeight && box <= v.lineHeight * 1.5f) box else v.lineHeight.toFloat()) / d
        if (v.letterSpacing != 0f) node.font["letterSpacing"] = v.letterSpacing * size
        if (Build.VERSION.SDK_INT >= 34) tf?.systemFontFamilyName?.takeIf { it.isNotBlank() }?.let { node.font["family"] = it }
        val h = Gravity.getAbsoluteGravity(v.gravity, v.layoutDirection) and Gravity.HORIZONTAL_GRAVITY_MASK
        val rtl = v.layoutDirection == View.LAYOUT_DIRECTION_RTL
        when {
            v.textAlignment == View.TEXT_ALIGNMENT_CENTER || h == Gravity.CENTER_HORIZONTAL -> "center"
            v.textAlignment == View.TEXT_ALIGNMENT_TEXT_END || v.textAlignment == View.TEXT_ALIGNMENT_VIEW_END -> if (rtl) null else "right"
            h == Gravity.RIGHT -> "right"
            else -> null
        }?.let { node.font["align"] = it }
        node.font["color"] = hex(v.currentTextColor)
        if (v.paintFlags and Paint.UNDERLINE_TEXT_FLAG != 0) node.font["decoration"] = "underline"
        else if (v.paintFlags and Paint.STRIKE_THRU_TEXT_FLAG != 0) node.font["decoration"] = "line-through"
    }
}

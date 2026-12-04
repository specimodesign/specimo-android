package design.specimo.snapshot

import org.json.JSONArray
import org.json.JSONObject

/** A JSON value as text with sorted keys and whole numbers without a fraction, so two trees can be compared. */
internal fun canon(v: Any?): String = when (v) {
    is JSONObject -> v.keys().asSequence().sorted().joinToString(",", "{", "}") { "\"$it\":${canon(v.get(it))}" }
    is JSONArray -> (0 until v.length()).joinToString(",", "[", "]") { canon(v.get(it)) }
    is Number -> if (v.toDouble() == Math.rint(v.toDouble())) v.toLong().toString() else v.toDouble().toString()
    is String -> JSONObject.quote(v)
    else -> v.toString()
}

/** The tree without `frame` (frames depend on font metrics; everything else is what the code set). */
internal fun withoutFrames(o: JSONObject): JSONObject {
    val out = JSONObject()
    for (k in o.keys()) {
        if (k == "frame") continue
        val v = o.get(k)
        out.put(k, if (k == "children") JSONArray().also { a -> v as JSONArray; for (i in 0 until v.length()) a.put(withoutFrames(v.getJSONObject(i))) } else v)
    }
    return out
}

internal fun resource(name: String): String = checkNotNull(TreeNode::class.java.classLoader!!.getResource(name)) { "missing test resource $name" }.readText()

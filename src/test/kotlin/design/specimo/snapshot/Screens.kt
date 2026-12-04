package design.specimo.snapshot

import android.content.Context
import android.graphics.Color as AColor
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Space
import android.widget.TextView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// The reference card of E15 phase 2, once as composables and once as views. What it sets is what the readers must
// report: src/test/resources/fixtures-android-compose-tree.json and fixtures-android-views-tree.json.
@Composable
fun PrimaryButton(title: String, modifier: Modifier = Modifier) {
  Button(onClick = {}, modifier = modifier, shape = RoundedCornerShape(8.dp), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF3355FF), contentColor = Color.White), contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp)) {
    Text(title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
  }
}

@Composable
fun ComposeScreen() {
  Box(Modifier.fillMaxSize().background(Color.White)) { ComposeCard() }
}

@Composable
fun ComposeCard() {
  Column(
    verticalArrangement = Arrangement.spacedBy(12.dp),
    modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 40.dp).fillMaxWidth().testTag("event-card")
      .clip(RoundedCornerShape(12.dp)).background(Color(0xFFF4F1EA)).border(BorderStroke(1.dp, Color(0xFFD9D4C7)), RoundedCornerShape(12.dp)).padding(16.dp),
  ) {
    Text("Jazz night", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Color(0xFF1B1B1F))
    Text("Piec Art, 20:00", fontSize = 15.sp, color = Color(0xFF5B5B66))
    Row(horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
      Text("From 40 zł", fontSize = 15.sp)
      PrimaryButton("Buy ticket", Modifier.testTag("buy@button:primary"))
    }
  }
}

fun viewsScreen(c: Context): View {
  fun dp(v: Int) = (v * c.resources.displayMetrics.density).toInt()
  fun label(t: String, size: Float, color: Int, bold: Boolean = false) = TextView(c).apply { text = t; setTextSize(TypedValue.COMPLEX_UNIT_SP, size); setTextColor(color); if (bold) typeface = Typeface.DEFAULT_BOLD }
  val row = LinearLayout(c).apply {
    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
    addView(label("From 40 zł", 15f, AColor.BLACK))
    addView(Space(c), LinearLayout.LayoutParams(0, 0, 1f))
    addView(Button(c).apply {
      text = "Buy ticket"; setTextColor(AColor.WHITE); setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f); isAllCaps = false; tag = "buy@button:primary"
      background = GradientDrawable().apply { setColor(0xFF3355FF.toInt()); cornerRadius = dp(8).toFloat() }
      setPadding(dp(20), dp(12), dp(20), dp(12))
    })
  }
  val card = LinearLayout(c).apply {
    orientation = LinearLayout.VERTICAL; tag = "event-card"
    setPadding(dp(16), dp(16), dp(16), dp(16))
    background = GradientDrawable().apply { setColor(0xFFF4F1EA.toInt()); cornerRadius = dp(12).toFloat(); setStroke(dp(1), 0xFFD9D4C7.toInt()) }
    addView(label("Jazz night", 22f, 0xFF1B1B1F.toInt(), true))
    addView(label("Piec Art, 20:00", 15f, 0xFF5B5B66.toInt()), LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })
    addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })
  }
  return LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(AColor.WHITE); setPadding(dp(24), dp(40), dp(24), 0); addView(card, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)) }
}

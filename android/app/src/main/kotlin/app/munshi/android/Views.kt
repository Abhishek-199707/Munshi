// The few building blocks of the screens, from Android's own views.
package app.munshi.android

import android.app.Activity
import android.graphics.Typeface
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

fun Activity.dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

fun Activity.column(padding: Int = 0): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
    dp(padding).let { setPadding(it, it, it, it) }
}

fun Activity.row(): LinearLayout = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }

fun Activity.label(text: String, size: Float = 15f, bold: Boolean = false): TextView = TextView(this).apply {
    this.text = text
    textSize = size
    if (bold) setTypeface(typeface, Typeface.BOLD)
    layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(8) }
}

fun Activity.button(text: String, onClick: () -> Unit): Button = Button(this).apply {
    this.text = text
    isAllCaps = false
    setOnClickListener { onClick() }
}

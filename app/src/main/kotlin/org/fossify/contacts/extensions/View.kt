package org.fossify.contacts.extensions

import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.view.View
import android.widget.ImageView
import android.widget.TextView

// Solid-fill pill buttons invert to an outline on press so elders get the same visible touch
// feedback everywhere - mandated by ~/Downloads/shared-app-spec/01-button-press-feedback.md for
// every solid-color pill/action button. The fill color here is only known at runtime (e.g. the
// emergency pill's red, or a themed primary color), so this is built in code rather than as a
// static XML selector. Same technique/shape (20dp corner radius, matching this app's existing
// emergency_pill_background) as the sibling Phone app's extensions/View.kt setupInvertingPillButton().
fun setupInvertingPillButton(button: View, icon: ImageView, label: TextView, fillColor: Int, contrastColor: Int) {
    val density = button.resources.displayMetrics.density
    fun pill(fillArg: Int, strokeArg: Int?) = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = 20 * density
        setColor(fillArg)
        if (strokeArg != null) {
            setStroke((2 * density).toInt(), strokeArg)
        }
    }

    button.background = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_pressed), pill(contrastColor, fillColor))
        addState(intArrayOf(), pill(fillColor, null))
    }

    val contentColors = ColorStateList(
        arrayOf(intArrayOf(android.R.attr.state_pressed), intArrayOf()),
        intArrayOf(fillColor, contrastColor)
    )
    icon.imageTintList = contentColors
    label.setTextColor(contentColors)
}

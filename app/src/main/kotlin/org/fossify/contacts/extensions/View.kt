package org.fossify.contacts.extensions

import android.content.res.ColorStateList
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.widget.NestedScrollView
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.doAfterTextChanged

// Solid-fill pill buttons invert to an outline on press so elders get the same visible touch
// feedback everywhere, on every solid-color pill/action button. The fill color here is only known at runtime (e.g. the
// emergency pill's red, or a themed primary color), so this is built in code rather than as a
// static XML selector. Same technique/shape as the sibling Phone app's
// extensions/View.kt setupInvertingPillButton().
fun setupInvertingPillButton(
    button: View,
    icon: ImageView,
    label: TextView,
    fillColor: Int,
    contrastColor: Int,
    cornerRadiusDp: Float = 20f
) {
    val density = button.resources.displayMetrics.density
    fun pill(fillArg: Int, strokeArg: Int?) = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = cornerRadiusDp * density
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

// Suite-wide rule: the line being typed always stays a fixed distance clear of the keyboard.
// Without this, a field that grows - a note wrapping onto its second line, say - pushes the
// caret down under the keyboard and the writer loses sight of their own words. Scrolling back
// up by hand every line or two is exactly the fiddly correction this suite exists to remove.
//
// Deliberately NOT built on requestRectangleOnScreen: ScrollView's own version of that measures
// the visible area as its full height and ignores its bottom padding, so on an edge-to-edge
// screen - where the keyboard overlays the scroll container rather than shrinking it - it
// decides the caret is already visible and never scrolls. The maths below asks how much of the
// container the keyboard actually covers, which is right either way.
private fun ViewGroup.revealTypedLine(keepClearPx: Int) {
    val focused = findFocus() as? EditText ?: return
    val textLayout = focused.layout ?: return
    val line = textLayout.getLineForOffset(focused.selectionEnd.coerceAtLeast(0))

    val caretLine = Rect(
        0,
        textLayout.getLineTop(line) + focused.totalPaddingTop,
        focused.width,
        textLayout.getLineBottom(line) + focused.totalPaddingTop
    )
    offsetDescendantRectToMyCoords(focused, caretLine)

    // how far up the keyboard reaches into this container, whether it resized the window or is
    // simply drawn over the top of it
    val imeInset = ViewCompat.getRootWindowInsets(this)
        ?.getInsets(WindowInsetsCompat.Type.ime())?.bottom ?: 0
    val onScreen = IntArray(2)
    getLocationInWindow(onScreen)
    val coveredByKeyboard = (onScreen[1] + height - (rootView.height - imeInset)).coerceAtLeast(0)

    val viewportTop = scrollY
    val viewportBottom = scrollY + height - maxOf(paddingBottom, coveredByKeyboard)

    val below = caretLine.bottom + keepClearPx - viewportBottom
    val above = caretLine.top - keepClearPx - viewportTop
    when {
        below > 0 -> smoothScrollVerticallyBy(below)
        above < 0 -> smoothScrollVerticallyBy(above)
    }
}

// ScrollView and NestedScrollView each have their own smoothScrollBy with no shared interface
private fun ViewGroup.smoothScrollVerticallyBy(dy: Int) = when (this) {
    is ScrollView -> smoothScrollBy(0, dy)
    is NestedScrollView -> smoothScrollBy(0, dy)
    else -> scrollBy(0, dy)
}

// Installs the rule on a scrolling screen: call it once, on the scroll container, after its
// fields exist. Every EditText beneath it reports caret movement, and the container itself
// reports being resized - the keyboard opening, a field growing a line, a header collapsing all
// land after the keystroke that caused them, so reacting to the keystroke alone is not enough.
fun ViewGroup.keepTypedLineClearOfKeyboard(keepClearPx: Int) {
    forEachEditText { field ->
        field.doAfterTextChanged { post { revealTypedLine(keepClearPx) } }

        // chained rather than assigned: the screen may already own a focus listener of its own
        val existingFocusListener = field.onFocusChangeListener
        field.setOnFocusChangeListener { view, hasFocus ->
            existingFocusListener?.onFocusChange(view, hasFocus)
            if (hasFocus) {
                post { revealTypedLine(keepClearPx) }
            }
        }
    }

    addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> post { revealTypedLine(keepClearPx) } }
}

private fun View.forEachEditText(action: (EditText) -> Unit) {
    when (this) {
        is EditText -> action(this)
        is ViewGroup -> (0 until childCount).forEach { getChildAt(it).forEachEditText(action) }
    }
}

// The outline half of the same pattern, for buttons that rest as an outline and fill on press
// (Cancel next to a filled Save). Resting = transparent fill + colored border and content;
// pressed = solid fill with the contrast color as content, i.e. the exact inverse of the above.
fun setupInvertingOutlineButton(
    button: View,
    icon: ImageView,
    label: TextView,
    outlineColor: Int,
    contrastColor: Int,
    cornerRadiusDp: Float = 20f
) {
    val density = button.resources.displayMetrics.density
    fun pill(fillArg: Int) = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = cornerRadiusDp * density
        setColor(fillArg)
        setStroke((2 * density).toInt(), outlineColor)
    }

    button.background = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_pressed), pill(outlineColor))
        addState(intArrayOf(), pill(android.graphics.Color.TRANSPARENT))
    }

    val contentColors = ColorStateList(
        arrayOf(intArrayOf(android.R.attr.state_pressed), intArrayOf()),
        intArrayOf(contrastColor, outlineColor)
    )
    icon.imageTintList = contentColors
    label.setTextColor(contentColors)
}

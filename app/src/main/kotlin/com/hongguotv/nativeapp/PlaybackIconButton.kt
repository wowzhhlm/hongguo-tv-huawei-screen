// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.widget.TextView

/** Icon-only transport control; text remains the accessible action name. */
internal class PlaybackIconButton(context: Context, private val action: String) : TextView(context) {
    init {
        id = generateViewId()
        isFocusable = true
        isFocusableInTouchMode = true
        isClickable = true
        setOnFocusChangeListener { _, _ -> paintFocus() }
        paintFocus()
    }
    private fun paintFocus() {
        background = TvStyle.shape(context, Color.TRANSPARENT,
            if (hasFocus()) TvStyle.text else Color.TRANSPARENT, radius = 12)
        invalidate()
    }
    override fun onTextChanged(text: CharSequence?, start: Int, lengthBefore: Int, lengthAfter: Int) {
        super.onTextChanged(text, start, lengthBefore, lengthAfter)
        contentDescription = text
        invalidate()
    }
    override fun onDraw(canvas: Canvas) {
        // 「选集」「倍速」用文字，遥控器上比图标更容易一眼认出。
        if (action == "speed" || action == "episodes") {
            val label =
                if (action == "speed") text.toString().substringAfterLast(' ') else text.toString()
            val pen = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = TvStyle.text
                // 两字标签留出左右边距，三字以上（如 倍速 1.5× 的标签部分）自动缩字号。
                textSize = (if (label.length <= 2) 22 else 20) * resources.displayMetrics.scaledDensity
                typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
                textAlign = android.graphics.Paint.Align.CENTER
            }
            canvas.drawText(label, width / 2f, height / 2f - (pen.ascent() + pen.descent()) / 2f, pen)
            return
        }
        val kind = when (action) {
            "transport-play" -> if (text.toString() == "暂停") 11 else 10
            "episodes" -> 1
            "danmaku" -> 13
            "comments" -> 14
            else -> 4
        }
        val size = (28 * resources.displayMetrics.density).toInt()
        TvGlyph(kind, size, TvStyle.text).apply {
            setBounds((width - size) / 2, (height - size) / 2, (width + size) / 2, (height + size) / 2)
            draw(canvas)
        }
    }
}

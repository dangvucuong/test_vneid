package com.rs.ca2.sample

import android.content.Context
import android.text.InputType
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

internal class Form(context: Context) {
    val root = ScrollView(context)
    private val column = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        val pad = dp(context, 16)
        setPadding(pad, pad, pad, pad)
    }
    private val fields = linkedMapOf<String, EditText>()

    init {
        root.addView(column)
    }

    fun heading(text: String) {
        add(TextView(column.context).apply {
            this.text = text
            textSize = 18f
        })
    }

    fun note(text: String): TextView {
        val view = TextView(column.context).apply { this.text = text }
        add(view)
        return view
    }

    fun field(key: String, label: String, value: String = "", password: Boolean = false, lines: Int = 1): EditText {
        add(TextView(column.context).apply { text = label })
        val input = EditText(column.context).apply {
            setText(value)
            hint = label
            if (password) {
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            } else if (lines > 1) {
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                minLines = lines
                setLines(lines)
            } else {
                inputType = InputType.TYPE_CLASS_TEXT
            }
        }
        fields[key] = input
        add(input)
        return input
    }

    fun check(label: String, checked: Boolean = true): CheckBox {
        val box = CheckBox(column.context).apply {
            text = label
            isChecked = checked
        }
        add(box)
        return box
    }

    fun addView(view: View) {
        add(view)
    }

    fun button(label: String, onClick: () -> Unit): Button {
        val button = Button(column.context).apply {
            text = label
            setOnClickListener { onClick() }
        }
        add(button)
        return button
    }

    fun text(key: String): String = fields.getValue(key).text?.toString()?.trim().orEmpty()

    fun raw(key: String): String = fields.getValue(key).text?.toString().orEmpty()

    fun set(key: String, value: String) {
        fields.getValue(key).setText(value)
    }

    fun snapshot(): Map<String, String> {
        return fields.mapValues { it.value.text?.toString()?.trim().orEmpty() }
    }

    fun scrollToTop() {
        root.scrollTo(0, 0)
    }

    private fun add(view: View) {
        val params = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        )
        params.topMargin = dp(column.context, 8)
        column.addView(view, params)
    }

    private fun dp(context: Context, value: Int): Int {
        return (value * context.resources.displayMetrics.density).toInt()
    }
}

package com.elena.pdfviewer

import android.content.Context
import android.graphics.Paint
import android.graphics.Typeface

/** Fon yang dibundel (Liberation) supaya pratonton di skrin sama dengan teks dalam PDF. */
object Fonts {
    val families = listOf("Sans", "Serif", "Mono")
    private val prefixes = listOf("sans", "serif", "mono")
    private val cache = HashMap<String, Typeface>()

    fun assetPath(family: Int, bold: Boolean, italic: Boolean): String {
        val style = when {
            bold && italic -> "bolditalic"
            bold -> "bold"
            italic -> "italic"
            else -> "regular"
        }
        return "fonts/${prefixes[family.coerceIn(0, 2)]}-$style.ttf"
    }

    fun typeface(ctx: Context, family: Int, bold: Boolean, italic: Boolean): Typeface {
        val path = assetPath(family, bold, italic)
        synchronized(cache) {
            return cache.getOrPut(path) {
                try {
                    Typeface.createFromAsset(ctx.applicationContext.assets, path)
                } catch (e: Exception) {
                    Typeface.DEFAULT
                }
            }
        }
    }

    fun paint(ctx: Context, family: Int, bold: Boolean, italic: Boolean, size: Float): Paint {
        return Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = typeface(ctx, family, bold, italic)
            textSize = size
        }
    }
}

package io.github.ppigazzini.r47zen.render

import android.graphics.Paint
import io.github.ppigazzini.r47zen.core.geometry.StrokeCap
import io.github.ppigazzini.r47zen.core.geometry.TextAlign

// The spec's own types as Android's, at the one place a painter needs them.

internal fun TextAlign.toPaintAlign(): Paint.Align = when (this) {
    TextAlign.LEFT -> Paint.Align.LEFT
    TextAlign.CENTER -> Paint.Align.CENTER
    TextAlign.RIGHT -> Paint.Align.RIGHT
}

internal fun StrokeCap.toPaintCap(): Paint.Cap = when (this) {
    StrokeCap.BUTT -> Paint.Cap.BUTT
    StrokeCap.ROUND -> Paint.Cap.ROUND
    StrokeCap.SQUARE -> Paint.Cap.SQUARE
}

internal fun Paint.Align.toTextAlign(): TextAlign = when (this) {
    Paint.Align.LEFT -> TextAlign.LEFT
    Paint.Align.CENTER -> TextAlign.CENTER
    Paint.Align.RIGHT -> TextAlign.RIGHT
}

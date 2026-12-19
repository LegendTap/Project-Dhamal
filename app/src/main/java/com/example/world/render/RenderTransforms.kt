package com.example.world.render

import kotlin.math.cos
import kotlin.math.sin

/** Shared 4x4 column-major transform matrix helpers for Filament world & train entities. */
internal object RenderTransforms {
    fun setTranslation(out: FloatArray, x: Float, y: Float, z: Float) {
        out[0] = 1f; out[1] = 0f; out[2] = 0f; out[3] = 0f
        out[4] = 0f; out[5] = 1f; out[6] = 0f; out[7] = 0f
        out[8] = 0f; out[9] = 0f; out[10] = 1f; out[11] = 0f
        out[12] = x; out[13] = y; out[14] = z; out[15] = 1f
    }

    fun setYawTranslation(out: FloatArray, x: Float, y: Float, z: Float, yawRad: Float) {
        val c = cos(yawRad); val s = sin(yawRad)
        out[0] = c; out[1] = 0f; out[2] = -s; out[3] = 0f
        out[4] = 0f; out[5] = 1f; out[6] = 0f; out[7] = 0f
        out[8] = s; out[9] = 0f; out[10] = c; out[11] = 0f
        out[12] = x; out[13] = y; out[14] = z; out[15] = 1f
    }

    fun setPivotScaleYawTranslation(
        out: FloatArray, tx: Float, ty: Float, tz: Float, rotY: Float, scale: Float,
        pivotX: Float, pivotY: Float, pivotZ: Float
    ) {
        val cs = cos(rotY) * scale; val sn = sin(rotY) * scale
        out[0] = cs; out[1] = 0f; out[2] = -sn; out[3] = 0f
        out[4] = 0f; out[5] = scale; out[6] = 0f; out[7] = 0f
        out[8] = sn; out[9] = 0f; out[10] = cs; out[11] = 0f
        out[12] = tx + cs * pivotX + sn * pivotZ
        out[13] = ty + scale * pivotY
        out[14] = tz - sn * pivotX + cs * pivotZ
        out[15] = 1f
    }
}

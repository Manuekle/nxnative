package io.github.nxnative.pad.ui

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import io.github.nxnative.pad.model.Side
import io.github.nxnative.pad.model.tr

/**
 * What the controller is made of: its shells, rails and accents, its keys (resting and pressed), its sticks, the player lights and the
 * status text. "Wii" is light and glossy, with sky-blue presses; the Joy-Con colours keep dark keys, as the real ones have. The iPhone
 * app's PadTheme.swift.
 */
@Immutable
data class PadTheme(
    val id: String, private val english: String,
    /** A light theme: the striped Wii background around the shells and the status on a white card. */
    val light: Boolean,
    private val leftBody: Brush, private val rightBody: Brush, val bodyEdge: Color, private val leftRail: Color, private val rightRail: Color,
    private val leftAccent: Color, private val rightAccent: Color,
    val key: Brush, val keyEdge: Color, val keyPressed: Brush, val keyPressedEdge: Color, val label: Color, val labelPressed: Color,
    val well: Brush, val wellEdge: Color, val knob: Brush, val led: Color, val backdrop: Color, val statusText: Color, val statusMuted: Color,
    val swatch: Pair<Color, Color>,
) {
    val name get() = tr(english)

    fun body(side: Side) = if (side == Side.LEFT) leftBody else rightBody
    fun rail(side: Side) = if (side == Side.LEFT) leftRail else rightRail
    fun accent(side: Side) = if (side == Side.LEFT) leftAccent else rightAccent

    companion object {
        /** The Wii Menu's: pearl shells, sky-blue rails, white glossy keys that turn sky blue when pressed. */
        private val wii = vertical(Color.White, hex(0xEEF1F4), hex(0xE2E6EA)).let { pearl ->
            PadTheme(
                "wii", "Wii", true, pearl, pearl, Wii.line.copy(alpha = 0.8f), Wii.blue, Wii.blue, Wii.blue, Wii.blue,
                key = vertical(Color.White, hex(0xFDFEFF), hex(0xE6EDF2)), keyEdge = Wii.buttonRim,
                keyPressed = vertical(hex(0x7FDCFC), hex(0x34BEED), hex(0x1AA9E2)), keyPressedEdge = Wii.primaryRim,
                label = Wii.textStrong, labelPressed = Color.White, well = vertical(hex(0xD3D9DF), hex(0xE8ECEF)), wellEdge = Wii.line,
                knob = vertical(Color.White, hex(0xE6EDF2)), led = Wii.blue, backdrop = hex(0xE9EAEC), statusText = Wii.textStrong, statusMuted = Wii.muted,
                swatch = Color.White to Wii.blue,
            )
        }

        /** A pair of real Joy-Con colours: coloured shells and rails, dark keys. */
        private fun joyCon(id: String, name: String, left: Long, right: Long, leftRail: Long, rightRail: Long, leftAccent: Long, rightAccent: Long, swatchRails: Boolean = false): PadTheme {
            val l = hex(left)
            val r = hex(right)
            return PadTheme(
                id, name, false, vertical(l.copy(alpha = 0.92f), l), vertical(r.copy(alpha = 0.92f), r), Color.White.copy(alpha = 0.06f), hex(leftRail), hex(rightRail), hex(leftAccent), hex(rightAccent),
                key = vertical(hex(0x2A2C31), hex(0x1C1D21)), keyEdge = Color.White.copy(alpha = 0.08f),
                keyPressed = vertical(hex(0x4A4D55), hex(0x3A3D44)), keyPressedEdge = Color.White.copy(alpha = 0.25f),
                label = hex(0xC9CBD1), labelPressed = Color.White, well = vertical(hex(0x111214), hex(0x17181B)), wellEdge = Color.Black.copy(alpha = 0.5f),
                knob = vertical(hex(0x2A2C31), hex(0x1C1D21)), led = hex(0x4ADE80), backdrop = hex(0x0D0E10),
                statusText = Color.White.copy(alpha = 0.88f), statusMuted = Color.White.copy(alpha = 0.5f),
                swatch = if (swatchRails) hex(leftRail) to hex(rightRail) else l to r,
            )
        }

        val all = listOf(
            wii,
            joyCon("pastel", "Pastel", 0x2D2F34, 0x2D2F34, 0xC9A7EB, 0x8EE3CF, 0xC9A7EB, 0x8EE3CF, swatchRails = true),
            joyCon("neon", "Neon blue and red", 0x0AB9E6, 0xFF3C28, 0x0890B4, 0xCC2E1E, 0x7FDDF5, 0xFF9A8C),
            joyCon("gray", "Gray", 0x828282, 0x828282, 0x6A6A6A, 0x6A6A6A, 0xD8D8D8, 0xD8D8D8),
            joyCon("purple", "Neon purple and orange", 0xB400E6, 0xFAA005, 0x8C00B4, 0xC87F00, 0xE38CFF, 0xFFD27F),
            joyCon("green", "Neon green and pink", 0x1EDC00, 0xFF3278, 0x16A800, 0xCC285F, 0x9CF58C, 0xFF9CBF),
        )

        fun named(id: String) = all.firstOrNull { it.id == id } ?: wii
    }
}

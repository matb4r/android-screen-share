package io.github.lanscreenshare.capture

internal data class CaptureSize(
    val width: Int,
    val height: Int,
) {
    companion object {
        private const val MAX_LONG_EDGE = 2304.0

        fun from(
            width: Int,
            height: Int,
        ): CaptureSize {
            val scale = minOf(1.0, MAX_LONG_EDGE / maxOf(width, height))
            return CaptureSize(even(width * scale), even(height * scale))
        }

        private fun even(value: Double): Int = (value.toInt() and -2).coerceAtLeast(2)
    }
}

package app.bookdock.android.model

import androidx.compose.ui.graphics.Color

data class MorandiPalette(
    val id: String,
    val lightBackground: Color,
    val lightForeground: Color,
    val darkBackground: Color,
    val darkForeground: Color,
) {
    fun background(dark: Boolean): Color = if (dark) darkBackground else lightBackground
    fun foreground(dark: Boolean): Color = if (dark) darkForeground else lightForeground

    companion object {
        // Exact RGB values mirrored from iOS MorandiPalette.swift.
        val all: List<MorandiPalette> = listOf(
            MorandiPalette(
                id = "stone",
                lightBackground = Color(0.90f, 0.89f, 0.87f),
                lightForeground = Color(0.27f, 0.25f, 0.23f),
                darkBackground = Color(0.18f, 0.17f, 0.16f),
                darkForeground = Color(0.90f, 0.89f, 0.87f),
            ),
            MorandiPalette(
                id = "sage",
                lightBackground = Color(0.85f, 0.93f, 0.89f),
                lightForeground = Color(0.12f, 0.36f, 0.27f),
                darkBackground = Color(0.11f, 0.24f, 0.19f),
                darkForeground = Color(0.82f, 0.94f, 0.88f),
            ),
            MorandiPalette(
                id = "slate",
                lightBackground = Color(0.88f, 0.90f, 0.93f),
                lightForeground = Color(0.22f, 0.27f, 0.34f),
                darkBackground = Color(0.15f, 0.18f, 0.23f),
                darkForeground = Color(0.88f, 0.91f, 0.95f),
            ),
            MorandiPalette(
                id = "amber",
                lightBackground = Color(0.96f, 0.91f, 0.80f),
                lightForeground = Color(0.48f, 0.29f, 0.08f),
                darkBackground = Color(0.27f, 0.19f, 0.09f),
                darkForeground = Color(0.96f, 0.88f, 0.72f),
            ),
            MorandiPalette(
                id = "rose",
                lightBackground = Color(0.96f, 0.88f, 0.90f),
                lightForeground = Color(0.50f, 0.16f, 0.24f),
                darkBackground = Color(0.29f, 0.13f, 0.17f),
                darkForeground = Color(0.96f, 0.84f, 0.87f),
            ),
            MorandiPalette(
                id = "teal",
                lightBackground = Color(0.84f, 0.93f, 0.92f),
                lightForeground = Color(0.11f, 0.37f, 0.36f),
                darkBackground = Color(0.10f, 0.24f, 0.24f),
                darkForeground = Color(0.81f, 0.94f, 0.93f),
            ),
            MorandiPalette(
                id = "sky",
                lightBackground = Color(0.86f, 0.92f, 0.96f),
                lightForeground = Color(0.12f, 0.33f, 0.48f),
                darkBackground = Color(0.11f, 0.21f, 0.30f),
                darkForeground = Color(0.84f, 0.92f, 0.97f),
            ),
            MorandiPalette(
                id = "violet",
                lightBackground = Color(0.91f, 0.89f, 0.96f),
                lightForeground = Color(0.33f, 0.21f, 0.52f),
                darkBackground = Color(0.21f, 0.15f, 0.31f),
                darkForeground = Color(0.89f, 0.86f, 0.97f),
            ),
            MorandiPalette(
                id = "orange",
                lightBackground = Color(0.97f, 0.89f, 0.83f),
                lightForeground = Color(0.52f, 0.24f, 0.10f),
                darkBackground = Color(0.29f, 0.17f, 0.11f),
                darkForeground = Color(0.97f, 0.86f, 0.78f),
            ),
            MorandiPalette(
                id = "zinc",
                lightBackground = Color(0.89f, 0.89f, 0.91f),
                lightForeground = Color(0.25f, 0.25f, 0.28f),
                darkBackground = Color(0.17f, 0.17f, 0.19f),
                darkForeground = Color(0.89f, 0.89f, 0.91f),
            ),
        )

        fun palette(key: String, customId: String? = null): MorandiPalette {
            if (!customId.isNullOrEmpty()) {
                all.firstOrNull { it.id == customId }?.let { return it }
            }
            var h = 0u
            for (i in 0 until key.length) {
                h = h * 31u + key[i].code.toUInt()
            }
            val index = (h % all.size.toUInt()).toInt()
            return all[index]
        }
    }
}

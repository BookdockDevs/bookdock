package app.bookdock.android.model

/**
 * Server cover derivative tiers (width caps in pixels), mirroring
 * `COVER_TIER_WIDTH` in apps/server/src/lib/cover.ts. Cover responses are
 * cached as immutable, so a tier's pixels never change in place.
 */
enum class CoverTier(val wire: String, val widthPx: Int, val decodeMaxPixels: Int) {
    SMALL("small", 240, 360),
    MEDIUM("medium", 480, 720),
    LARGE("large", 960, 1440),

    /** Original upload, used only for exports/downloads. */
    ORIGINAL("original", 0, 0);

    /**
     * Older servers ignore unknown `size` tiers and answer with the medium
     * derivative. Refuse to persist those bytes under a larger tier's disk key,
     * otherwise the low-resolution copy would outlive a server upgrade because
     * the cache key only tracks the cover version.
     */
    fun acceptsServerWidth(pixelWidth: Int): Boolean = this != LARGE || pixelWidth > MEDIUM.widthPx
}

typealias CoverPeek = (LibraryBookItem, CoverTier) -> ByteArray?
typealias CoverLoad = suspend (LibraryBookItem, CoverTier) -> ByteArray?

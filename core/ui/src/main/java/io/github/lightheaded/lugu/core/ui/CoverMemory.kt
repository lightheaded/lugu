package io.github.lightheaded.lugu.core.ui

/**
 * What the app has learned about the covers it drew, for as long as the process lives.
 *
 * A grid draws the cover before the book page asks for it. So the page can know the shape of
 * the picture at once, and does not have to move when the picture arrives.
 *
 * Used on the main thread only, by composables. It keeps the [max] covers used last.
 */
internal class CoverMemory(private val max: Int = 500) {

    private val ratios = object : LinkedHashMap<String, Float>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<String, Float>) = size > max
    }

    /** Notes the size of the picture at [url]. A picture with no size says nothing. */
    fun rememberShape(url: String, width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        ratios[coverKey(url)] = (width.toFloat() / height).coerceIn(MIN_RATIO, MAX_RATIO)
    }

    /** Width divided by height, or null for a cover that was not drawn yet. */
    fun ratioOf(url: String?): Float? = url?.let { ratios[coverKey(it)] }
}

/** The one memory that every cover in the app shares. */
internal val coverMemory = CoverMemory()

/**
 * What identifies the cover of an item, whatever size a screen asks for.
 *
 * The screens ask for the same address with different queries: `width=400` in a grid and
 * `width=600` on a page, and sometimes the version of the picture. The path is the item.
 */
internal fun coverKey(url: String): String = url.substringBefore('?')

/** A picture outside these is a banner or a strip, and a box that thin shows nothing. */
private const val MIN_RATIO = 0.4f
private const val MAX_RATIO = 2.5f

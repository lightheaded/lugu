package io.github.lightheaded.lugu.core.ui

import coil3.memory.MemoryCache

/**
 * What the app has learned about the covers it drew, for as long as the process lives.
 *
 * A grid draws the cover before the book page asks for it. So the page can know the shape of
 * the picture at once, and does not have to move when the picture arrives. It can also draw
 * the grid's picture until its own larger one is there.
 *
 * Used on the main thread only, by composables. It keeps the [max] covers used last.
 */
internal class CoverMemory(private val max: Int = 500) {

    /** A picture that Coil put in its memory cache, and how wide it is. */
    private data class Drawn(val key: MemoryCache.Key, val width: Int)

    private val pictures = object : LinkedHashMap<String, List<Drawn>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<String, List<Drawn>>) = size > max
    }

    private val ratios = object : LinkedHashMap<String, Float>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<String, Float>) = size > max
    }

    /** Notes the size of the picture at [url]. A picture with no size says nothing. */
    fun rememberShape(url: String, width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        ratios[coverKey(url)] = (width.toFloat() / height).coerceIn(MIN_RATIO, MAX_RATIO)
    }

    /**
     * Notes that the picture at [url] is in Coil's memory cache under [key].
     *
     * The key is the one that Coil answered with. It cannot be made from the address: a
     * downloaded cover is read from a file, and a cover that changed on the server gets its
     * version in the key.
     */
    fun rememberPicture(url: String, key: MemoryCache.Key, width: Int) {
        val others = pictures[coverKey(url)].orEmpty().filter { it.key != key }
        pictures[coverKey(url)] = (listOf(Drawn(key, width)) + others).take(PICTURES_PER_COVER)
    }

    /**
     * The picture to show for [url] while its own loads: the widest one of the same item, of
     * any size, that [isCached] says is still there. Null when there is none.
     */
    fun placeholderFor(url: String, isCached: (MemoryCache.Key) -> Boolean): MemoryCache.Key? =
        pictures[coverKey(url)].orEmpty().filter { isCached(it.key) }.maxByOrNull { it.width }?.key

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

/** Two sizes, and the same two after the cover changed. */
private const val PICTURES_PER_COVER = 4

/** A picture outside these is a banner or a strip, and a box that thin shows nothing. */
private const val MIN_RATIO = 0.4f
private const val MAX_RATIO = 2.5f

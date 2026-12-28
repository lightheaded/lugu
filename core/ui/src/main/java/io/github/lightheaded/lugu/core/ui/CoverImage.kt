package io.github.lightheaded.lugu.core.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Podcasts
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.crossfade

/** What the item is. It picks the glyph that stands in for a missing cover. */
enum class CoverKind { BOOK, PODCAST }

/**
 * The cover of an item, on every screen that draws one.
 *
 * While the picture loads, the space has a tone of the theme. [seed] picks the tone, so an
 * item keeps its tone on every screen: give the item id. When the load fails, or there is no
 * [url], a glyph for the [kind] of item stands on the same tone. Thus a cover that will not
 * come does not look like one that is on its way.
 *
 * [contentDescription] is null when the title stands beside the cover, because a screen reader
 * then says the title from the text. Give the title only when the cover is all that names the
 * item, or when it is a button of its own.
 *
 * The caller gives the size in [modifier]. The picture is cropped to fill it.
 */
@Composable
fun CoverImage(
    url: String?,
    seed: String,
    kind: CoverKind,
    shape: Shape,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
) = CoverPicture(url, seed, kind, shape, modifier, contentDescription)

/**
 * The cover in the shape the picture has, for the large surfaces.
 *
 * A jacket is often taller than wide, and a square cuts the title off it. [modifier] gives a
 * box of a fixed size, and the picture is fitted in it. The box never changes, so nothing
 * around it moves when the picture arrives. [pictureModifier] goes on the picture itself, for
 * a click that must follow its edges.
 *
 * Until the shape is known the picture is a square. It is known at once for a cover that any
 * screen has drawn before.
 */
@Composable
fun FittedCover(
    url: String?,
    seed: String,
    kind: CoverKind,
    shape: Shape,
    modifier: Modifier = Modifier,
    pictureModifier: Modifier = Modifier,
    contentDescription: String? = null,
) {
    var ratio by remember(url?.let(::coverKey)) { mutableFloatStateOf(coverMemory.ratioOf(url) ?: 1f) }
    Box(modifier, contentAlignment = Alignment.Center) {
        CoverPicture(
            url = url,
            seed = seed,
            kind = kind,
            shape = shape,
            modifier = Modifier.aspectRatio(ratio).then(pictureModifier),
            contentDescription = contentDescription,
            onLoaded = { ratio = coverMemory.ratioOf(url) ?: 1f },
        )
    }
}

/**
 * The shape of the cover of [itemId], width divided by height, to size a box before the
 * picture is there. A square when no screen has drawn the cover yet. It stays what it was at
 * first for as long as the caller is on screen, because a box that changes moves the page.
 */
@Composable
fun rememberCoverRatio(itemId: String, url: String?): Float =
    remember(itemId) { coverMemory.ratioOf(url) ?: 1f }

@Composable
private fun CoverPicture(
    url: String?,
    seed: String,
    kind: CoverKind,
    shape: Shape,
    modifier: Modifier,
    contentDescription: String?,
    onLoaded: () -> Unit = {},
) {
    val tone = coverTone(seed, MaterialTheme.colorScheme)
    var failed by remember(url) { mutableStateOf(false) }
    val context = LocalPlatformContext.current
    val request = remember(url, context) { url?.let { coverRequest(context, it) } }
    Box(
        modifier = modifier
            .clip(shape)
            .background(tone.container)
            .then(
                if (contentDescription == null) {
                    Modifier
                } else {
                    Modifier.semantics {
                        this.contentDescription = contentDescription
                        role = Role.Image
                    }
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (url == null || failed) {
            Icon(
                when (kind) {
                    CoverKind.BOOK -> Icons.AutoMirrored.Filled.MenuBook
                    CoverKind.PODCAST -> Icons.Default.Podcasts
                },
                contentDescription = null,
                tint = tone.glyph,
                modifier = Modifier.fillMaxSize(GLYPH_SHARE),
            )
        }
        if (url != null && request != null) {
            AsyncImage(
                model = request,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                onState = { state ->
                    // The error picture is the smaller one that was already on screen.
                    failed = state is AsyncImagePainter.State.Error && state.painter == null
                    if (state is AsyncImagePainter.State.Success) {
                        val image = state.result.image
                        coverMemory.rememberShape(url, image.width, image.height)
                        state.result.memoryCacheKey?.let { coverMemory.rememberPicture(url, it, image.width) }
                        onLoaded()
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/**
 * The request for the cover at [url].
 *
 * If any screen has the cover in memory, that picture is drawn at once and stays until the
 * right size is there. It also stays when the right size cannot load, which is what happens
 * with no signal. The new picture then takes its place with no fade, because the two are the
 * same picture. A cover that comes in from nothing keeps the fade of the app's loader.
 */
private fun coverRequest(context: PlatformContext, url: String): ImageRequest {
    val cache = SingletonImageLoader.get(context).memoryCache
    val key = coverMemory.placeholderFor(url) { cache?.get(it) != null }
    return ImageRequest.Builder(context)
        .data(url)
        .apply {
            if (key != null) {
                placeholderMemoryCacheKey(key)
                error(cache?.get(key)?.image)
                crossfade(false)
            }
        }
        .build()
}

/** The colour behind a cover, and the colour of a glyph that is readable on it. */
internal data class CoverTone(val container: Color, val glyph: Color)

/** The tone for [seed]: always the same one for the same item, in the colours of the theme. */
internal fun coverTone(seed: String, colors: ColorScheme): CoverTone = when (coverToneIndex(seed)) {
    0 -> CoverTone(colors.primaryContainer, colors.onPrimaryContainer)
    1 -> CoverTone(colors.secondaryContainer, colors.onSecondaryContainer)
    2 -> CoverTone(colors.tertiaryContainer, colors.onTertiaryContainer)
    else -> CoverTone(colors.surfaceVariant, colors.onSurfaceVariant)
}

/** `String.hashCode` is specified, so the tone survives a restart and an update. */
internal fun coverToneIndex(seed: String): Int = Math.floorMod(seed.hashCode(), TONE_COUNT)

internal const val TONE_COUNT = 4

/** How much of the cover the glyph takes, in each direction. */
private const val GLYPH_SHARE = 0.4f

package io.github.lightheaded.lugu.core.sync

import com.google.common.truth.Truth.assertThat
import io.github.lightheaded.lugu.core.model.ItemFacts
import org.junit.Test

/** The player's details view reads the year, the publisher and the genres from the stored payload. */
class ItemFactsTest {

    @Test
    fun `the facts come from the metadata of the stored payload`() {
        val raw = """
            {"id":"li_falls","media":{"metadata":{"title":"Lighthouse Falls","publishedYear":"2019",
            "publisher":"Harbour Press","genres":["Mystery"," ","Sea stories "]}}}
        """.trimIndent()

        assertThat(itemFactsOf(raw)).isEqualTo(
            ItemFacts(publishedYear = "2019", publisher = "Harbour Press", genres = listOf("Mystery", "Sea stories")),
        )
    }

    @Test
    fun `a missing, blank or broken payload gives no facts`() {
        assertThat(itemFactsOf(null)).isEqualTo(ItemFacts.NONE)
        assertThat(itemFactsOf("")).isEqualTo(ItemFacts.NONE)
        assertThat(itemFactsOf("{not json")).isEqualTo(ItemFacts.NONE)
        assertThat(itemFactsOf("""{"id":"li_falls","media":{"metadata":{"publisher":"  "}}}""")).isEqualTo(ItemFacts.NONE)
    }
}

package io.github.lightheaded.lugu.feature.library

import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** The box of the cover on a book page. It follows the picture up to a limit. */
class HeaderCoverHeightTest {

    @Test
    fun `a square cover keeps the size it always had`() {
        assertThat(headerCoverHeight(1f)).isEqualTo(140.dp)
    }

    @Test
    fun `a tall cover gets a taller box, and a very tall one stops at the limit`() {
        assertThat(headerCoverHeight(0.8f)).isEqualTo(175.dp)
        assertThat(headerCoverHeight(0.4f)).isEqualTo(210.dp)
    }

    @Test
    fun `a wide cover leaves no empty band`() {
        assertThat(headerCoverHeight(2f)).isEqualTo(70.dp)
    }
}

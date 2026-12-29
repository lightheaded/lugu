package io.github.lightheaded.lugu.core.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class StorageCapTextTest {
    private val gb = 1024L * 1024 * 1024

    @Test
    fun `any number of gigabytes is a cap`() {
        assertThat(StorageCapText.parse("33")).isEqualTo(33 * gb)
        assertThat(StorageCapText.parse(" 500 ")).isEqualTo(500 * gb)
        assertThat(StorageCapText.parse("2048")).isEqualTo(2048 * gb)
        assertThat(StorageCapText.parse("1.5")).isEqualTo(gb * 3 / 2)
        assertThat(StorageCapText.parse("1,5")).isEqualTo(gb * 3 / 2)
        assertThat(StorageCapText.parse("0.5")).isEqualTo(gb / 2)
    }

    @Test
    fun `what is no number or too small is refused`() {
        listOf("", " ", "abc", "-5", "1e9", "NaN", ".", "0", "0.4", "1.2.3").forEach {
            assertThat(StorageCapText.parse(it)).isNull()
        }
    }

    @Test
    fun `a very large number stays a cap above zero`() {
        assertThat(StorageCapText.parse("9".repeat(400))).isGreaterThan(1_000 * gb)
    }

    @Test
    fun `the text of a cap reads back as the same cap`() {
        listOf("72", "1.5", "0.75", "33.33", "10").forEach {
            val bytes = StorageCapText.parse(it)!!
            assertThat(StorageCapText.number(bytes)).isEqualTo(it)
        }
        assertThat(StorageCapText.label(8 * gb)).isEqualTo("8 GB")
    }

    @Test
    fun `an own number stands among the ready choices, once`() {
        assertThat(StorageCapText.choices(listOf(8 * gb, 32 * gb), 20 * gb))
            .containsExactly(8 * gb, 20 * gb, 32 * gb).inOrder()
        assertThat(StorageCapText.choices(listOf(8 * gb, 32 * gb), 8 * gb)).hasSize(2)
    }
}

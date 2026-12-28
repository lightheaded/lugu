package io.github.lightheaded.lugu.core.ui

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class CoverMemoryTest {

    private val memory = CoverMemory(max = 2)

    @Test
    fun `the page knows the shape that the grid learned`() {
        memory.rememberShape("$SALT?width=400", 400, 600)

        assertThat(memory.ratioOf("$SALT?width=600&ts=17")).isWithin(0.001f).of(0.667f)
    }

    @Test
    fun `a cover that was not drawn has no shape`() {
        assertThat(memory.ratioOf(SALT)).isNull()
        assertThat(memory.ratioOf(null)).isNull()
    }

    @Test
    fun `a picture with no size teaches nothing, and a strip is held to a box that shows`() {
        memory.rememberShape(SALT, 0, 600)
        assertThat(memory.ratioOf(SALT)).isNull()

        memory.rememberShape(SALT, 10, 1000)
        assertThat(memory.ratioOf(SALT)).isEqualTo(0.4f)
    }

    @Test
    fun `the covers used last are the ones that stay`() {
        memory.rememberShape(SALT, 1, 1)
        memory.rememberShape(RAIN, 1, 1)
        memory.ratioOf(SALT)
        memory.rememberShape(TIDE, 1, 1)

        assertThat(memory.ratioOf(SALT)).isNotNull()
        assertThat(memory.ratioOf(RAIN)).isNull()
    }

    private companion object {
        const val SALT = "https://abs.example/api/items/li_salt/cover"
        const val RAIN = "https://abs.example/api/items/li_rain/cover"
        const val TIDE = "https://abs.example/api/items/li_tide/cover"
    }
}

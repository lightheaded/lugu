package io.github.lightheaded.lugu.core.sync

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class DownloadSettingsTest {

    @Test
    fun `the queue does not download by itself until somebody asks for it`() {
        assertThat(DownloadSettings().autoDownloadQueue).isFalse()
    }

    /** The files follow "Wi-Fi only", so the words promise no Wi-Fi when that is off. */
    @Test
    fun `the queue switch says so when mobile data can be used`() {
        assertThat(DownloadSettings(wifiOnly = true).autoDownloadQueueNote).doesNotContain("mobile data")
        assertThat(DownloadSettings(wifiOnly = false).autoDownloadQueueNote).contains("mobile data")
    }
}

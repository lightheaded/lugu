package io.github.lightheaded.lugu.core.download

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.scheduler.Requirements
import com.google.common.truth.Truth.assertThat
import org.junit.Test

@OptIn(UnstableApi::class)
class DownloadWaitTest {

    @Test
    fun `a metered connection waits for Wi-Fi, and no connection waits for a network`() {
        assertThat(DownloadWait.of(Requirements.NETWORK_UNMETERED)).isEqualTo(DownloadWait(wifi = true))
        assertThat(DownloadWait.of(Requirements.NETWORK or Requirements.NETWORK_UNMETERED))
            .isEqualTo(DownloadWait(network = true))
        assertThat(DownloadWait.of(0).line).isNull()
    }

    /** "Wi-Fi or power" was the fault: it named two causes when one of them held. */
    @Test
    fun `the words name only what holds`() {
        assertThat(DownloadWait.of(Requirements.NETWORK_UNMETERED).line).isEqualTo("Waiting for Wi-Fi")
        assertThat(DownloadWait.of(Requirements.DEVICE_CHARGING).line).isEqualTo("Waiting for a charger")
        assertThat(DownloadWait.of(Requirements.DEVICE_CHARGING or Requirements.NETWORK_UNMETERED).line)
            .isEqualTo("Waiting for Wi-Fi, charger")
    }
}

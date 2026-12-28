package io.github.lightheaded.lugu.core.download

import com.google.common.truth.Truth.assertThat
import io.github.lightheaded.lugu.core.sync.ActiveAccount
import java.io.IOException
import org.junit.Test

/** Which queue entries start a download pass, and which ones are left alone. */
class QueueDownloadRuleTest {

    private val account = account("server-1")
    private val other = account("server-2")

    private val book = QueueDownloadRule.key(account, "item-1", "")
    private val episode = QueueDownloadRule.key(account, "item-2", "episode-1")

    @Test
    fun `a new entry starts a pass, and a settled one does not`() {
        assertThat(QueueDownloadRule.fresh(setOf(book, episode), settled = setOf(book))).containsExactly(episode)
        assertThat(QueueDownloadRule.fresh(setOf(book, episode), settled = setOf(book, episode))).isEmpty()
    }

    /** The rule reads its own memory and not the downloads, so a removed one stays away. */
    @Test
    fun `an entry stays settled for as long as it is queued`() {
        val settled = QueueDownloadRule.retained(setOf(book), account, queued = setOf(book, episode))

        assertThat(settled).containsExactly(book)
    }

    @Test
    fun `an entry that left the queue counts as new when it comes back`() {
        val settled = QueueDownloadRule.retained(setOf(book, episode), account, queued = setOf(episode))

        assertThat(QueueDownloadRule.fresh(setOf(book, episode), settled)).containsExactly(book)
    }

    @Test
    fun `a look at one account's queue forgets nothing of another account`() {
        val elsewhere = QueueDownloadRule.key(other, "item-1", "")

        assertThat(QueueDownloadRule.retained(setOf(book, elsewhere), account, queued = emptySet()))
            .containsExactly(elsewhere)
    }

    @Test
    fun `two episodes of one podcast are two entries`() {
        assertThat(QueueDownloadRule.key(account, "item-2", "episode-2")).isNotEqualTo(episode)
    }

    @Test
    fun `only an answer that cannot change settles a refused entry`() {
        fun refused(refusal: DownloadRefusal) = QueueDownloadRule.isFinalRefusal(DownloadRefusedException(refusal))

        assertThat(refused(DownloadRefusal.NoAudioFiles)).isTrue()
        assertThat(refused(DownloadRefusal.TranscodeOnly(listOf("audio/x-ms-wma")))).isTrue()
        assertThat(refused(DownloadRefusal.OverStorageCap(usedBytes = 2, capBytes = 3, neededBytes = 2))).isFalse()
        assertThat(QueueDownloadRule.isFinalRefusal(IOException("reset"))).isFalse()
    }

    private fun account(serverId: String) = ActiveAccount(
        serverId = serverId,
        baseUrl = "https://abs.example",
        userId = "user-1",
        username = "listener",
        defaultLibraryId = null,
    )
}

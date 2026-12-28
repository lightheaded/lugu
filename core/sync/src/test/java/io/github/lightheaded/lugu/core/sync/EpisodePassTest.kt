package io.github.lightheaded.lugu.core.sync

import com.google.common.truth.Truth.assertThat
import io.github.lightheaded.lugu.core.api.AuthExpiredException
import java.io.IOException
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** A pass that leaves podcasts out must say so, or the list calls itself complete. */
class EpisodePassTest {

    private val asked = mutableListOf<String>()
    private val progress = mutableListOf<Int>()

    private suspend fun pass(vararg failures: Pair<String, Throwable>): Result<Int> = runCatching {
        fetchEachPodcast(listOf("a", "b", "c"), { done, _ -> progress += done }) { id ->
            asked += id
            failures.toMap()[id]?.let { Result.failure(it) } ?: Result.success(Unit)
        }
    }

    @Test
    fun `a pass that gets everything returns the count`() = runTest {
        assertThat(pass().getOrNull()).isEqualTo(3)
        assertThat(progress).containsExactly(1, 2, 3).inOrder()
    }

    @Test
    fun `one failure does not stop the rest, and is reported at the end`() = runTest {
        val failure = pass("a" to IOException("no route")).exceptionOrNull()
        assertThat(asked).containsExactly("a", "b", "c").inOrder()
        assertThat(failure).isInstanceOf(EpisodesMissingException::class.java)
        assertThat(failure).hasMessageThat()
            .isEqualTo("Some episodes are missing. 1 of 3 podcasts could not be fetched.")
    }

    @Test
    fun `a session that ended stops the pass and keeps its own type`() = runTest {
        val ended = AuthExpiredException("ended", AuthExpiredException.Reason.ENDED)
        assertThat(pass("b" to ended).exceptionOrNull()).isSameInstanceAs(ended)
        assertThat(asked).containsExactly("a", "b").inOrder()
    }

    @Test
    fun `a race in the sign-in does not stop the pass`() = runTest {
        val changed = AuthExpiredException("changed", AuthExpiredException.Reason.CHANGED)
        assertThat(pass("a" to changed).exceptionOrNull()).isInstanceOf(EpisodesMissingException::class.java)
        assertThat(asked).hasSize(3)
    }
}

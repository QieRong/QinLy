package com.qinly.music.playback

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 覆盖 P2 候选池熔断器：连续 2 次失败 → 跳过 60 秒 → 到期恢复。
 */
class YinyueCircuitBreakerTest {

    @Test
    fun consecutiveTwoFailuresTripsCircuitAndSkipsCandidate() = runBlocking {
        var nowMs = 1_000L
        val pool = CandidatePoolCircuitBreaker(
            candidates = listOf("node-a", "node-b"),
            failureThreshold = 2,
            cooldownMs = 60_000L,
            clock = { nowMs },
        )
        val attempts = mutableListOf<String>()

        // 第 1 次：node-a 失败(1)，node-b 成功
        val r1 = pool.resolve { node ->
            attempts += node
            if (node == "node-a") null else "https://b.example/1.mp3"
        }
        assertEquals("https://b.example/1.mp3", r1)
        assertFalse(pool.isSkipped("node-a"))

        // 第 2 次：node-a 连续第 2 次失败 → 触发 60s 熔断
        val r2 = pool.resolve { node ->
            attempts += node
            if (node == "node-a") null else "https://b.example/2.mp3"
        }
        assertEquals("https://b.example/2.mp3", r2)
        assertTrue(pool.isSkipped("node-a"))

        // 第 3 次：node-a 被跳过，直接命中 node-b
        val r3 = pool.resolve { node ->
            attempts += node
            "https://$node.example/3.mp3"
        }
        assertEquals("https://node-b.example/3.mp3", r3)
        assertEquals(listOf("node-a", "node-b", "node-a", "node-b", "node-b"), attempts)
    }

    @Test
    fun trippedCandidatesStaySkippedDuringCooldownWindow() = runBlocking {
        var nowMs = 10_000L
        val pool = CandidatePoolCircuitBreaker(
            candidates = listOf("node-a", "node-b"),
            failureThreshold = 2,
            cooldownMs = 60_000L,
            clock = { nowMs },
        )
        var calls = 0

        // 连续 2 次全失败，两个候选均进入 60s 熔断
        assertNull(pool.resolve { calls++; null })
        assertNull(pool.resolve { calls++; null })
        assertEquals(4, calls)

        // 熔断期内（59,999ms）全部跳过，0 次请求直接返回 null
        nowMs += 59_999L
        assertTrue(pool.isSkipped("node-a"))
        assertTrue(pool.isSkipped("node-b"))
        assertNull(pool.resolve { calls++; "https://unreachable.example/song.mp3" })
        assertEquals(4, calls)
    }

    @Test
    fun candidateRecoversAfterCooldownExpiresAndResetsOnSuccess() = runBlocking {
        var nowMs = 5_000L
        val pool = CandidatePoolCircuitBreaker(
            candidates = listOf("node-a", "node-b"),
            failureThreshold = 2,
            cooldownMs = 60_000L,
            clock = { nowMs },
        )
        val attempts = mutableListOf<String>()

        // node-a 连续 2 次失败进入熔断
        repeat(2) {
            pool.resolve { node ->
                attempts += node
                if (node == "node-a") null else "https://b.example/ok.mp3"
            }
        }
        assertTrue(pool.isSkipped("node-a"))

        // 满 60 秒到期自动恢复试探，node-a 恢复正常并重置失败计数
        nowMs += 60_000L
        val recovered = pool.resolve { node ->
            attempts += node
            "https://$node.example/recovered.mp3"
        }
        assertEquals("https://node-a.example/recovered.mp3", recovered)
        assertFalse(pool.isSkipped("node-a"))

        // 恢复成功后仅失败 1 次不会立刻熔断，仍需再次连续 2 次失败
        pool.resolve { node ->
            if (node == "node-a") null else "https://b.example/fallback.mp3"
        }
        assertFalse(pool.isSkipped("node-a"))
    }

    @Test
    fun disabledByDefaultAndReturnsNullImmediatelyWithoutBlocking() = runBlocking {
        assertFalse(YinyueSource.ENABLED)
        assertTrue("CHAIN 必须保持三条以内", YinyueSource.CHAIN.size <= 3)

        val startMs = System.currentTimeMillis()
        assertNull(YinyueSource.playUrl("kuwo:351583919", Quality.NORMAL))
        assertNull(YinyueSource.downloadUrl("kuwo:351583919", Quality.HIGH))
        assertNull(YinyueSource.kugouUrl("deadbeef"))
        val elapsedMs = System.currentTimeMillis() - startMs
        assertTrue("关闭开关时应立即返回，不应等待网络超时 (actual=${elapsedMs}ms)", elapsedMs < 500L)
    }
}

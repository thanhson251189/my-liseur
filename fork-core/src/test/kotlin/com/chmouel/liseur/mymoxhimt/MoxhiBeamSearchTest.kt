package com.chmouel.liseur.mymoxhimt

import kotlin.math.exp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MoxhiBeamSearchTest {

    @Test
    fun `log softmax probabilities sum to one`() {
        val probs = MoxhiBeamSearch.logSoftmax(floatArrayOf(1f, 2f, 3f, 4f))
        assertEquals(1.0, probs.sumOf { exp(it.toDouble()) }, 1e-5)
        assertTrue(probs[3] > probs[0])
    }

    @Test
    fun `log softmax survives large logits`() {
        val probs = MoxhiBeamSearch.logSoftmax(floatArrayOf(1000f, 1001f))
        assertEquals(1.0, probs.sumOf { exp(it.toDouble()) }, 1e-5)
    }

    @Test
    fun `topK returns the highest values first`() {
        assertEquals(listOf(2, 0, 3), MoxhiBeamSearch.topK(floatArrayOf(5f, 1f, 9f, 3f), 3))
    }

    @Test
    fun `expand keeps the best live beams and finishes on eos`() {
        // Vocab of 4 ids; eos is 3. Beam A loves token 0, beam B loves token 1.
        val live = listOf(MoxhiBeam(emptyList(), 0f))
        val logits = listOf(floatArrayOf(3f, 1f, 0f, -1f))
        val (nextLive, finished) = MoxhiBeamSearch.expand(live, logits, beamWidth = 2, eosId = 3)
        assertEquals(listOf(listOf(0), listOf(1)), nextLive.map { it.tokens })
        assertTrue(finished.isEmpty())
        assertTrue(nextLive[0].score > nextLive[1].score)
    }

    @Test
    fun `expanding toward eos finishes instead of extending`() {
        val live = listOf(MoxhiBeam(listOf(7), score = -2f))
        val logits = listOf(floatArrayOf(0f, 0f, 0f, 5f))
        val (nextLive, finished) = MoxhiBeamSearch.expand(live, logits, beamWidth = 2, eosId = 3)
        assertEquals(listOf(listOf(7)), finished.map { it.tokens })
        assertEquals(2, nextLive.size)
        assertTrue(nextLive.all { it.tokens.first() == 7 && it.tokens.size == 2 && it.tokens.last() != 3 })
        assertEquals(2, nextLive.map { it.tokens.last() }.toSet().size)
    }

    @Test
    fun `low-ranked eos outside global top beamWidth does not finish prematurely`() {
        val live = List(4) { MoxhiBeam(listOf(it + 1), score = -it * 0.1f) }
        val logits = List(4) { floatArrayOf(0f, 10f, -5f, -6f, -7f) }
        val (nextLive, finished) = MoxhiBeamSearch.expand(live, logits, beamWidth = 4, eosId = 0)
        assertTrue(finished.isEmpty())
        assertEquals(4, nextLive.size)
    }

    @Test
    fun `eos inside global top beamWidth finishes while keeping full live beam width`() {
        val live = List(4) { MoxhiBeam(listOf(it + 1), score = -it * 0.1f) }
        val logits = listOf(
            floatArrayOf(10f, 0f, -5f, -6f, -7f),
            floatArrayOf(-5f, 8f, -6f, -7f, -8f),
            floatArrayOf(-5f, 8f, -6f, -7f, -8f),
            floatArrayOf(-5f, 8f, -6f, -7f, -8f),
        )
        val (nextLive, finished) = MoxhiBeamSearch.expand(live, logits, beamWidth = 4, eosId = 0)
        assertEquals(listOf(listOf(1)), finished.map { it.tokens })
        assertEquals(4, nextLive.size)
    }

    @Test
    fun `best prefers the higher per token score`() {
        val short = MoxhiBeam(listOf(1), score = -1f)
        val long = MoxhiBeam(listOf(1, 2, 3, 4, 5, 6, 7, 8), score = -4f)
        assertEquals(short, MoxhiBeamSearch.best(listOf(long, short)))
        assertEquals(null, MoxhiBeamSearch.best(emptyList()))
    }

    @Test
    fun `finished hypotheses beat unfinished live beams even with lower normalized score`() {
        val finished = listOf(MoxhiBeam(listOf(1, 2), score = -3f))
        val live = listOf(MoxhiBeam(listOf(1), score = -0.1f))
        val chosen = MoxhiBeamSearch.best(finished.ifEmpty { live })
        assertEquals(finished.first(), chosen)
    }

    @Test
    fun `lengthPenalty of 1_0 favors longer higher-per-token hypotheses over 0_6`() {
        // short: -2.0 / 4^0.6 = -0.871, -2.0 / 4^1.0 = -0.500
        // long:  -4.8 / 10^0.6 = -1.206, -4.8 / 10^1.0 = -0.480
        val short = MoxhiBeam(List(3) { it + 1 }, score = -2.0f)
        val long = MoxhiBeam(List(9) { it + 1 }, score = -4.8f)
        assertEquals(short, MoxhiBeamSearch.best(listOf(short, long), lengthPenalty = 0.6f))
        assertEquals(long, MoxhiBeamSearch.best(listOf(short, long), lengthPenalty = 1.0f))
    }
}

package com.chmouel.liseur.mymoxhimt

/**
 * Beam search over one sentence's decoder logits, as the model author
 * prescribes (4 beams). Pure Kotlin: the caller supplies each live
 * beam's last-position logits and this keeps the search bookkeeping.
 */
internal data class MoxhiBeam(
    val tokens: List<Int>,
    /** Cumulative log probability of [tokens]. */
    val score: Float,
) {
    /** Score per token, so finished hypotheses of different lengths compare fairly. */
    fun normalizedScore(): Float =
        score / Math.pow((tokens.size + 1).toDouble(), ALPHA.toDouble()).toFloat()

    private companion object {
        const val ALPHA = 0.6f
    }
}

internal object MoxhiBeamSearch {
    /** Numerically stable log-softmax over [logits]. */
    fun logSoftmax(logits: FloatArray): FloatArray {
        val max = logits.max()
        var sum = 0.0
        for (value in logits) sum += Math.exp((value - max).toDouble())
        val logSum = Math.log(sum).toFloat()
        return FloatArray(logits.size) { logits[it] - max - logSum }
    }

    /** The [count] token ids with the highest values, best first. */
    fun topK(values: FloatArray, count: Int): List<Int> {
        val best = mutableListOf<Int>()
        for (index in values.indices) {
            if (best.size < count) {
                best.add(index)
            } else {
                var worstAt = 0
                for (at in 1 until best.size) {
                    if (values[best[at]] < values[best[worstAt]]) worstAt = at
                }
                if (values[index] > values[best[worstAt]]) best[worstAt] = index
            }
        }
        return best.sortedByDescending { values[it] }
    }

    /**
     * One step: extend every beam in [live] by its best tokens from
     * [logitsPerBeam] (same order as [live]), keeping the [beamWidth]
     * best live beams; extensions that emit [eosId] finish instead.
     */
    fun expand(
        live: List<MoxhiBeam>,
        logitsPerBeam: List<FloatArray>,
        beamWidth: Int,
        eosId: Int,
    ): Pair<List<MoxhiBeam>, List<MoxhiBeam>> {
        require(live.size == logitsPerBeam.size)
        val candidates = mutableListOf<MoxhiBeam>()
        val finished = mutableListOf<MoxhiBeam>()
        live.forEachIndexed { index, beam ->
            val logProbs = logSoftmax(logitsPerBeam[index])
            for (token in topK(logProbs, beamWidth)) {
                val extended = MoxhiBeam(beam.tokens, beam.score + logProbs[token])
                if (token == eosId) {
                    finished.add(extended)
                } else {
                    candidates.add(MoxhiBeam(beam.tokens + token, extended.score))
                }
            }
        }
        val nextLive = candidates.sortedByDescending { it.score }.take(beamWidth)
        return nextLive to finished
    }

    /** The best hypothesis by normalized score, or null when there is none. */
    fun best(hypotheses: List<MoxhiBeam>): MoxhiBeam? =
        hypotheses.maxByOrNull { it.normalizedScore() }
}

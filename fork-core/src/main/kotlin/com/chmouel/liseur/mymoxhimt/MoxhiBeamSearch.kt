package com.chmouel.liseur.mymoxhimt

/**
 * Beam search over one sentence's decoder logits, as the model author
 * prescribes (4 beams). Pure Kotlin: the caller supplies each live
 * beam's last-position logits and this keeps the search bookkeeping.
 */
data class MoxhiBeam(
    val tokens: List<Int>,
    /** Cumulative log probability of [tokens]. */
    val score: Float,
) {
    /** Score per token, so finished hypotheses of different lengths compare fairly. */
    fun normalizedScore(lengthPenalty: Float = DEFAULT_LENGTH_PENALTY): Float =
        score / Math.pow((tokens.size + 1).toDouble(), lengthPenalty.toDouble()).toFloat()

    companion object {
        const val DEFAULT_LENGTH_PENALTY = 0.6f
    }
}

object MoxhiBeamSearch {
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

    private data class Candidate(
        val tokens: List<Int>,
        val token: Int,
        val score: Float,
    )

    /**
     * One step: rank candidate extensions across all live beams globally and
     * keep the [beamWidth] best non-EOS live beams. An [eosId] extension only
     * finishes when it sits inside the global top [beamWidth] candidates,
     * matching MarianMT/Hugging Face `BeamSearchScorer` so a low-probability
     * EOS after contractions (`doesn'`) or punctuation cannot stop decoding early.
     */
    fun expand(
        live: List<MoxhiBeam>,
        logitsPerBeam: List<FloatArray>,
        beamWidth: Int,
        eosId: Int,
    ): Pair<List<MoxhiBeam>, List<MoxhiBeam>> {
        require(live.size == logitsPerBeam.size)
        val allCandidates = mutableListOf<Candidate>()
        live.forEachIndexed { index, beam ->
            val logProbs = logSoftmax(logitsPerBeam[index])
            // Ask for beamWidth + 1 tokens per beam so non-EOS continuations still
            // fill beamWidth even when every beam's top token is eosId.
            val perBeam = (beamWidth + 1).coerceAtMost(logProbs.size)
            for (token in topK(logProbs, perBeam)) {
                allCandidates.add(Candidate(beam.tokens, token, beam.score + logProbs[token]))
            }
        }
        allCandidates.sortByDescending { it.score }
        val nextLive = mutableListOf<MoxhiBeam>()
        val finished = mutableListOf<MoxhiBeam>()
        for ((rank, candidate) in allCandidates.withIndex()) {
            if (candidate.token == eosId) {
                if (rank < beamWidth) {
                    finished.add(MoxhiBeam(candidate.tokens, candidate.score))
                }
            } else if (nextLive.size < beamWidth) {
                nextLive.add(MoxhiBeam(candidate.tokens + candidate.token, candidate.score))
            }
            if (nextLive.size == beamWidth && rank >= beamWidth) break
        }
        return nextLive to finished
    }

    /** The best hypothesis by normalized score, or null when there is none. */
    fun best(
        hypotheses: List<MoxhiBeam>,
        lengthPenalty: Float = MoxhiBeam.DEFAULT_LENGTH_PENALTY,
    ): MoxhiBeam? = hypotheses.maxByOrNull { it.normalizedScore(lengthPenalty) }
}

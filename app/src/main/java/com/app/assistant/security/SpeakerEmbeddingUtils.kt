package com.app.assistant.security

import kotlin.math.sqrt

/**
 * Pure Kotlin vector utilities for speaker embeddings (L2 normalization, cosine similarity,
 * enrollment centroid calculation, and intra-enrollment consistency checks).
 */
object SpeakerEmbeddingUtils {

    fun l2Normalize(vector: FloatArray): FloatArray {
        require(vector.isNotEmpty()) { "Embedding vector must not be empty." }
        var sumSq = 0.0
        for (v in vector) {
            if (!v.isFinite()) throw IllegalArgumentException("Embedding contains non-finite value.")
            sumSq += v.toDouble() * v.toDouble()
        }
        val norm = sqrt(sumSq)
        require(norm > 1e-12) { "Embedding norm is too small to normalize." }
        val inv = (1.0 / norm).toFloat()
        return FloatArray(vector.size) { vector[it] * inv }
    }

    /**
     * Cosine similarity in [-1.0, 1.0]. Returns 0f if dimensions mismatch or norms are degenerate.
     */
    fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
        if (a.isEmpty() || a.size != b.size) return 0f
        var dot = 0.0
        var normA = 0.0
        var normB = 0.0
        for (i in a.indices) {
            val av = a[i].toDouble()
            val bv = b[i].toDouble()
            if (!av.isFinite() || !bv.isFinite()) return 0f
            dot += av * bv
            normA += av * av
            normB += bv * bv
        }
        if (normA <= 1e-12 || normB <= 1e-12) return 0f
        return (dot / (sqrt(normA) * sqrt(normB))).toFloat().coerceIn(-1f, 1f)
    }

    /**
     * Computes the L2-normalized centroid of L2-normalized enrollment embeddings.
     */
    fun averageAndNormalize(embeddings: List<FloatArray>): FloatArray {
        require(embeddings.isNotEmpty()) { "At least one embedding is required." }
        val dim = embeddings.first().size
        require(dim > 0) { "Embedding dimension must be positive." }
        val normalized = embeddings.map { emb ->
            require(emb.size == dim) { "All embeddings must share dimension $dim." }
            l2Normalize(emb)
        }
        val sum = DoubleArray(dim)
        for (emb in normalized) {
            for (i in 0 until dim) {
                sum[i] += emb[i].toDouble()
            }
        }
        val mean = FloatArray(dim) { (sum[it] / normalized.size).toFloat() }
        return l2Normalize(mean)
    }

    /**
     * Leave-one-out cosine similarity of each enrollment embedding against the centroid of the others.
     * Used during enrollment to reject noisy or mismatched/different-speaker samples.
     */
    fun leaveOneOutSimilarities(embeddings: List<FloatArray>): List<Float> {
        if (embeddings.size < 2) return embeddings.map { 1f }
        return embeddings.indices.map { idx ->
            val others = embeddings.filterIndexed { i, _ -> i != idx }
            val otherCentroid = averageAndNormalize(others)
            cosineSimilarity(embeddings[idx], otherCentroid)
        }
    }
}

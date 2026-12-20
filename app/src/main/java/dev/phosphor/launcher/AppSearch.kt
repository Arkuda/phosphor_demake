package dev.phosphor.launcher

/** Same ranking as the drawer: prefix, substring, subsequence, then typo. */
internal class AppSearch {
    private var workspace = IntArray(0)

    fun rank(query: String, label: String): Int? = when {
        label.startsWith(query) -> 0
        label.contains(query) -> 10
        isSubsequence(query, label) -> 20
        nearPrefix(query, label, if (query.length < 4) 1 else 2) -> 30
        else -> null
    }

    private fun isSubsequence(query: String, label: String): Boolean {
        var matched = 0
        for (c in label) {
            if (query[matched] == c && ++matched == query.length) return true
        }
        return false
    }

    private fun nearPrefix(query: String, label: String, limit: Int): Boolean {
        val length = minOf(label.length, query.length + 1)
        if (query.length - length > limit) return false
        if (workspace.size <= length) workspace = IntArray(length + 1)
        val row = workspace
        val outside = limit + 1
        for (j in 0..minOf(length, outside)) row[j] = j
        // Only cells within `limit` of the diagonal can reach an acceptable
        // distance. Reset both edges as the band slides over the reused row.
        for (i in 1..query.length) {
            val start = maxOf(1, i - limit)
            val end = minOf(length, i + limit)
            var diagonal = row[start - 1]
            row[start - 1] = if (start == 1) i else outside
            for (j in start..end) {
                val above = row[j]
                row[j] = minOf(row[j - 1] + 1, above + 1, diagonal + if (query[i - 1] == label[j - 1]) 0 else 1)
                diagonal = above
            }
            if (end < length) row[end + 1] = outside
        }
        return row[length] <= limit
    }
}

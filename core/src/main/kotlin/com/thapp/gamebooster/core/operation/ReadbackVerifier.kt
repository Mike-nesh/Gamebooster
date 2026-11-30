package com.thapp.gamebooster.core.operation

object ReadbackVerifier {
    private val whitespace = Regex("""\s+""")
    private val selected = Regex("""^\[([^\[\]\s]+)]$""")

    fun matchesScalarOrSelection(expected: String, observed: String): Boolean {
        val target = expected.trim().replace(whitespace, " ")
        val actual = observed.trim().replace(whitespace, " ")
        if (target.isEmpty() || actual.isEmpty()) return false
        if ('[' !in actual && ']' !in actual) return actual == target
        if (target.contains(' ') || '[' in target || ']' in target) return false
        val tokens = actual.split(' ')
        val bracketTokens = tokens.filter { '[' in it || ']' in it }
        if (bracketTokens.size != 1) return false
        val active = selected.matchEntire(bracketTokens.single())?.groupValues?.get(1)
        return active == target
    }
}

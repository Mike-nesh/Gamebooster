package com.thapp.gamebooster.core.operation

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadbackVerifierTest {
    @Test fun requiresExactScalar() {
        assertTrue(ReadbackVerifier.matchesScalarOrSelection("10", "10"))
        assertFalse(ReadbackVerifier.matchesScalarOrSelection("10", "100"))
        assertFalse(ReadbackVerifier.matchesScalarOrSelection("1", "10"))
    }
    @Test fun toleratesOnlyWhitespaceDifferences() {
        assertTrue(ReadbackVerifier.matchesScalarOrSelection("4096 131072", " 4096\t131072\n"))
        assertFalse(ReadbackVerifier.matchesScalarOrSelection("4096 131072", "4096 131072 999"))
    }
    @Test fun verifiesSelectedOptionNotAvailableOption() {
        assertTrue(ReadbackVerifier.matchesScalarOrSelection("mq-deadline", "none [mq-deadline] kyber"))
        assertFalse(ReadbackVerifier.matchesScalarOrSelection("mq-deadline", "[none] mq-deadline kyber"))
    }
    @Test fun rejectsAmbiguousAndMalformedSelection() {
        assertFalse(ReadbackVerifier.matchesScalarOrSelection("none", "[none] [kyber]"))
        assertFalse(ReadbackVerifier.matchesScalarOrSelection("none", "[none"))
        assertFalse(ReadbackVerifier.matchesScalarOrSelection("none", "prefix[none]"))
    }
    @Test fun emptyReadbackNeverVerifies() {
        assertFalse(ReadbackVerifier.matchesScalarOrSelection("", ""))
        assertFalse(ReadbackVerifier.matchesScalarOrSelection("10", ""))
    }
}

package com.thapp.gamebooster.engines.authorization

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdbShellIdentityTest {
    @Test fun acceptsOnlyExactShellUidInRealIdOutput() {
        assertTrue(hasExactShellIdentity("uid=2000(shell) gid=2000(shell) groups=2000(shell)"))
        assertTrue(hasExactShellIdentity("uid=2000 gid=2000"))
        assertFalse(hasExactShellIdentity("uid=20000(shell) gid=2000(shell)"))
        assertFalse(hasExactShellIdentity("uid=0(root) gid=0(root)"))
        assertFalse(hasExactShellIdentity("permission denied: uid=2000"))
        assertFalse(hasExactShellIdentity("uid=2000extra gid=2000"))
        assertFalse(hasExactShellIdentity(""))
    }
}

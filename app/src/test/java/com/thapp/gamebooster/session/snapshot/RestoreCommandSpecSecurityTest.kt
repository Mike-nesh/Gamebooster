package com.thapp.gamebooster.session.snapshot

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class RestoreCommandSpecSecurityTest {
    @Test fun rejectsShellOperatorsAndExtraCommands() {
        for (text in listOf(
            "wm size reset; id", "wm size reset && id", "wm size reset | id",
            "wm size reset\nid", "wm size reset\rid", "wm size reset\u0000",
            "settings put global private_dns_specifier $(id)",
            "echo 1 > /sys/example", "su -c id", "wm size reset trailing",
        )) assertNull(RestoreCommandSpec.parse(text))
    }
    @Test fun refusesUnknownCommandsInsteadOfAssumingResolutionReset() {
        assertNull(RestoreCommandSpec.parse("unknown"))
        assertNull(RestoreCommandSpec.parse("cmd netpolicy remove restrict-background 12345"))
        assertNull(RestoreCommandSpec.parse("settings put global angle_gl_driver_selection_pkgs com.example.game"))
    }
    @Test fun validatesDnsAndDensity() {
        assertNotNull(RestoreCommandSpec.parse("settings put global private_dns_specifier dns.google"))
        assertNull(RestoreCommandSpec.parse("settings put global private_dns_specifier -bad.example"))
        assertNull(RestoreCommandSpec.parse("wm density 9999"))
        assertNull(RestoreCommandSpec.parse("settings put global private_dns_mode invalid"))
    }
}

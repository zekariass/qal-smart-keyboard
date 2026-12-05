package com.qalsmartkeyboard.app.passwordmanager

import com.qalsmartkeyboard.app.passwordmanager.MasterPasswordPolicy.Verdict
import org.junit.Assert.assertEquals
import org.junit.Test

class MasterPasswordPolicyTest {
    @Test fun shortPasswordsAreRefused() {
        assertEquals(Verdict.TOO_SHORT, MasterPasswordPolicy.check(""))
        assertEquals(Verdict.TOO_SHORT, MasterPasswordPolicy.check("abcd"))
        assertEquals(Verdict.TOO_SHORT, MasterPasswordPolicy.check("Tr0ub4d&r")) // 9
    }

    @Test fun triviallyWeakPasswordsAreRefused() {
        for (weak in listOf(
            "1234567890", "0987654321", "12345678901", "qwertyuiop", "POIUYTREWQ", "Password123", "password1234",
            "aaaaaaaaaa", "ababababab", "1212121212", "abcabcabca", "pass1pass1", "abcdefghijk", "iloveyou12", "zekey12345",
        )) {
            assertEquals(weak, Verdict.TOO_WEAK, MasterPasswordPolicy.check(weak))
        }
    }

    @Test fun reasonablePasswordsAreAccepted() {
        for (ok in listOf("correct horse battery", "Tr0ub4dor&3x", "ሰላም ለሁሉም 2026", "blue-river-42-lamp", "k9#mQ2vL!x")) {
            assertEquals(ok, Verdict.OK, MasterPasswordPolicy.check(ok))
        }
    }
}

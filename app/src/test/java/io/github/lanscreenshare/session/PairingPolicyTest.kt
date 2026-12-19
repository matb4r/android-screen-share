package io.github.lanscreenshare.session

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PairingPolicyTest {
    @Test
    fun wrongOrMissingCodeLeavesTheRightCodeAvailable() {
        val policy = PairingPolicy(true, "012345")
        assertEquals(Admission.InvalidCode, policy.admit(null))
        assertEquals(Admission.InvalidCode, policy.admit("012344"))
        assertEquals(Admission.Accepted, policy.admit("012345"))
        assertEquals(Admission.ReceiverAlreadyAdmitted, policy.admit("012345"))
    }

    @Test
    fun defaultAdmitsOnlyTheFirstReceiverWithoutACode() {
        val policy = PairingPolicy()
        assertEquals(Admission.Accepted, policy.admit(null))
        assertEquals(Admission.ReceiverAlreadyAdmitted, policy.admit(null))
    }

    @Test
    fun invalidatedPolicyCannotAdmitAReceiver() {
        val policy = PairingPolicy(true, "012345")
        policy.invalidate()
        assertEquals(Admission.SessionEnded, policy.admit("012345"))
    }

    @Test
    fun generatedCodeHasSixDigits() {
        assertTrue(PairingPolicy.generateCode().matches(Regex("[0-9]{6}")))
    }
}

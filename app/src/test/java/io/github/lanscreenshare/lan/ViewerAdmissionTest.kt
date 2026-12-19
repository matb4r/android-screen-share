package io.github.lanscreenshare.lan

import io.github.lanscreenshare.session.PairingPolicy
import org.junit.Assert.assertEquals
import org.junit.Test

class ViewerAdmissionTest {
    @Test
    fun requiresCodeThenReservesSlotUntilTheViewerReturns() {
        val admission = ViewerAdmission(PairingPolicy(true, "012345"))
        val viewer = ReceiverConnection()
        val second = ReceiverConnection()
        assertEquals(SignalMessage.Error("invalid-code"), admission.join(viewer, SignalMessage.Join()))
        val ready = admission.join(viewer, SignalMessage.Join(code = "012345")) as SignalMessage.PeerReady
        assertEquals(SignalMessage.Error("receiver-busy"), admission.join(second, SignalMessage.Join(token = ready.token)))
        admission.disconnect(second)
        assertEquals(SignalMessage.Error("receiver-busy"), admission.join(second, SignalMessage.Join()))
        admission.disconnect(viewer)
        assertEquals(SignalMessage.Error("receiver-busy"), admission.join(second, SignalMessage.Join(code = "012345")))
        assertEquals(ready, admission.join(second, SignalMessage.Join(token = ready.token)))
    }

    @Test
    fun allowsFirstViewerWithoutCodeByDefault() {
        val admission = ViewerAdmission(PairingPolicy())
        val result = admission.join(ReceiverConnection(), SignalMessage.Join())
        check(result is SignalMessage.PeerReady)
    }
}

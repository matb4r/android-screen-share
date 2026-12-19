package io.github.lanscreenshare.session

import java.security.SecureRandom

enum class Admission {
    Accepted,
    InvalidCode,
    ReceiverAlreadyAdmitted,
    SessionEnded,
}

class PairingPolicy(
    requireCode: Boolean = REQUIRE_CODE_BY_DEFAULT,
    code: String? = null,
) {
    private var requiredCode = if (requireCode) requireNotNull(code) else null
    private var receiverAdmitted = false
    private var ended = false

    @Synchronized
    fun admit(candidate: String?): Admission {
        if (ended) return Admission.SessionEnded
        if (receiverAdmitted) return Admission.ReceiverAlreadyAdmitted
        if (requiredCode != null && requiredCode != candidate) return Admission.InvalidCode

        receiverAdmitted = true
        requiredCode = null
        return Admission.Accepted
    }

    @Synchronized
    fun invalidate() {
        ended = true
        requiredCode = null
    }

    companion object {
        const val REQUIRE_CODE_BY_DEFAULT = false

        private val random = SecureRandom()

        fun generateCode(): String = random.nextInt(1_000_000).toString().padStart(6, '0')
    }
}

package com.nathanhanapps.wayd.capture

/** JNI bridge to the Rust netstack (capture/native). One instance per recording session. */
class NativeNet {
    external fun nativePolicyVersion(): Int

    /** Starts the stack on [tunFd] (duplicated natively). Returns a handle, or 0 on failure. */
    external fun nativeStart(tunFd: Int, mtu: Int, policy: String, routingProfile: ByteArray, routingOwners: String): Long

    external fun nativeValidateRouting(profile: ByteArray): Boolean

    external fun nativeRoutingCommand(profile: ByteArray, request: ByteArray): ByteArray

    external fun nativeSetPolicy(handle: Long, policy: String): Boolean

    /**
     * Switches one select group on the running route. 0 applied, 1 the engine has no route, 2 the group or member was rejected.
     * Connections already open stay on the member they dialed.
     */
    external fun nativeSelectNode(handle: Long, group: String, member: String): Int

    /** Policy version 3+: loads the compiled global block lists from [path] ("" clears). Returns the entry count, or -1 if rejected. */
    external fun nativeSetBlockList(handle: Long, path: String): Long

    /** Policy version 5+: loads the compiled DNS rules from [path] ("" clears). Returns the entry count, or -1 if rejected. */
    external fun nativeSetDnsRules(handle: Long, path: String): Long

    /** Policy version 4+: replaces the rewrite rules for decrypted HTTP/1.1 requests. False when rejected. */
    external fun nativeSetRewrite(handle: Long, rules: String): Boolean

    /** Policy version 4+: `id	count` lines of rewrite rule hits since install. */
    external fun nativeRewriteHits(handle: Long): String

    /** Policy version 4+: `blocked	dnsAnswered` counters of the block lists since the engine started; version 5 adds `	dnsRuleAnswered`. */
    external fun nativeListStats(handle: Long): String

    external fun nativeFlowInfo(handle: Long, flowId: Long, value: String, host: Boolean)

    /** Stops the stack. Call exactly once, after polling has stopped. */
    external fun nativeStop(handle: Long)

    /** Blocks up to [timeoutMs]; returns bytes written to [buf], 0 on timeout, -1 when stopped. */
    external fun nativePoll(handle: Long, buf: ByteArray, timeoutMs: Int): Int

    // ---- TLS interception controls (research flavor; harmless stubs in the standard library) ----

    external fun nativeHasMitm(): Boolean

    /** Returns `certPem` + U+001F + `keyPem`, or "" on failure. */
    external fun nativeGenerateCa(commonName: String): String

    /** System-store file name (OpenSSL subject_hash_old) for [certPem], or "". */
    external fun nativeSubjectHash(certPem: String): String

    /** [excludedHosts] is a comma-separated list of host suffixes that are never intercepted. */
    external fun nativeConfigureMitm(handle: Long, certPem: String, keyPem: String, excludedHosts: String): Boolean

    external fun nativeDisableMitm(handle: Long)

    /** Answers the per-flow "may this flow be intercepted?" question. */
    external fun nativeDecide(handle: Long, flowId: Long, intercept: Boolean)

    companion object {
        init {
            System.loadLibrary("wayd_net")
        }
    }
}

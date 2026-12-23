package id.harness.hcbridge
/** Local-only build performs no remote health-service probes. */
object Remote {
    data class Check(val reachable: Boolean, val code: Int, val ms: Long, val tools: Int, val note: String)
    fun check(url: String, token: String?, timeoutMs: Int = 8000): Check =
        Check(false, 0, 0, 0, "本地版已禁用远端服务")
}

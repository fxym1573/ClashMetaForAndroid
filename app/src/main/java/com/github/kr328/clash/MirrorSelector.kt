package com.github.kr328.clash

import com.github.kr328.clash.common.log.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.util.concurrent.TimeUnit

/**
 * GitHub 下载加速镜像的选择与测速。
 *
 * 完整对齐 CeruMusic 的「测速并选择下载」实现（src/main/autoUpdate.ts）：
 * - 直连固定第一，其余可用镜像按 RTT 升序，超时的保留在末尾
 * - HEAD 优先（省流量），非 2xx 才降级 GET + Range: bytes=0-0 取首字节
 * - 拿到任意 HTTP 响应即视为链路可达（404/403 说明代理服务本身活着）
 * - HEAD 与降级 GET 共享同一个 6 秒绝对截止时间，降级不会让耗时翻倍
 * - 并发上限 12，避免一次性发起过多连接
 * 下载时把选中的镜像前缀拼到原始 Release URL 前（gh-proxy 风格）。
 */
object MirrorSelector {
    private const val TAG = "MirrorSelector"

    /** 单次测速的总时限：HEAD 与降级 GET 共享，对齐 CeruMusic 的 6 秒 AbortController。 */
    private const val PROBE_TIMEOUT_MS = 6000L

    /** 测速并发上限，对齐 CeruMusic 的 MIRROR_PROBE_CONCURRENCY。 */
    private const val PROBE_CONCURRENCY = 12

    private const val USER_AGENT = "CMFA-UpdateChecker"

    /** 镜像池（gh-proxy 风格：前缀 + 原始 URL），来自 CeruMusic update-server 权威列表。 */
    private val MIRRORS = listOf(
        "https://v4.gh-proxy.org/",
        "https://github.cnxiaobai.com/",
        "https://ghproxy.mirror.skybyte.me/",
        "https://30006000.xyz/",
        "https://gh.39.al/",
        "https://git.40609891.xyz/",
        "https://gh.noki.icu/",
        "https://gh.nxnow.top/",
        "https://github.chenc.dev/",
        "https://ghproxy.cn/",
        "https://g.blfrp.cn/",
        "https://ghproxy.monkeyray.net/",
        "https://gh.aaa.team/",
        "https://gh-proxy.com/",
    )

    /** 探测目标：GitHub 上的一个小文件，拼接方式与真实下载一致。 */
    private const val PROBE_TARGET =
        "https://raw.githubusercontent.com/MetaCubeX/ClashMetaForAndroid/main/README.md"

    data class Mirror(
        val url: String,       // 镜像前缀，空串 = GitHub 直连
        val latencyMs: Long?,  // null = 超时/不可用
    ) {
        val isDirect: Boolean get() = url.isEmpty()
    }

    // 不设 callTimeout：总时限由 probe() 内共享的绝对 deadline 控制，
    // connect/read 各 6 秒仅作为单次 IO 的上限，deadline 负责兜底整条链路。
    private val client = OkHttpClient.Builder()
        .connectTimeout(PROBE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .readTimeout(PROBE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .build()

    /** 限制同时探测的连接数，避免一次性发起过多连接拖慢整体。 */
    private val probeLimiter = Semaphore(PROBE_CONCURRENCY)

    /** 把镜像前缀与原始下载 URL 拼成可直接下载的地址。 */
    fun buildUrl(mirror: String, originalUrl: String): String {
        if (mirror.isBlank()) return originalUrl
        val base = if (mirror.endsWith("/")) mirror else "$mirror/"
        return base + originalUrl
    }

    /**
     * 并发探测直连 + 镜像的 RTT。返回结果第一个固定是直连，其余可用镜像按
     * RTT 升序，超时的保留在末尾（latencyMs = null）。
     */
    suspend fun probeAll(): List<Mirror> = withContext(Dispatchers.IO) {
        val all = listOf("") + MIRRORS
        val results = all.map { mirror ->
            async { probeLimiter.withPermit { probe(mirror) } }
        }.awaitAll()

        val direct = results.first()
        val others = results.drop(1)
        val sorted = listOf(direct) +
                others.filter { it.latencyMs != null }.sortedBy { it.latencyMs!! } +
                others.filter { it.latencyMs == null }

        Log.i("$TAG: probe done -> ${sorted.joinToString { "${it.url.ifEmpty { "direct" }}=${it.latencyMs ?: "timeout"}ms" }}")
        sorted
    }

    /**
     * 探测单个镜像，对齐 CeruMusic 的 probeMirror：
     * 1) HEAD 优先；非 2xx（部分 gh-proxy 代理对 HEAD 返回 404/403）才降级 GET + Range 首字节。
     * 2) 两次请求共享同一个绝对 deadline（6 秒），因此降级不会让最坏耗时翻倍。
     * 3) 只要拿到任意 HTTP 响应即视为可用（含 404/403，说明代理服务本身活着），
     *    仅连接层失败（DNS/TLS/超时）才算超时。
     */
    private fun probe(mirror: String): Mirror {
        val url = buildUrl(mirror, PROBE_TARGET)
        val started = System.currentTimeMillis()
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(PROBE_TIMEOUT_MS)
        var response: Response? = null
        return try {
            val head = Request.Builder()
                .url(url)
                .head()
                .header("User-Agent", USER_AGENT)
                .build()
            response = client.newCall(head).apply { timeout().deadline(deadline, TimeUnit.NANOSECONDS) }.execute()

            if (!response.isSuccessful) {
                // HEAD 不被代理支持：降级 GET + Range 首字节，与 HEAD 共享同一 deadline。
                response.close()
                val get = Request.Builder()
                    .url(url)
                    .header("Range", "bytes=0-0")
                    .header("User-Agent", USER_AGENT)
                    .build()
                response = client.newCall(get).apply { timeout().deadline(deadline, TimeUnit.NANOSECONDS) }.execute()
            }

            // 读到首字节即可；有的代理忽略 Range 返回整文件，不读完。
            try {
                response.body?.byteStream()?.read()
            } catch (_: Exception) {
            }

            Mirror(mirror, System.currentTimeMillis() - started)
        } catch (e: Exception) {
            Mirror(mirror, null)
        } finally {
            response?.close()
        }
    }
}

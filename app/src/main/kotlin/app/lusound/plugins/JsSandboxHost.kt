package app.lusound.plugins

import app.lusound.core.model.PluginDiagnosticLog
import com.dokar.quickjs.QuickJs
import com.dokar.quickjs.binding.function
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

private const val SANDBOX_MEMORY_LIMIT_BYTES: Long = 64L * 1024L * 1024L
private const val SANDBOX_STACK_SIZE_BYTES: Long = 1L * 1024L * 1024L
private const val MAX_TIMER_DELAY_MS: Double = 86_400_000.0

/**
 * Single-threaded QuickJS sandbox host wrapping `quickjs-kt` with bounded memory/stack,
 * timers, console logging, Buffer/Crypto/Zlib utilities, and sandboxed HTTP `request(...)`.
 */
class JsSandboxHost(
    name: String,
    private val networkClient: JsNetworkClient,
    private val onLog: (PluginDiagnosticLog.Level, String) -> Unit,
) : AutoCloseable {
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "sonora-qjs-$name").apply { isDaemon = true }
    }
    private val jsDispatcher = executor.asCoroutineDispatcher()
    private val hostScope = CoroutineScope(SupervisorJob() + jsDispatcher)
    private val mutex = Mutex()
    private val closed = AtomicBoolean(false)

    private val nextTimerId = AtomicInteger(1)
    private val timerJobs = ConcurrentHashMap<Int, Job>()
    private val nextReqSeq = AtomicInteger(1)

    private val quickJsRef = AtomicReference<QuickJs?>(null)
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun initialize(configureExtra: (QuickJs) -> Unit = {}) {
        mutex.withLock {
            check(!closed.get()) { "Sandbox host is closed" }
            val qjs = QuickJs.create(jsDispatcher).apply {
                memoryLimit = SANDBOX_MEMORY_LIMIT_BYTES
                maxStackSize = SANDBOX_STACK_SIZE_BYTES
            }
            quickJsRef.set(qjs)
            installCoreBindings(qjs)
            configureExtra(qjs)
            qjs.evaluate<Any?>(POLYFILL_SCRIPT)
        }
    }

    suspend fun evaluate(script: String): Any? = mutex.withLock {
        val qjs = requireOpenQuickJs()
        qjs.evaluate<Any?>(script)
    }

    suspend fun evaluateString(script: String): String = mutex.withLock {
        val qjs = requireOpenQuickJs()
        qjs.evaluate<String>(script)
    }

    private fun requireOpenQuickJs(): QuickJs {
        check(!closed.get()) { "Sandbox host is closed" }
        return quickJsRef.get() ?: error("Sandbox host not initialized")
    }

    private fun installCoreBindings(qjs: QuickJs) {
        qjs.function("__sonoraNativeLog") { args ->
            val levelStr = args.getOrNull(0)?.toString().orEmpty()
            val message = args.getOrNull(1)?.toString().orEmpty()
            val level = when (levelStr) {
                "error" -> PluginDiagnosticLog.Level.ERROR
                "warn" -> PluginDiagnosticLog.Level.WARNING
                else -> PluginDiagnosticLog.Level.INFO
            }
            onLog(level, message)
        }

        qjs.function("__sonoraScheduleTimer") { args ->
            val id = nextTimerId.getAndIncrement()
            val rawDelay = (args.getOrNull(0) as? Number)?.toDouble() ?: 0.0
            val clampedMs = if (rawDelay.isFinite() && rawDelay > 0.0) {
                rawDelay.coerceAtMost(MAX_TIMER_DELAY_MS).toLong()
            } else {
                0L
            }
            val job = hostScope.launch {
                try {
                    if (clampedMs > 0L) delay(clampedMs)
                    if (closed.get()) return@launch
                    mutex.withLock {
                        if (!closed.get()) {
                            quickJsRef.get()?.evaluate<Any?>("globalThis.__sonoraFireTimer($id);")
                        }
                    }
                } finally {
                    timerJobs.remove(id)
                }
            }
            timerJobs[id] = job
            id
        }

        qjs.function("__sonoraCancelTimer") { args ->
            val id = (args.getOrNull(0) as? Number)?.toInt() ?: return@function
            timerJobs.remove(id)?.cancel()
        }

        qjs.function("__sonoraMd5") { args ->
            val payload = args.getOrNull(0)?.toString().orEmpty()
            val isBinary = (args.getOrNull(1) as? Boolean) == true
            if (isBinary) {
                JsBridgeHelpers.md5Hex(JsBridgeHelpers.decodeBase64(payload))
            } else {
                JsBridgeHelpers.md5Hex(payload)
            }
        }

        qjs.function("__sonoraRandomBytes") { args ->
            val count = (args.getOrNull(0) as? Number)?.toInt() ?: 0
            JsBridgeHelpers.encodeBase64(JsBridgeHelpers.randomBytes(count))
        }

        qjs.function("__sonoraAesEncrypt") { args ->
            val data = JsBridgeHelpers.decodeBase64(args.getOrNull(0)?.toString().orEmpty())
            val mode = args.getOrNull(1)?.toString() ?: "aes-128-cbc"
            val key = JsBridgeHelpers.decodeBase64(args.getOrNull(2)?.toString().orEmpty())
            val iv = JsBridgeHelpers.decodeBase64(args.getOrNull(3)?.toString().orEmpty())
            JsBridgeHelpers.aesEncrypt(data, mode, key, iv)?.let(JsBridgeHelpers::encodeBase64)
        }

        qjs.function("__sonoraAesDecrypt") { args ->
            val data = JsBridgeHelpers.decodeBase64(args.getOrNull(0)?.toString().orEmpty())
            val mode = args.getOrNull(1)?.toString() ?: "aes-128-cbc"
            val key = JsBridgeHelpers.decodeBase64(args.getOrNull(2)?.toString().orEmpty())
            val iv = JsBridgeHelpers.decodeBase64(args.getOrNull(3)?.toString().orEmpty())
            JsBridgeHelpers.aesDecrypt(data, mode, key, iv)?.let(JsBridgeHelpers::encodeBase64)
        }

        qjs.function("__sonoraRsaEncrypt") { args ->
            val data = JsBridgeHelpers.decodeBase64(args.getOrNull(0)?.toString().orEmpty())
            val pem = args.getOrNull(1)?.toString().orEmpty()
            JsBridgeHelpers.rsaEncrypt(data, pem)?.let(JsBridgeHelpers::encodeBase64)
        }

        qjs.function("__sonoraZlibDeflate") { args ->
            val data = JsBridgeHelpers.decodeBase64(args.getOrNull(0)?.toString().orEmpty())
            JsBridgeHelpers.zlibDeflate(data)?.let(JsBridgeHelpers::encodeBase64)
        }

        qjs.function("__sonoraZlibInflate") { args ->
            val data = JsBridgeHelpers.decodeBase64(args.getOrNull(0)?.toString().orEmpty())
            JsBridgeHelpers.zlibInflate(data)?.let(JsBridgeHelpers::encodeBase64)
        }

        qjs.function("__sonoraStartHttp") { args ->
            val specJson = args.getOrNull(0)?.toString().orEmpty()
            val reqId = "req_${nextReqSeq.getAndIncrement()}"
            val spec = parseHttpRequest(specJson)
            hostScope.launch {
                val callbackPayload: Pair<String?, String?> = try {
                    val resp = networkClient.execute(reqId, spec)
                    val respJson = json.encodeToString(
                        buildJsonObject {
                            put("statusCode", resp.statusCode)
                            put("statusMessage", resp.statusMessage)
                            put("headers", buildJsonObject { resp.headers.forEach { (k, v) -> put(k, v) } })
                            put("raw", resp.bodyString)
                            put("url", resp.finalUrl)
                        },
                    )
                    null to respJson
                } catch (error: Throwable) {
                    (error.message ?: "Network request failed") to null
                }

                if (closed.get()) return@launch
                mutex.withLock {
                    if (closed.get()) return@withLock
                    val active = quickJsRef.get() ?: return@withLock
                    val errLit = callbackPayload.first?.let { JsonPrimitive(it).toString() } ?: "null"
                    val respLit = callbackPayload.second ?: "null"
                    runCatching {
                        active.evaluate<Any?>("globalThis.__sonoraCompleteHttp(${JsonPrimitive(reqId)}, $errLit, $respLit);")
                    }
                }
            }
            reqId
        }

        qjs.function("__sonoraCancelHttp") { args ->
            val reqId = args.getOrNull(0)?.toString().orEmpty()
            if (reqId.isNotEmpty()) {
                networkClient.cancel(reqId)
            }
        }
    }

    private fun parseHttpRequest(specJson: String): HttpBridgeRequest {
        val obj = runCatching { json.parseToJsonElement(specJson).jsonObject }.getOrNull() ?: return HttpBridgeRequest("")
        val url = obj["url"]?.jsonPrimitive?.content.orEmpty()
        val method = obj["method"]?.jsonPrimitive?.content ?: "GET"
        val headers = (obj["headers"] as? JsonObject)?.entries?.mapNotNull { (k, v) ->
            (v as? JsonPrimitive)?.content?.let { k to it }
        }?.toMap().orEmpty()
        val form = (obj["form"] as? JsonObject)?.entries?.mapNotNull { (k, v) ->
            (v as? JsonPrimitive)?.content?.let { k to it }
        }?.toMap()
        val bodyText = obj["bodyText"]?.let { if (it is JsonPrimitive && it.isString) it.content else null }
        val bodyBytes = obj["bodyBase64"]?.let {
            if (it is JsonPrimitive && it.isString) JsBridgeHelpers.decodeBase64(it.content) else null
        }
        val timeoutMs = obj["timeoutMs"]?.let { (it as? JsonPrimitive)?.content?.toLongOrNull() }
        return HttpBridgeRequest(
            url = url,
            method = method,
            headers = headers,
            form = form,
            bodyText = bodyText,
            bodyBytes = bodyBytes,
            timeoutMs = timeoutMs,
        )
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        timerJobs.values.forEach { it.cancel() }
        timerJobs.clear()
        networkClient.cancelAll()
        val qjs = quickJsRef.getAndSet(null)
        if (qjs != null) {
            executor.execute {
                runCatching { qjs.close() }
            }
        }
        hostScope.cancel()
        executor.shutdown()
    }

    companion object {
        private val POLYFILL_SCRIPT = """
        (function() {
            if (typeof global === 'undefined') { globalThis.global = globalThis; }
            if (typeof window === 'undefined') { globalThis.window = globalThis; }

            const __formatArg = (a) => {
                if (a instanceof Error) return a.stack || (a.name + ': ' + a.message);
                if (a && typeof a === 'object') {
                    try { return JSON.stringify(a); } catch (_) { return String(a); }
                }
                return String(a);
            };
            globalThis.console = {
                log: function(...args) { __sonoraNativeLog('info', args.map(__formatArg).join(' ')); },
                info: function(...args) { __sonoraNativeLog('info', args.map(__formatArg).join(' ')); },
                warn: function(...args) { __sonoraNativeLog('warn', args.map(__formatArg).join(' ')); },
                error: function(...args) { __sonoraNativeLog('error', args.map(__formatArg).join(' ')); }
            };

            globalThis.__sonoraTimerCbs = {};
            globalThis.setTimeout = function(cb, delay) {
                if (typeof cb !== 'function') return 0;
                const ms = (typeof delay === 'number' && Number.isFinite(delay) && delay > 0) ? delay : 0;
                const id = __sonoraScheduleTimer(ms);
                globalThis.__sonoraTimerCbs[id] = cb;
                return id;
            };
            globalThis.clearTimeout = function(id) {
                if (id != null) {
                    delete globalThis.__sonoraTimerCbs[id];
                    __sonoraCancelTimer(Number(id));
                }
            };
            globalThis.__sonoraFireTimer = function(id) {
                const cb = globalThis.__sonoraTimerCbs[id];
                delete globalThis.__sonoraTimerCbs[id];
                if (typeof cb === 'function') { cb(); }
            };

            const B64 = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/';
            const B64_LOOKUP = new Uint8Array(256);
            B64_LOOKUP.fill(255);
            for (let i = 0; i < B64.length; i++) B64_LOOKUP[B64.charCodeAt(i)] = i;

            function bytesToBase64(u8) {
                let out = '';
                for (let i = 0; i < u8.length; i += 3) {
                    const b0 = u8[i];
                    const b1 = i + 1 < u8.length ? u8[i + 1] : 0;
                    const b2 = i + 2 < u8.length ? u8[i + 2] : 0;
                    out += B64[b0 >> 2];
                    out += B64[((b0 & 3) << 4) | (b1 >> 4)];
                    out += i + 1 < u8.length ? B64[((b1 & 15) << 2) | (b2 >> 6)] : '=';
                    out += i + 2 < u8.length ? B64[b2 & 63] : '=';
                }
                return out;
            }

            function base64ToBytes(str) {
                const clean = String(str || '').replace(/[\r\n\s]/g, '');
                if (!clean.length) return new Uint8Array(0);
                let pad = 0;
                if (clean.endsWith('==')) pad = 2;
                else if (clean.endsWith('=')) pad = 1;
                const outLen = Math.max(0, Math.floor((clean.length * 3) / 4) - pad);
                const out = new Uint8Array(outLen);
                let idx = 0;
                for (let i = 0; i < clean.length; i += 4) {
                    const c0 = B64_LOOKUP[clean.charCodeAt(i)] & 63;
                    const c1 = B64_LOOKUP[clean.charCodeAt(i + 1)] & 63;
                    const c2 = B64_LOOKUP[clean.charCodeAt(i + 2)] & 63;
                    const c3 = B64_LOOKUP[clean.charCodeAt(i + 3)] & 63;
                    if (idx < outLen) out[idx++] = (c0 << 2) | (c1 >> 4);
                    if (idx < outLen) out[idx++] = ((c1 & 15) << 4) | (c2 >> 2);
                    if (idx < outLen) out[idx++] = ((c2 & 3) << 6) | c3;
                }
                return out;
            }

            function utf8Encode(str) {
                const s = String(str);
                const bytes = [];
                for (let i = 0; i < s.length; i++) {
                    let c = s.charCodeAt(i);
                    if (c < 0x80) {
                        bytes.push(c);
                    } else if (c < 0x800) {
                        bytes.push(0xc0 | (c >> 6), 0x80 | (c & 0x3f));
                    } else if (c < 0xd800 || c >= 0xe000) {
                        bytes.push(0xe0 | (c >> 12), 0x80 | ((c >> 6) & 0x3f), 0x80 | (c & 0x3f));
                    } else {
                        i++;
                        c = 0x10000 + (((c & 0x3ff) << 10) | (s.charCodeAt(i) & 0x3ff));
                        bytes.push(
                            0xf0 | (c >> 18),
                            0x80 | ((c >> 12) & 0x3f),
                            0x80 | ((c >> 6) & 0x3f),
                            0x80 | (c & 0x3f)
                        );
                    }
                }
                return new Uint8Array(bytes);
            }

            function utf8Decode(bytes) {
                let out = '';
                let i = 0;
                while (i < bytes.length) {
                    const b0 = bytes[i++];
                    if (b0 < 0x80) {
                        out += String.fromCharCode(b0);
                    } else if ((b0 & 0xe0) === 0xc0 && i < bytes.length) {
                        const b1 = bytes[i++];
                        out += String.fromCharCode(((b0 & 0x1f) << 6) | (b1 & 0x3f));
                    } else if ((b0 & 0xf0) === 0xe0 && i + 1 < bytes.length) {
                        const b1 = bytes[i++];
                        const b2 = bytes[i++];
                        out += String.fromCharCode(((b0 & 0x0f) << 12) | ((b1 & 0x3f) << 6) | (b2 & 0x3f));
                    } else if ((b0 & 0xf8) === 0xf0 && i + 2 < bytes.length) {
                        const b1 = bytes[i++];
                        const b2 = bytes[i++];
                        const b3 = bytes[i++];
                        let cp = ((b0 & 0x07) << 18) | ((b1 & 0x3f) << 12) | ((b2 & 0x3f) << 6) | (b3 & 0x3f);
                        cp -= 0x10000;
                        out += String.fromCharCode(0xd800 + (cp >> 10), 0xdc00 + (cp & 0x3ff));
                    } else {
                        out += '\ufffd';
                    }
                }
                return out;
            }

            if (typeof TextEncoder === 'undefined') {
                globalThis.TextEncoder = class TextEncoder {
                    encode(str = '') { return utf8Encode(str); }
                };
            }
            if (typeof TextDecoder === 'undefined') {
                globalThis.TextDecoder = class TextDecoder {
                    decode(buf) {
                        if (!buf) return '';
                        const u8 = buf instanceof Uint8Array ? buf : new Uint8Array(buf.buffer || buf);
                        return utf8Decode(u8);
                    }
                };
            }
            if (typeof atob === 'undefined') {
                globalThis.atob = function(str) {
                    const u8 = base64ToBytes(str);
                    let s = '';
                    for (let i = 0; i < u8.length; i++) s += String.fromCharCode(u8[i]);
                    return s;
                };
            }
            if (typeof btoa === 'undefined') {
                globalThis.btoa = function(str) {
                    const s = String(str);
                    const u8 = new Uint8Array(s.length);
                    for (let i = 0; i < s.length; i++) u8[i] = s.charCodeAt(i) & 0xff;
                    return bytesToBase64(u8);
                };
            }
            if (typeof URLSearchParams === 'undefined') {
                globalThis.URLSearchParams = class URLSearchParams {
                    constructor(init = '') {
                        this._entries = [];
                        if (typeof init === 'string') {
                            const s = init.startsWith('?') ? init.slice(1) : init;
                            for (const pair of s.split('&')) {
                                if (!pair) continue;
                                const idx = pair.indexOf('=');
                                const k = idx >= 0 ? pair.slice(0, idx) : pair;
                                const v = idx >= 0 ? pair.slice(idx + 1) : '';
                                this._entries.push([decodeURIComponent(k), decodeURIComponent(v)]);
                            }
                        } else if (init && typeof init === 'object') {
                            for (const [k, v] of Object.entries(init)) {
                                this._entries.push([String(k), String(v)]);
                            }
                        }
                    }
                    append(k, v) { this._entries.push([String(k), String(v)]); }
                    set(k, v) { this._entries = this._entries.filter(([ek]) => ek !== String(k)); this._entries.push([String(k), String(v)]); }
                    get(k) { const found = this._entries.find(([ek]) => ek === String(k)); return found ? found[1] : null; }
                    has(k) { return this._entries.some(([ek]) => ek === String(k)); }
                    delete(k) { this._entries = this._entries.filter(([ek]) => ek !== String(k)); }
                    toString() { return this._entries.map(([k, v]) => encodeURIComponent(k) + '=' + encodeURIComponent(v)).join('&'); }
                };
            }

            function extractBytes(v) {
                if (v == null) return new Uint8Array(0);
                if (typeof v === 'string') return utf8Encode(v);
                if (v instanceof Uint8Array) return v;
                if (v instanceof ArrayBuffer) return new Uint8Array(v);
                if (ArrayBuffer.isView(v)) return new Uint8Array(v.buffer, v.byteOffset, v.byteLength);
                if (Array.isArray(v)) return new Uint8Array(v);
                if (v && Array.isArray(v.data)) return new Uint8Array(v.data);
                return new Uint8Array(0);
            }

            function hexToBytes(hex) {
                const clean = String(hex || '').trim();
                const out = new Uint8Array(Math.floor(clean.length / 2));
                for (let i = 0; i + 1 < clean.length; i += 2) {
                    out[i >> 1] = parseInt(clean.slice(i, i + 2), 16) & 0xff;
                }
                return out;
            }

            function bytesToHex(u8) {
                let s = '';
                for (let i = 0; i < u8.length; i++) {
                    s += u8[i].toString(16).padStart(2, '0');
                }
                return s;
            }

            globalThis.__sonoraUtils = {
                buffer: {
                    from: function(input, enc) {
                        const e = String(enc || 'utf8').toLowerCase();
                        if (typeof input === 'string') {
                            if (e === 'base64') return base64ToBytes(input);
                            if (e === 'hex') return hexToBytes(input);
                            if (e === 'latin1' || e === 'binary') {
                                const out = new Uint8Array(input.length);
                                for (let i = 0; i < input.length; i++) out[i] = input.charCodeAt(i) & 0xff;
                                return out;
                            }
                            return utf8Encode(input);
                        }
                        return extractBytes(input);
                    },
                    bufToString: function(buf, enc) {
                        const u8 = extractBytes(buf);
                        const e = String(enc || 'utf8').toLowerCase();
                        if (e === 'base64') return bytesToBase64(u8);
                        if (e === 'hex') return bytesToHex(u8);
                        if (e === 'latin1' || e === 'binary') {
                            let s = '';
                            for (let i = 0; i < u8.length; i++) s += String.fromCharCode(u8[i]);
                            return s;
                        }
                        return utf8Decode(u8);
                    }
                },
                crypto: {
                    md5: function(input) {
                        if (typeof input === 'string') return __sonoraMd5(input, false);
                        return __sonoraMd5(bytesToBase64(extractBytes(input)), true);
                    },
                    randomBytes: function(size) {
                        return base64ToBytes(__sonoraRandomBytes(Number(size) || 0));
                    },
                    aesEncrypt: function(buf, mode, key, iv) {
                        const res = __sonoraAesEncrypt(
                            bytesToBase64(extractBytes(buf)),
                            String(mode || 'aes-128-cbc'),
                            bytesToBase64(extractBytes(key)),
                            bytesToBase64(extractBytes(iv))
                        );
                        return res == null ? null : base64ToBytes(res);
                    },
                    aesDecrypt: function(buf, mode, key, iv) {
                        const res = __sonoraAesDecrypt(
                            bytesToBase64(extractBytes(buf)),
                            String(mode || 'aes-128-cbc'),
                            bytesToBase64(extractBytes(key)),
                            bytesToBase64(extractBytes(iv))
                        );
                        return res == null ? null : base64ToBytes(res);
                    },
                    rsaEncrypt: function(buf, pemKey) {
                        const res = __sonoraRsaEncrypt(bytesToBase64(extractBytes(buf)), String(pemKey || ''));
                        return res == null ? null : base64ToBytes(res);
                    }
                },
                zlib: {
                    deflate: function(buf) {
                        const res = __sonoraZlibDeflate(bytesToBase64(extractBytes(buf)));
                        return res == null ? null : base64ToBytes(res);
                    },
                    inflate: function(buf) {
                        const res = __sonoraZlibInflate(bytesToBase64(extractBytes(buf)));
                        return res == null ? null : base64ToBytes(res);
                    }
                }
            };

            globalThis.__sonoraHttpCallbacks = {};
            globalThis.__sonoraCompleteHttp = function(reqId, errMsg, resp) {
                const cb = globalThis.__sonoraHttpCallbacks[reqId];
                delete globalThis.__sonoraHttpCallbacks[reqId];
                if (typeof cb !== 'function') return;
                if (errMsg != null) {
                    cb(new Error(String(errMsg)));
                    return;
                }
                const raw = String(resp.raw || '');
                const ct = String((resp.headers && resp.headers['content-type']) || '').toLowerCase();
                const trimmed = raw.trim();
                let parsedBody = raw;
                if (ct.includes('json') || trimmed.startsWith('{') || trimmed.startsWith('[')) {
                    try { parsedBody = JSON.parse(raw); } catch (_) { parsedBody = raw; }
                }
                const respObj = {
                    statusCode: resp.statusCode,
                    statusMessage: resp.statusMessage || '',
                    headers: resp.headers || {},
                    body: parsedBody,
                    raw: raw,
                    url: resp.url || ''
                };
                cb(null, respObj, parsedBody);
            };

            globalThis.__sonoraRequest = function(url, optionsOrCb, maybeCb) {
                let options = {};
                let cb = maybeCb;
                if (typeof optionsOrCb === 'function' && maybeCb === undefined) {
                    cb = optionsOrCb;
                } else if (optionsOrCb && typeof optionsOrCb === 'object') {
                    options = optionsOrCb;
                }
                const urlStr = String(url || '');
                if (!/^https?:\/\//i.test(urlStr)) {
                    if (typeof cb === 'function') {
                        cb(new Error('Unsupported or invalid URL (only http/https allowed): ' + urlStr));
                    }
                    return function() {};
                }
                const spec = {
                    url: urlStr,
                    method: options.method ? String(options.method) : 'GET',
                    headers: (options.headers && typeof options.headers === 'object') ? options.headers : {},
                    timeoutMs: typeof options.timeout === 'number' ? options.timeout : null
                };
                if (options.form && typeof options.form === 'object') {
                    const formMap = {};
                    for (const [k, v] of Object.entries(options.form)) formMap[k] = String(v);
                    spec.form = formMap;
                } else if (options.body != null) {
                    if (typeof options.body === 'string') {
                        spec.bodyText = options.body;
                    } else if (options.body instanceof Uint8Array || options.body instanceof ArrayBuffer || ArrayBuffer.isView(options.body)) {
                        spec.bodyBase64 = bytesToBase64(extractBytes(options.body));
                    } else if (typeof options.body === 'object') {
                        spec.bodyText = JSON.stringify(options.body);
                    }
                }
                const reqId = __sonoraStartHttp(JSON.stringify(spec));
                if (typeof cb === 'function') {
                    globalThis.__sonoraHttpCallbacks[reqId] = cb;
                }
                return function() {
                    delete globalThis.__sonoraHttpCallbacks[reqId];
                    __sonoraCancelHttp(reqId);
                };
            };
        })();
        """.trimIndent()
    }
}

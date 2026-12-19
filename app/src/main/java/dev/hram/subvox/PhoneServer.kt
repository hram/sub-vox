package dev.hram.subvox

import android.os.Handler
import android.os.Looper
import fi.iki.elonen.NanoHTTPD
import java.io.ByteArrayInputStream
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import org.json.JSONException
import org.json.JSONObject

internal class PhoneServer(private val activity: MainActivity, addresses: List<String>) : NanoHTTPD(8088) {
    private val token = android.util.Base64.encodeToString(ByteArray(24).also { SecureRandom().nextBytes(it) },
        android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING)
    val links = addresses.map { "http://$it:8088/#$token" }
    private val console = activity.assets.open("console.html").bufferedReader().use { it.readText() }
    private val mcp = McpEndpoint(activity, ::onMain)
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var enabled = true

    init {
        setAsyncRunner(ConnectionPool())
    }

    override fun stop() {
        enabled = false
        super.stop()
    }

    override fun serve(session: IHTTPSession): Response {
        val origin = session.headers["origin"]
        val host = session.headers["host"].orEmpty()
        if (origin != null && (!host.matches(Regex("[a-zA-Z0-9.:-]+")) || origin !in setOf("http://$host", "https://$host"))) {
            return error(Response.Status.FORBIDDEN, "origin_not_allowed")
        }
        if (session.method == Method.GET && session.uri == "/") {
            return secured(newFixedLengthResponse(Response.Status.OK, "text/html; charset=utf-8", console))
        }

        val header = session.headers["authorization"].orEmpty()
        if (!MessageDigest.isEqual(header.toByteArray(), "Bearer $token".toByteArray())) {
            return error(Response.Status.UNAUTHORIZED, "unauthorized")
        }

        return try {
            when {
                session.method == Method.GET && session.uri == "/api/preview" -> {
                    val jpeg = activity.jpeg() ?: return error(Response.Status.SERVICE_UNAVAILABLE, "camera_not_ready")
                    secured(newFixedLengthResponse(Response.Status.OK, "image/jpeg", ByteArrayInputStream(jpeg), jpeg.size.toLong()))
                }
                session.method == Method.GET && session.uri == "/api/state" -> json(onMain(activity::state))
                session.method == Method.POST && session.uri == "/api/region" -> {
                    val region = Region.parse(body(session))
                    json(onMain { activity.setRegion(region); activity.state() })
                }
                session.method == Method.POST && session.uri == "/api/reading" -> {
                    val active = body(session).get("active") as Boolean
                    json(onMain { activity.setReading(active); activity.state() })
                }
                session.method == Method.POST && session.uri == "/api/focus" -> {
                    val lock = body(session).optBoolean("lock")
                    val (code, value) = onMain { activity.focus(lock) }
                    json(value, Response.Status.lookup(code) ?: Response.Status.INTERNAL_ERROR)
                }
                session.method == Method.POST && session.uri == "/api/lens" -> {
                    val lens = requireNotNull(Lens.parse(body(session).getString("lens")))
                    json(onMain { activity.setLens(lens); activity.state() })
                }
                session.method == Method.POST && session.uri == "/api/torch" -> {
                    val enabled = body(session).get("enabled") as Boolean
                    json(onMain { activity.setTorch(enabled); activity.state() })
                }
                session.method == Method.POST && session.uri == "/mcp" -> {
                    val request = body(session)
                    val reply = mcp.handle(request)
                    if (reply == null) secured(newFixedLengthResponse(Response.Status.ACCEPTED, MIME_PLAINTEXT, ""))
                    else json(reply)
                }
                session.uri == "/mcp" -> error(Response.Status.METHOD_NOT_ALLOWED, "POST required").apply {
                    addHeader("Allow", "POST")
                }
                else -> error(Response.Status.NOT_FOUND, "not_found")
            }
        } catch (_: TimeoutException) {
            error(Response.Status.SERVICE_UNAVAILABLE, "phone_busy")
        } catch (e: IllegalStateException) {
            error(Response.Status.CONFLICT, e.message ?: "operation_unavailable")
        } catch (_: IllegalArgumentException) {
            error(Response.Status.BAD_REQUEST, "invalid_arguments")
        } catch (_: ClassCastException) {
            error(Response.Status.BAD_REQUEST, "invalid_arguments")
        } catch (_: JSONException) {
            error(Response.Status.BAD_REQUEST, "invalid_json")
        } catch (_: Exception) {
            error(Response.Status.INTERNAL_ERROR, "request_failed")
        }
    }

    private fun body(session: IHTTPSession): JSONObject {
        val length = session.headers["content-length"]?.toIntOrNull() ?: 0
        require(length in 0..16_384 && "transfer-encoding" !in session.headers)
        val bytes = ByteArray(length)
        var offset = 0
        while (offset < length) {
            val n = session.inputStream.read(bytes, offset, length - offset)
            require(n > 0)
            offset += n
        }
        return if (length == 0) JSONObject() else JSONObject(bytes.toString(Charsets.UTF_8))
    }

    private fun <T> onMain(action: () -> T): T {
        val task = FutureTask { check(enabled) { "web_access_disabled" }; action() }
        main.post(task)
        return try {
            task.get(3, TimeUnit.SECONDS)
        } catch (e: ExecutionException) {
            throw e.cause ?: e
        } catch (e: TimeoutException) {
            task.cancel(false)
            throw e
        } catch (e: InterruptedException) {
            task.cancel(false)
            Thread.currentThread().interrupt()
            throw e
        }
    }

    private fun json(body: JSONObject, status: Response.Status = Response.Status.OK) =
        secured(newFixedLengthResponse(status, "application/json; charset=utf-8", body.toString()))

    private fun error(status: Response.Status, reason: String) = json(JSONObject().put("error", reason), status)

    private fun secured(response: Response) = response.apply {
        closeConnection(true)
        addHeader("Cache-Control", "no-store")
        addHeader("X-Content-Type-Options", "nosniff")
        addHeader("Referrer-Policy", "no-referrer")
        addHeader("Content-Security-Policy", "default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; img-src blob:; connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'")
    }

    private class ConnectionPool : AsyncRunner {
        private val clients = ConcurrentHashMap.newKeySet<ClientHandler>()
        private val workers = ThreadPoolExecutor(0, 8, 15, TimeUnit.SECONDS, SynchronousQueue())

        override fun exec(handler: ClientHandler) {
            clients.add(handler)
            try {
                workers.execute(handler)
            } catch (_: RejectedExecutionException) {
                clients.remove(handler)
                handler.close()
            }
        }

        override fun closed(handler: ClientHandler) {
            clients.remove(handler)
        }

        override fun closeAll() {
            workers.shutdownNow()
            clients.forEach { it.close() }
            clients.clear()
        }
    }
}


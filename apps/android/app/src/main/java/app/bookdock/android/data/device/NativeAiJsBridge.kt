package app.bookdock.android.data.device

import android.content.Context
import org.json.JSONObject

/**
 * Abstraction over `packages/shared/src/native-ai.ts` (`globalThis.BookDockAI`) so
 * [ReaderAiStore]'s local tool loop can be unit-tested on the JVM without WebView.
 */
interface NativeAiSession {
    suspend fun next(resultJson: String): String
    suspend fun event(rawEventJson: String): String
    suspend fun finish(): String
    suspend fun dispose()
}

interface NativeAiEngine {
    suspend fun start(inputJson: String): NativeAiSession
}

/**
 * Wrapper around `assets/reader/native-ai.js` (`globalThis.BookDockAI`) backed by the shared
 * [NativeJsHost], mirroring iOS `JavaScriptCore` usage in `ReaderAI.localAnswer(...)`.
 */
class NativeAiJsBridge internal constructor(
    private val host: NativeJsHost,
    private val ownsHost: Boolean,
) : NativeAiEngine {
    constructor(context: Context) : this(NativeJsHost(context), ownsHost = true)

    private suspend fun callAi(action: String, sessionId: String, arg: String): String {
        val req = JSONObject()
            .put("action", action)
            .put("sessionId", sessionId)
            .put("arg", arg)
            .toString()
        val expression = """
            (function(req) {
              if (!globalThis.__bookdockAiSessions) {
                globalThis.__bookdockAiSessions = new Map();
                globalThis.__bookdockAiNextId = 1;
              }
              const sessions = globalThis.__bookdockAiSessions;
              if (req.action === "start") {
                const id = String(globalThis.__bookdockAiNextId++);
                sessions.set(id, globalThis.BookDockAI.start(req.arg));
                return id;
              }
              if (req.action === "dispose") {
                sessions.delete(req.sessionId);
                return "";
              }
              const session = sessions.get(req.sessionId);
              if (!session) throw new Error("Missing AI session");
              if (req.action === "next") return session.next(req.arg);
              if (req.action === "event") return session.event(req.arg);
              if (req.action === "finish") return session.finish();
              throw new Error("Unknown AI action");
            })($req)
        """.trimIndent()
        return host.evalString(NativeJsHost.BUNDLE_AI, expression, timeoutMs = 15_000L)
    }

    override suspend fun start(inputJson: String): NativeAiSession {
        val sessionId = callAi("start", "", inputJson)
        return object : NativeAiSession {
            override suspend fun next(resultJson: String): String =
                callAi("next", sessionId, resultJson)

            override suspend fun event(rawEventJson: String): String =
                callAi("event", sessionId, rawEventJson)

            override suspend fun finish(): String =
                callAi("finish", sessionId, "")

            override suspend fun dispose() {
                runCatching { callAi("dispose", sessionId, "") }
            }
        }
    }

    fun dispose() {
        if (ownsHost) host.dispose()
    }
}

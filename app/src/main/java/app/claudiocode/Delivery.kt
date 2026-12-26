package app.claudiocode

import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException

/** Decisions of the send and receive path that are easy to get wrong and cheap to test (audit 24.12). */
object Delivery {
    /** One dictation segment to the relay: one repeat, and the caller always learns about a loss. */
    fun postSeg(http: OkHttpClient, req: Request, later: (Long, () -> Unit) -> Unit,
                onRetry: (String) -> Unit, onLost: (String) -> Unit, attempt: Int = 0) {
        http.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                val why = e.message?.take(40) ?: "?"
                if (attempt == 0) { onRetry(why); later(3000L) { postSeg(http, req, later, onRetry, onLost, 1) } }
                else onLost(why)
            }
            override fun onResponse(call: Call, response: Response) {
                val code = response.code
                response.close()
                if (code in 200..299) return
                // The relay answered but did not take the segment: 5xx may pass on a repeat, 4xx will not.
                if (code >= 500 && attempt == 0) { onRetry("HTTP $code"); later(3000L) { postSeg(http, req, later, onRetry, onLost, 1) } }
                else onLost("HTTP $code")
            }
        })
    }

    /**
     * From which server time to catch up after a restart: the newest part that really played,
     * pulled below anything that arrived earlier and still waits (queued, held, failed download).
     */
    fun floor(playedMax: Long, waiting: Iterable<Long>): Long {
        val oldest = waiting.filter { it > 0 }.minOrNull() ?: return playedMax
        return minOf(playedMax, oldest - 1)
    }

    /** The phone's own id of a message: the same for its repeats, new for every new message. */
    fun newId(): String = java.util.UUID.randomUUID().toString()

    /** Whom a repeated or saved message goes to. */
    fun retryTarget(first: String, now: String): String = first.ifEmpty { now }

    /** Is a failed audio download worth another try. */
    fun audioRetry(code: Int, attempt: Int): Boolean = attempt < 3 && code != 404
}

// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.providers

import androidx.annotation.CallSuper
import com.fasterxml.jackson.databind.ObjectMapper
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.util.AbstractMap.SimpleEntry

/** Network requests are tagged by provider so cancellation covers queued and running calls. */
abstract class BaseProvider(private val client: OkHttpClient, mapper: ObjectMapper) {
    @JvmField protected val mapper: ObjectMapper = mapper

    protected fun enqueue(request: Request, callback: Callback?): Call {
        val call = client.newCall(request.newBuilder().tag(javaClass).build())
        if (callback != null) call.enqueue(callback)
        return call
    }

    @CallSuper
    open fun cancel() {
        val providerClass = javaClass
        val dispatcher = client.dispatcher
        dispatcher.executorService.execute {
            (dispatcher.queuedCalls() + dispatcher.runningCalls()).forEach { call ->
                if (call.request().tag() == providerClass) call.cancel()
            }
        }
    }

    protected fun buildQuery(valuePairs: List<SimpleEntry<String, String>>): String =
        valuePairs.joinToString("&") { (key, value) ->
            "${URLEncoder.encode(key, "UTF-8")}=${URLEncoder.encode(value, "UTF-8")}"
        }
}

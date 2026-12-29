package com.liskovsoft.youtubeapi.common

import com.liskovsoft.googlecommon.common.converters.gson.GsonConverterFactory
import com.liskovsoft.googlecommon.common.helpers.RetrofitHelper
import com.liskovsoft.googlecommon.common.helpers.RetrofitOkHttpHelper
import com.liskovsoft.sharedutils.prefs.GlobalPreferences
import com.liskovsoft.youtubeapi.app.AppService
import com.liskovsoft.youtubeapi.app.models.cached.AppInfoCached
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.rules.ExternalResource
import org.robolectric.RuntimeEnvironment
import retrofit2.Retrofit
import java.util.Collections

/**
 * In place of the network, after the app's interceptors: signed in, with the visitor id [VISITOR]
 * @param answer to each request
 */
class FakeNetworkRule(private val answer: (Request) -> Response) : ExternalResource() {
    /**
     * The requests, as they'd be sent
     */
    val asked: MutableList<Request> = Collections.synchronizedList(mutableListOf())
    val retrofit: Retrofit by lazy {
        val client = RetrofitOkHttpHelper.client.newBuilder().addInterceptor(Interceptor { chain ->
            val request = chain.request()
            asked.add(request)
            answer(request)
        }).build()

        Retrofit.Builder().baseUrl("https://www.youtube.com").client(client).addConverterFactory(GsonConverterFactory.create()).build()
    }
    private var appInfo: Any? = null

    override fun before() {
        GlobalPreferences.instance(RuntimeEnvironment.getApplication())
        RetrofitOkHttpHelper.authHeaders["Authorization"] = "Bearer account"
        appInfo = setAppInfo(AppInfoCached.fromString("player%aic%client%aic%$VISITOR%aic%room"), System.currentTimeMillis())
    }

    override fun after() {
        RetrofitHelper.takeFailureReason()
        RetrofitOkHttpHelper.authHeaders.clear()
        setAppInfo(appInfo, 0)
    }

    fun assertAsked(vararg paths: String) {
        assertEquals(paths.toList(), asked.map { it.url.encodedPath })
    }

    /**
     * The visitor id is the app info's, which is a request too
     * @return the one it had
     */
    private fun setAppInfo(appInfo: Any?, updateTimeMs: Long): Any? {
        val core = AppService::class.java.getDeclaredField("mAppServiceCore").apply { isAccessible = true }.get(AppService.instance())
        val field = core.javaClass.getDeclaredField("mAppInfo").apply { isAccessible = true }
        val previous = field.get(core)
        field.set(core, appInfo)
        core.javaClass.getDeclaredField("mAppInfoUpdateTimeMs").apply { isAccessible = true }.setLong(core, updateTimeMs)

        return previous
    }

    companion object {
        const val VISITOR = "visitor"

        fun answer(request: Request, code: Int, body: String): Response {
            return Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("")
                .body(body.toResponseBody("application/json".toMediaType())).build()
        }

        fun readBody(request: Request): String = Buffer().also { request.body?.writeTo(it) }.readUtf8()
    }
}

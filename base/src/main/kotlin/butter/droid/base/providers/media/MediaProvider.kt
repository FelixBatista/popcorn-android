// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.providers.media

import android.content.Context
import butter.droid.base.ButterApplication
import butter.droid.base.R
import butter.droid.base.content.preferences.Prefs
import butter.droid.base.manager.updater.DhtManager
import butter.droid.base.providers.BaseProvider
import butter.droid.base.providers.media.models.Genre
import butter.droid.base.providers.media.models.Media
import butter.droid.base.providers.subs.SubsProvider
import butter.droid.base.utils.LocaleUtils
import butter.droid.base.utils.PrefUtils
import com.fasterxml.jackson.databind.ObjectMapper
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import timber.log.Timber
import java.io.IOException
import java.util.AbstractMap.SimpleEntry

/** Base contract for catalog providers, including the configurable legacy endpoints. */
abstract class MediaProvider(
    context: Context,
    client: OkHttpClient,
    mapper: ObjectMapper,
    @Suppress("UNUSED_PARAMETER") dhtManager: DhtManager?,
    private val subsProvider: SubsProvider?,
    apiUrls: Array<String>?,
    private val itemsPath: String,
    private val itemDetailsPath: String,
    @Suppress("UNUSED_PARAMETER") currentApi: Int?
) : BaseProvider(client, mapper) {
    @JvmField protected val context: Context = context
    private val fallbackApiUrls = apiUrls?.copyOf() ?: emptyArray()

    protected open fun getApiUrls(): Array<String> = fallbackApiUrls.copyOf()

    open fun getList(filters: Filters?, callback: Callback) = getList(null, filters, callback)

    open fun getList(existingList: ArrayList<Media>?, filters: Filters?, callback: Callback) {
        val currentList = ArrayList(existingList.orEmpty())
        val effective = filters ?: Filters()
        val params = mutableListOf(SimpleEntry("limit", "30"))
        effective.keywords?.let { params.add(SimpleEntry("keywords", it)) }
        effective.genre?.let { params.add(SimpleEntry("genre", it)) }
        params.add(SimpleEntry("order", if (effective.order == Filters.Order.ASC) "1" else "-1"))
        val (locale, contentLocale, contentOnly) = locales()
        params.add(SimpleEntry("locale", locale))
        if (locale != contentLocale) params.add(SimpleEntry("contentLocale", contentLocale))
        if (!contentOnly) params.add(SimpleEntry("showAll", "1"))
        val sort = when (effective.sort) {
            Filters.Sort.POPULARITY -> "popularity"
            Filters.Sort.YEAR -> "year"
            Filters.Sort.DATE -> "last added"
            Filters.Sort.RATING -> "rating"
            Filters.Sort.ALPHABET -> "name"
            Filters.Sort.TRENDING -> "trending"
        }
        params.add(SimpleEntry("sort", sort))
        request(getApiUrls(), itemsPath + (effective.page ?: 1) + "?" + buildQuery(params), callback) { body ->
            callback.onSuccess(effective, getResponseFormattedList(body, currentList))
        }
    }

    open fun getDetail(currentList: ArrayList<Media>?, index: Int?, callback: Callback) {
        val id = index?.let { currentList?.getOrNull(it)?.videoId }
        if (id == null) {
            callback.onFailure(IOException("Invalid media detail selection"))
            return
        }
        val (locale, contentLocale, contentOnly) = locales()
        val params = mutableListOf(SimpleEntry("locale", locale), SimpleEntry("contentLocale", contentLocale))
        if (!contentOnly) params.add(SimpleEntry("showAll", "1"))
        request(getApiUrls(), itemDetailsPath + id + "?" + buildQuery(params), callback) { body ->
            val items = getResponseDetailsFormattedList(body)
            if (items.isEmpty()) throw IOException("Empty list")
            enrichDetails(items, callback)
        }
    }

    private fun locales(): Triple<String, String, Boolean> {
        val language = PrefUtils.get(context, Prefs.LOCALE, ButterApplication.getSystemLanguage())
        val content = PrefUtils.get(context, Prefs.CONTENT_LOCALE, language)
        return Triple(
            LocaleUtils.toLocale(language).language,
            LocaleUtils.toLocale(content).language,
            PrefUtils.get(context, Prefs.CONTENT_LOCALE_ONLY, false)
        )
    }

    private fun request(urls: Array<String>, path: String, callback: Callback, consume: (String) -> Unit) {
        if (urls.isEmpty()) {
            callback.onFailure(IOException("No compatible catalog API source configured"))
            return
        }
        fun fetch(index: Int) {
            val request = try {
                Request.Builder().url(urls[index] + path).build()
            } catch (e: IllegalArgumentException) {
                if (index + 1 < urls.size) fetch(index + 1) else callback.onFailure(e)
                return
            }
            Timber.d("Making catalog request to %s", request.url)
            enqueue(request, object : okhttp3.Callback {
                private fun failed(error: Exception) {
                    if (index + 1 < urls.size && error.message != "Canceled") fetch(index + 1)
                    else callback.onFailure(error)
                }

                override fun onFailure(call: Call, e: IOException) = failed(e)

                override fun onResponse(call: Call, response: Response) {
                    response.use {
                        try {
                            val body = it.body
                            if (!it.isSuccessful || body == null) throw IOException("Couldn't connect to API")
                            val json = CatalogJson.read(body)
                            if (json.isEmpty()) throw IOException("Empty response")
                            consume(json)
                        } catch (e: Exception) {
                            failed(e)
                        }
                    }
                }
            })
        }
        fetch(0)
    }

    open fun getLoadingMessage(): Int = R.string.loading

    @Throws(IOException::class)
    open fun getResponseFormattedList(responseStr: String, currentList: ArrayList<Media>): ArrayList<Media> = arrayListOf()

    @Throws(IOException::class)
    open fun getResponseDetailsFormattedList(responseStr: String): ArrayList<Media> = arrayListOf()

    protected open fun enrichDetails(formattedData: ArrayList<Media>, callback: Callback) =
        callback.onSuccess(null, formattedData)

    open fun getNavigation(): List<NavInfo> = emptyList()
    open fun getDefaultNavigationIndex(): Int = 1
    open fun getGenres(): List<Genre> = emptyList()
    fun getSubsProvider(): SubsProvider? = subsProvider
    fun hasSubsProvider(): Boolean = subsProvider?.isAvailable() == true

    interface Callback {
        fun onSuccess(filters: Filters?, items: ArrayList<Media>?)
        fun onFailure(e: Exception?)
    }

    class Filters() {
        var keywords: String? = null
        var genre: String? = null
        var order = Order.DESC
        var sort = Sort.POPULARITY
        var page: Int? = null

        constructor(filters: Filters) : this() {
            keywords = filters.keywords
            genre = filters.genre
            order = filters.order
            sort = filters.sort
            page = filters.page
        }

        enum class Order { ASC, DESC }
        enum class Sort { POPULARITY, YEAR, DATE, RATING, ALPHABET, TRENDING }
    }

    class NavInfo(
        val id: Int,
        val filter: Filters.Sort,
        val order: Filters.Order,
        val label: String,
        icon: Int?
    ) {
        val icon: Int = icon ?: 0
    }
}

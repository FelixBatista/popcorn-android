// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.providers.media

import android.content.Context
import butter.droid.base.BuildConfig
import butter.droid.base.R
import butter.droid.base.content.preferences.ServiceEndpoints
import butter.droid.base.manager.updater.DhtManager
import butter.droid.base.providers.media.models.Genre
import butter.droid.base.providers.media.models.Media
import butter.droid.base.providers.media.response.AnimeDetailsReponse
import butter.droid.base.providers.media.response.AnimeResponse
import butter.droid.base.providers.media.response.models.anime.Anime
import butter.droid.base.providers.media.response.models.anime.AnimeDetails
import butter.droid.base.providers.subs.SubsProvider
import com.fasterxml.jackson.databind.ObjectMapper
import okhttp3.OkHttpClient
import java.io.IOException

class AnimeProvider(
    context: Context, client: OkHttpClient, mapper: ObjectMapper,
    dhtManager: DhtManager?, subsProvider: SubsProvider?
) : MediaProvider(context, client, mapper, dhtManager, subsProvider, BuildConfig.ANIME_URLS, "animes/", "anime/", 0) {
    override fun getApiUrls(): Array<String> {
        val url = ServiceEndpoints.anime(context)
        return if (url.isEmpty()) emptyArray() else arrayOf(url)
    }

    @Throws(IOException::class)
    override fun getResponseFormattedList(responseStr: String, currentList: ArrayList<Media>): ArrayList<Media> {
        val list: List<Anime> = mapper.readValue(responseStr, mapper.typeFactory.constructCollectionType(List::class.java, Anime::class.java))
        return if (list.isEmpty()) currentList else AnimeResponse(list).formatListForPopcorn(context, currentList, this, getSubsProvider())
    }

    @Throws(IOException::class)
    override fun getResponseDetailsFormattedList(responseStr: String): ArrayList<Media> {
        val detail = mapper.readValue(responseStr, AnimeDetails::class.java)
        return AnimeDetailsReponse().formatDetailForPopcorn(context, detail, this, null)
    }

    override fun getLoadingMessage() = R.string.loading_data
    override fun getNavigation(): List<NavInfo> = listOf(
        NavInfo(R.id.anime_filter_popular, Filters.Sort.POPULARITY, Filters.Order.DESC, context.getString(R.string.popular), R.drawable.anime_filter_popular),
        NavInfo(R.id.anime_filter_year, Filters.Sort.YEAR, Filters.Order.DESC, context.getString(R.string.year), R.drawable.anime_filter_year),
        NavInfo(R.id.anime_filter_a_to_z, Filters.Sort.ALPHABET, Filters.Order.DESC, context.getString(R.string.a_to_z), R.drawable.anime_filter_a_to_z)
    )
    override fun getGenres(): List<Genre> = listOf(
        Genre("All", R.string.genre_all),
        Genre("Action", R.string.genre_action),
        Genre("Adventure", R.string.genre_adventure),
        Genre("Racing", R.string.genre_cars),
        Genre("Comedy", R.string.genre_comedy),
        Genre("Dementia", R.string.genre_dementia),
        Genre("Demons", R.string.genre_demons),
        Genre("Drama", R.string.genre_drama),
        Genre("Ecchi", R.string.genre_ecchi),
        Genre("Fantasy", R.string.genre_fantasy),
        Genre("Game", R.string.genre_game),
        Genre("Gender Bender", R.string.gender_bender),
        Genre("Gore", R.string.gore),
        Genre("Harem", R.string.genre_harem),
        Genre("Historical", R.string.genre_history),
        Genre("Horror", R.string.genre_horror),
        Genre("Kids", R.string.genre_kids),
        Genre("Magic", R.string.genre_magic),
        Genre("Mahou Shoujo", R.string.mahou_shoujo),
        Genre("Mahou Shounen", R.string.mahou_shounen),
        Genre("Martial Arts", R.string.genre_martial_arts),
        Genre("Mecha", R.string.genre_mecha),
        Genre("Military", R.string.genre_military),
        Genre("Music", R.string.genre_music),
        Genre("Mystery", R.string.genre_mystery),
        Genre("Parody", R.string.genre_parody),
        Genre("Police", R.string.genre_police),
        Genre("Psychological", R.string.genre_psychological),
        Genre("Romance", R.string.genre_romance),
        Genre("Samurai", R.string.genre_samurai),
        Genre("School", R.string.genre_school),
        Genre("Sci-Fi", R.string.genre_sci_fi),
        Genre("Shoujo Ai", R.string.genre_shoujo_ai),
        Genre("Shounen Ai", R.string.genre_shounen_ai),
        Genre("Slice of Life", R.string.genre_slice_of_life),
        Genre("Space", R.string.genre_space),
        Genre("Sports", R.string.genre_sport),
        Genre("Super Power", R.string.genre_super_power),
        Genre("Supernatural", R.string.genre_supernatural),
        Genre("Thriller", R.string.genre_thriller),
        Genre("Vampire", R.string.genre_vampire),
        Genre("Yuri", R.string.genre_yuri)
    )

    companion object {
        @JvmStatic fun hasConfiguredCatalog(context: Context): Boolean = ServiceEndpoints.anime(context).isNotEmpty()
    }
}

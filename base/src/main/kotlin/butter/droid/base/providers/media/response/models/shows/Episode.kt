// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.providers.media.response.models.shows

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonProperty
import butter.droid.base.providers.media.response.models.common.Torrents

@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonIgnoreProperties(ignoreUnknown=true)
open class Episode {
    private var torrentsValue: Torrents? = null
    private var watchedValue: Watched? = null
    private var firstAiredValue: Int = 0
    private var dateBasedValue: Boolean = false
    private var overviewValue: String? = null
    private var titleValue: String? = null
    private var episodeValue: Int = 0
    private var seasonValue: Int = 0
    private var tvdbIdValue: Int = 0
    private var localeValue: EpisodeLocale? = null

    @JsonProperty("torrents")
    open fun getTorrents(): Torrents? = torrentsValue

    @JsonProperty("torrents")
    open fun setTorrents(torrents: Torrents?) { torrentsValue = torrents }

    @JsonProperty("watched")
    open fun getWatched(): Watched? = watchedValue

    @JsonProperty("watched")
    open fun setWatched(watched: Watched?) { watchedValue = watched }

    @JsonProperty("first_aired")
    open fun getFirstAired(): Int = firstAiredValue

    @JsonProperty("first_aired")
    open fun setFirstAired(firstAired: Int) { firstAiredValue = firstAired }

    @JsonProperty("date_based")
    open fun isDateBased(): Boolean = dateBasedValue

    @JsonProperty("date_based")
    open fun setDateBased(dateBased: Boolean) { dateBasedValue = dateBased }

    @JsonProperty("overview")
    open fun getOverview(): String? = overviewValue

    @JsonProperty("overview")
    open fun setOverview(overview: String?) { overviewValue = overview }

    @JsonProperty("title")
    open fun getTitle(): String? = titleValue

    @JsonProperty("title")
    open fun setTitle(title: String?) { titleValue = title }

    @JsonProperty("episode")
    open fun getEpisode(): Int = episodeValue

    @JsonProperty("episode")
    open fun setEpisode(episode: Int) { episodeValue = episode }

    @JsonProperty("season")
    open fun getSeason(): Int = seasonValue

    @JsonProperty("season")
    open fun setSeason(season: Int) { seasonValue = season }

    @JsonProperty("locale")
    open fun getLocale(): EpisodeLocale? = localeValue

    @JsonProperty("locale")
    open fun setLocale(locale: EpisodeLocale?) { localeValue = locale }

    @JsonProperty("tvdb_id")
    open fun getTvdbId(): Int = tvdbIdValue

    @JsonProperty("tvdb_id")
    open fun setTvdbId(tvdbId: Int) { tvdbIdValue = tvdbId }
}

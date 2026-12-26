// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.providers.media.response.models.anime

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonProperty
import butter.droid.base.providers.media.response.models.common.Torrents

@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonIgnoreProperties(ignoreUnknown=true)
open class Episode {
    private var tvdbIdValue: String? = null
    private var overviewValue: String? = null
    private var episodeValue: String? = null
    private var seasonValue: String? = null
    private var torrentsValue: Torrents? = null
    private var titleValue: String? = null

    @JsonProperty("tvdb_id")
    open fun getTvdbId(): String? = tvdbIdValue

    @JsonProperty("tvdb_id")
    open fun setTvdbId(tvdbId: String?) { tvdbIdValue = tvdbId }

    @JsonProperty("overview")
    open fun getOverview(): String? = overviewValue

    @JsonProperty("overview")
    open fun setOverview(overview: String?) { overviewValue = overview }

    @JsonProperty("episode")
    open fun getEpisode(): String? = episodeValue

    @JsonProperty("episode")
    open fun setEpisode(episode: String?) { episodeValue = episode }

    @JsonProperty("season")
    open fun getSeason(): String? = seasonValue

    @JsonProperty("season")
    open fun setSeason(season: String?) { seasonValue = season }

    @JsonProperty("torrents")
    open fun getTorrents(): Torrents? = torrentsValue

    @JsonProperty("torrents")
    open fun setTorrents(torrents: Torrents?) { torrentsValue = torrents }

    @JsonProperty("title")
    open fun getTitle(): String? = titleValue

    @JsonProperty("title")
    open fun setTitle(title: String?) { titleValue = title }
}

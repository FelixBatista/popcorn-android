// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.providers.media.response.models.shows

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonProperty
import butter.droid.base.providers.media.response.models.common.Locale

@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonIgnoreProperties(ignoreUnknown=true)
open class ShowDetails : Show() {
    private var synopsisValue: String? = null
    private var runtimeValue: String? = null
    private var countryValue: String? = null
    private var networkValue: String? = null
    private var airDayValue: String? = null
    private var airTimeValue: String? = null
    private var statusValue: String? = null
    private var lastUpdatedValue: Long = 0L
    private var vValue: Int = 0
    private var episodesValue: MutableList<Episode>? = arrayListOf()
    private var genresValue: MutableList<String>? = arrayListOf()
    private var localeValue: Locale? = null

    @JsonProperty("synopsis")
    open fun getSynopsis(): String? = synopsisValue

    @JsonProperty("synopsis")
    open fun setSynopsis(synopsis: String?) { synopsisValue = synopsis }

    @JsonProperty("runtime")
    open fun getRuntime(): String? = runtimeValue

    @JsonProperty("runtime")
    open fun setRuntime(runtime: String?) { runtimeValue = runtime }

    @JsonProperty("country")
    open fun getCountry(): String? = countryValue

    @JsonProperty("country")
    open fun setCountry(country: String?) { countryValue = country }

    @JsonProperty("network")
    open fun getNetwork(): String? = networkValue

    @JsonProperty("network")
    open fun setNetwork(network: String?) { networkValue = network }

    @JsonProperty("air_day")
    open fun getAirDay(): String? = airDayValue

    @JsonProperty("air_day")
    open fun setAirDay(airDay: String?) { airDayValue = airDay }

    @JsonProperty("air_time")
    open fun getAirTime(): String? = airTimeValue

    @JsonProperty("air_time")
    open fun setAirTime(airTime: String?) { airTimeValue = airTime }

    @JsonProperty("status")
    open fun getStatus(): String? = statusValue

    @JsonProperty("status")
    open fun setStatus(status: String?) { statusValue = status }

    @JsonProperty("last_updated")
    open fun getLastUpdated(): Long = lastUpdatedValue

    @JsonProperty("last_updated")
    open fun setLastUpdated(lastUpdated: Long) { lastUpdatedValue = lastUpdated }

    @JsonProperty("__v")
    open fun getV(): Int = vValue

    @JsonProperty("__v")
    open fun setV(v: Int) { vValue = v }

    @JsonProperty("episodes")
    open fun getEpisodes(): MutableList<Episode>? = episodesValue

    @JsonProperty("episodes")
    open fun setEpisodes(episodes: MutableList<Episode>?) { episodesValue = episodes }

    @JsonProperty("genres")
    open fun getGenres(): MutableList<String>? = genresValue

    @JsonProperty("genres")
    open fun setGenres(genres: MutableList<String>?) { genresValue = genres }

    @JsonProperty("locale")
    override fun getLocale(): Locale? = localeValue

    @JsonProperty("locale")
    override fun setLocale(locale: Locale?) { localeValue = locale }
}

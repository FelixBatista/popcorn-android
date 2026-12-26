// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.providers.media.response.models.anime

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonProperty

@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonIgnoreProperties(ignoreUnknown=true)
open class AnimeDetails : Anime() {
    private var synopsisValue: String? = null
    private var runtimeValue: String? = null
    private var statusValue: String? = null
    private var lastUpdatedValue: Long = 0L
    private var vValue: Int = 0
    private var episodesValue: MutableList<Episode>? = arrayListOf()

    @JsonProperty("synopsis")
    open fun getSynopsis(): String? = synopsisValue

    @JsonProperty("synopsis")
    open fun setSynopsis(synopsis: String?) { synopsisValue = synopsis }

    @JsonProperty("runtime")
    open fun getRuntime(): String? = runtimeValue

    @JsonProperty("runtime")
    open fun setRuntime(runtime: String?) { runtimeValue = runtime }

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
}

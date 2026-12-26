// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.providers.media.response.models.common

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonProperty

@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonIgnoreProperties(ignoreUnknown=true)
open class Rating {
    private var percentageValue: Int = 0
    private var watchingValue: Int = 0
    private var votesValue: Int = 0
    private var lovedValue: Int = 0
    private var hatedValue: Int = 0

    @JsonProperty("percentage")
    open fun getPercentage(): Int = percentageValue

    @JsonProperty("percentage")
    open fun setPercentage(percentage: Int) { percentageValue = percentage }

    @JsonProperty("watching")
    open fun getWatching(): Int = watchingValue

    @JsonProperty("watching")
    open fun setWatching(watching: Int) { watchingValue = watching }

    @JsonProperty("votes")
    open fun getVotes(): Int = votesValue

    @JsonProperty("votes")
    open fun setVotes(votes: Int) { votesValue = votes }

    @JsonProperty("loved")
    open fun getLoved(): Int = lovedValue

    @JsonProperty("loved")
    open fun setLoved(loved: Int) { lovedValue = loved }

    @JsonProperty("hated")
    open fun getHated(): Int = hatedValue

    @JsonProperty("hated")
    open fun setHated(hated: Int) { hatedValue = hated }
}

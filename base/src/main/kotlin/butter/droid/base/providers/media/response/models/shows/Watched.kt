// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.providers.media.response.models.shows

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonProperty

@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonIgnoreProperties(ignoreUnknown=true)
open class Watched {
    private var watchedValue: Boolean = false

    @JsonProperty("watched")
    open fun isWatched(): Boolean = watchedValue

    @JsonProperty("watched")
    open fun setWatched(watched: Boolean) { watchedValue = watched }
}

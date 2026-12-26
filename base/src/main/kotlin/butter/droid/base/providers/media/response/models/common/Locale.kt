// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.providers.media.response.models.common

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonProperty

@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonIgnoreProperties(ignoreUnknown=true)
open class Locale : Images() {
    private var titleValue: String? = null
    private var synopsisValue: String? = null

    @JsonProperty("synopsis")
    open fun getSynopsis(): String? = synopsisValue

    @JsonProperty("synopsis")
    open fun setSynopsis(synopsis: String?) { synopsisValue = synopsis }

    @JsonProperty("title")
    open fun getTitle(): String? = titleValue

    @JsonProperty("title")
    open fun setTitle(title: String?) { titleValue = title }
}

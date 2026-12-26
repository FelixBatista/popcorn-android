// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.providers.media.response.models.common

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonProperty

@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonIgnoreProperties(ignoreUnknown=true)
open class Images {
    private var posterValue: String? = null
    private var fanartValue: String? = null
    private var bannerValue: String? = null

    @JsonProperty("poster")
    open fun getPoster(): String? = posterValue

    @JsonProperty("poster")
    open fun setPoster(poster: String?) { posterValue = poster }

    @JsonProperty("fanart")
    open fun getFanart(): String? = fanartValue

    @JsonProperty("fanart")
    open fun setFanart(fanart: String?) { fanartValue = fanart }

    @JsonProperty("banner")
    open fun getBanner(): String? = bannerValue

    @JsonProperty("banner")
    open fun setBanner(banner: String?) { bannerValue = banner }
}

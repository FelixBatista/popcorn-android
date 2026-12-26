// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.providers.media.response.models.common

import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonProperty

@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonIgnoreProperties(ignoreUnknown=true)
open class Quality {
    private var providerValue: String? = null
    private var peersValue: Int = 0
    private var seedsValue: Int = 0
    private var fileValue: String? = null
    private var urlValue: String? = null

    @JsonProperty("provider")
    open fun getProvider(): String? = providerValue

    @JsonProperty("provider")
    open fun setProvider(provider: String?) { providerValue = provider }

    @JsonProperty("peers")
    open fun getPeers(): Int = peersValue

    @JsonProperty("peers")
    open fun setPeers(peers: Int) { peersValue = peers }

    @JsonProperty("seeds")
    open fun getSeeds(): Int = seedsValue

    @JsonProperty("seeds")
    open fun setSeeds(seeds: Int) { seedsValue = seeds }

    @JsonProperty("file")
    @JsonIgnore
    open fun getFile(): String? = fileValue

    @JsonProperty("file")
    @JsonIgnore
    open fun setFile(file: String?) { fileValue = file }

    @JsonProperty("url")
    open fun getUrl(): String? = urlValue

    @JsonProperty("url")
    open fun setUrl(url: String?) { urlValue = url }
}

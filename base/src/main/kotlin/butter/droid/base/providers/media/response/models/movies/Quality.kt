// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.providers.media.response.models.movies

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonProperty

@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonIgnoreProperties(ignoreUnknown=true)
open class Quality : butter.droid.base.providers.media.response.models.common.Quality() {
    private var filesizeValue: String? = null
    private var sizeValue: Long = 0L

    @JsonProperty("filesize")
    open fun getFilesize(): String? = filesizeValue

    @JsonProperty("filesize")
    open fun setFilesize(filesize: String?) { filesizeValue = filesize }

    @JsonProperty("size")
    open fun getSize(): Long = sizeValue

    @JsonProperty("size")
    open fun setSize(size: Long) { sizeValue = size }

    @JsonProperty("peer")
    override fun getPeers(): Int = super.getPeers()

    @JsonProperty("peer")
    override fun setPeers(peers: Int) { super.setPeers(peers) }

    @JsonProperty("seed")
    override fun getSeeds(): Int = super.getSeeds()

    @JsonProperty("seed")
    override fun setSeeds(seeds: Int) { super.setSeeds(seeds) }
}

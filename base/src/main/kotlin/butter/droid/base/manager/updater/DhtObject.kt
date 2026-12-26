// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.manager.updater

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.annotation.JsonProperty

@JsonIgnoreProperties(ignoreUnknown = true)
class DhtObject {
    @JsonProperty("server") private var server: String? = null
    fun getServers(): Array<String> = server?.split(',')?.map(String::trim)?.filter(String::isNotEmpty)?.toTypedArray() ?: emptyArray()
}

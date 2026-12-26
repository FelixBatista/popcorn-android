// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.providers.media.response.models.common

import com.fasterxml.jackson.annotation.JsonAnyGetter
import com.fasterxml.jackson.annotation.JsonAnySetter
import com.fasterxml.jackson.annotation.JsonInclude

@JsonInclude(JsonInclude.Include.NON_NULL)
open class Torrents {
    private var qualitiesValue: MutableMap<String, Quality> = hashMapOf()

    @JsonAnyGetter
    open fun getQualities(): MutableMap<String, Quality> = qualitiesValue

    @JsonAnySetter
    open fun setQualities(name: String?, value: Quality?) {
        if (name != null && value != null) qualitiesValue[name] = value
    }
}

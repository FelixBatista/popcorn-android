// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.providers.media.response.models.movies

import com.fasterxml.jackson.annotation.JsonAnyGetter
import com.fasterxml.jackson.annotation.JsonAnySetter
import com.fasterxml.jackson.annotation.JsonInclude

@JsonInclude(JsonInclude.Include.NON_NULL)
open class Torrents {
    private var languagesValue: MutableMap<String, Language> = hashMapOf()

    @JsonAnyGetter
    open fun getLanguages(): MutableMap<String, Language> = languagesValue

    @JsonAnySetter
    open fun setLanguages(name: String?, value: Language?) {
        if (name != null && value != null) languagesValue[name] = value
    }
}

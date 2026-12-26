// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.providers.media.response.models.shows

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonProperty
import butter.droid.base.providers.media.response.models.ResponseItem
import butter.droid.base.providers.media.response.models.common.Images
import butter.droid.base.providers.media.response.models.common.Locale
import butter.droid.base.providers.media.response.models.common.Rating

@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonIgnoreProperties(ignoreUnknown=true)
open class Show : ResponseItem() {
    private var idValue: String? = null
    private var imdbIdValue: String? = null
    private var tvdbIdValue: String? = null
    private var titleValue: String? = null
    private var yearValue: String? = null
    private var slugValue: String? = null
    private var ratingValue: Rating? = null
    private var numSeasonsValue: Int = 0
    private var imagesValue: Images? = null
    private var localeValue: Locale? = null

    @JsonProperty("_id")
    override fun getId(): String? = idValue

    @JsonProperty("_id")
    override fun setId(id: String?) { idValue = id }

    @JsonProperty("imdb_id")
    open fun getImdbId(): String? = imdbIdValue

    @JsonProperty("imdb_id")
    open fun setImdbId(imdbId: String?) { imdbIdValue = imdbId }

    @JsonProperty("tvdb_id")
    open fun getTvdbId(): String? = tvdbIdValue

    @JsonProperty("tvdb_id")
    open fun setTvdbId(tvdbId: String?) { tvdbIdValue = tvdbId }

    @JsonProperty("title")
    override fun getTitle(): String? = titleValue

    @JsonProperty("title")
    override fun setTitle(title: String?) { titleValue = title }

    @JsonProperty("year")
    open fun getYear(): String? = yearValue

    @JsonProperty("year")
    open fun setYear(year: String?) { yearValue = year }

    @JsonProperty("slug")
    open fun getSlug(): String? = slugValue

    @JsonProperty("slug")
    open fun setSlug(slug: String?) { slugValue = slug }

    @JsonProperty("rating")
    open fun getRating(): Rating? = ratingValue

    @JsonProperty("rating")
    open fun setRating(rating: Rating?) { ratingValue = rating }

    @JsonProperty("num_seasons")
    open fun getNumSeasons(): Int = numSeasonsValue

    @JsonProperty("num_seasons")
    open fun setNumSeasons(numSeasons: Int) { numSeasonsValue = numSeasons }

    @JsonProperty("images")
    open fun getImages(): Images? = imagesValue

    @JsonProperty("images")
    open fun setImages(images: Images?) { imagesValue = images }

    @JsonProperty("locale")
    open fun getLocale(): Locale? = localeValue

    @JsonProperty("locale")
    open fun setLocale(locale: Locale?) { localeValue = locale }
}

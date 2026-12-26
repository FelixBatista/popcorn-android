// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.providers.media.response.models.anime

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonProperty
import butter.droid.base.providers.media.response.models.ResponseItem
import butter.droid.base.providers.media.response.models.common.Images
import butter.droid.base.providers.media.response.models.common.Rating

@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonIgnoreProperties(ignoreUnknown=true)
open class Anime : ResponseItem() {
    private var idValue: String? = null
    private var malIdValue: String? = null
    private var titleValue: String? = null
    private var yearValue: String? = null
    private var slugValue: String? = null
    private var typeValue: String? = null
    private var numSeasonsValue: Int = 0
    private var genresValue: MutableList<String>? = arrayListOf()
    private var imagesValue: Images? = null
    private var ratingValue: Rating? = null

    @JsonProperty("_id")
    override fun getId(): String? = idValue

    @JsonProperty("_id")
    override fun setId(id: String?) { idValue = id }

    @JsonProperty("mal_id")
    open fun getMalId(): String? = malIdValue

    @JsonProperty("mal_id")
    open fun setMalId(malId: String?) { malIdValue = malId }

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

    @JsonProperty("type")
    open fun getType(): String? = typeValue

    @JsonProperty("type")
    open fun setType(type: String?) { typeValue = type }

    @JsonProperty("num_seasons")
    open fun getNumSeasons(): Int = numSeasonsValue

    @JsonProperty("num_seasons")
    open fun setNumSeasons(numSeasons: Int) { numSeasonsValue = numSeasons }

    @JsonProperty("genres")
    open fun getGenres(): MutableList<String>? = genresValue

    @JsonProperty("genres")
    open fun setGenres(genres: MutableList<String>?) { genresValue = genres }

    @JsonProperty("images")
    open fun getImages(): Images? = imagesValue

    @JsonProperty("images")
    open fun setImages(images: Images?) { imagesValue = images }

    @JsonProperty("rating")
    open fun getRating(): Rating? = ratingValue

    @JsonProperty("rating")
    open fun setRating(rating: Rating?) { ratingValue = rating }
}

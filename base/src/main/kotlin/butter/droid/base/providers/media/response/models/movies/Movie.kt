// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.providers.media.response.models.movies

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.databind.JsonNode
import butter.droid.base.providers.media.response.models.ResponseItem
import butter.droid.base.providers.media.response.models.common.Images
import butter.droid.base.providers.media.response.models.common.Locale
import butter.droid.base.providers.media.response.models.common.Rating

@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonIgnoreProperties(ignoreUnknown = true)
open class Movie : ResponseItem() {
    private var idValue: String? = null
    private var imdbIdValue: String? = null
    private var titleValue: String? = null
    private var yearValue: String? = null
    private var synopsisValue: String? = null
    private var runtimeValue: String? = null
    private var releasedValue: Int = 0
    private var trailerValue: String? = null
    private var certificationValue: String? = null
    private var torrentsValue: JsonNode? = null
    private var genresValue: MutableList<String>? = arrayListOf()
    private var imagesValue: Images? = null
    private var ratingValue: Rating? = null
    private var localeValue: Locale? = null

    @JsonProperty("_id")
    override fun getId(): String? = idValue

    @JsonProperty("_id")
    override fun setId(id: String?) { idValue = id }

    @JsonProperty("imdb_id")
    open fun getImdbId(): String? = imdbIdValue

    @JsonProperty("imdb_id")
    open fun setImdbId(imdbId: String?) { imdbIdValue = imdbId }

    @JsonProperty("title")
    override fun getTitle(): String? = titleValue

    @JsonProperty("title")
    override fun setTitle(title: String?) { titleValue = title }

    @JsonProperty("year")
    open fun getYear(): String? = yearValue

    @JsonProperty("year")
    open fun setYear(year: String?) { yearValue = year }

    @JsonProperty("synopsis")
    open fun getSynopsis(): String? = synopsisValue

    @JsonProperty("synopsis")
    open fun setSynopsis(synopsis: String?) { synopsisValue = synopsis }

    @JsonProperty("runtime")
    open fun getRuntime(): String? = runtimeValue

    @JsonProperty("runtime")
    open fun setRuntime(runtime: String?) { runtimeValue = runtime }

    @JsonProperty("released")
    open fun getReleased(): Int = releasedValue

    @JsonProperty("released")
    open fun setReleased(released: Int) { releasedValue = released }

    @JsonProperty("trailer")
    open fun getTrailer(): String? = trailerValue

    @JsonProperty("trailer")
    open fun setTrailer(trailer: String?) { trailerValue = trailer }

    @JsonProperty("certification")
    open fun getCertification(): String? = certificationValue

    @JsonProperty("certification")
    open fun setCertification(certification: String?) { certificationValue = certification }

    open fun getTorrents(): JsonNode? = torrentsValue?.takeUnless { it.isArray }

    @JsonProperty("torrents")
    open fun setTorrents(torrents: JsonNode?) { torrentsValue = torrents }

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

    @JsonProperty("locale")
    open fun getLocale(): Locale? = localeValue

    @JsonProperty("locale")
    open fun setLocale(locale: Locale?) { localeValue = locale }
}

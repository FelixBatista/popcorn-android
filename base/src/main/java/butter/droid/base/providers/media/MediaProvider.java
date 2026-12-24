/*
 * This file is part of Butter.
 *
 * Butter is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * Butter is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with Butter. If not, see <http://www.gnu.org/licenses/>.
 */

package butter.droid.base.providers.media;

import android.content.Context;

import androidx.annotation.DrawableRes;
import androidx.annotation.Nullable;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.List;

import butter.droid.base.ButterApplication;
import butter.droid.base.R;
import butter.droid.base.content.preferences.Prefs;
import butter.droid.base.manager.updater.DhtManager;
import butter.droid.base.providers.BaseProvider;
import butter.droid.base.providers.media.models.Genre;
import butter.droid.base.providers.media.models.Media;
import butter.droid.base.providers.subs.SubsProvider;
import butter.droid.base.utils.LocaleUtils;
import butter.droid.base.utils.PrefUtils;
import okhttp3.Call;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import timber.log.Timber;

/**
 * MediaProvider.java
 * <p/>
 * Base class for all media providers. Any media providers has to extend this class and use the callback defined here.
 */
public abstract class MediaProvider extends BaseProvider {

    @Nullable
    private final SubsProvider subsProvider;

    protected final Context context;

    private static final int DEFAULT_NAVIGATION_INDEX = 1;
    private final String[] fallbackApiUrls;
    private String itemsPath = "";
    private String itemDetailsPath = "";

    public MediaProvider(Context context, OkHttpClient client, ObjectMapper mapper, DhtManager dhtManager, @Nullable SubsProvider subsProvider, String[] apiUrls, String itemsPath, String itemDetailsPath, Integer currentApi) {
        super(client, mapper);
        this.subsProvider = subsProvider;

        // Do not silently reintroduce stale DHT-published endpoints. The
        // bundled catalog mirrors are retired; only explicitly configured
        // compatible endpoints may be used as a legacy fallback.
        this.fallbackApiUrls = apiUrls == null ? new String[0] : apiUrls;

        this.itemsPath = itemsPath;
        this.itemDetailsPath = itemDetailsPath;
        this.context = context;
    }

    protected String[] getApiUrls() { return fallbackApiUrls; }

    /**
     * Get a list of Media items from the provider
     *
     * @param filters  Filters the provider can use to sort or search
     * @param callback MediaProvider callback
     */
    public void getList(Filters filters, Callback callback) {
        getList(null, filters, callback);
    }

    /**
     * Get a list of Media items from the provider
     *
     * @param existingList Input the current list so it can be extended
     * @param filters      Filters the provider can use to sort or search
     * @param callback     MediaProvider callback
     */
    public void getList(final ArrayList<Media> existingList, Filters filters, final Callback callback) {
        final ArrayList<Media> currentList;
        if (existingList == null) {
            currentList = new ArrayList<>();
        } else {
            currentList = new ArrayList<>(existingList);
        }

        ArrayList<AbstractMap.SimpleEntry<String, String>> params = new ArrayList<>();
        params.add(new AbstractMap.SimpleEntry<>("limit", "30"));

        if (filters == null) {
            filters = new Filters();
        }

        if (filters.keywords != null) {
            params.add(new AbstractMap.SimpleEntry<>("keywords", filters.keywords));
        }

        if (filters.genre != null) {
            params.add(new AbstractMap.SimpleEntry<>("genre", filters.genre));
        }

        if (filters.order == Filters.Order.ASC) {
            params.add(new AbstractMap.SimpleEntry<>("order", "1"));
        } else {
            params.add(new AbstractMap.SimpleEntry<>("order", "-1"));
        }

        // Locale support
        String language = PrefUtils.get(context, Prefs.LOCALE, ButterApplication.getSystemLanguage());
        String content_language = PrefUtils.get(context, Prefs.CONTENT_LOCALE, language);
        String locale = LocaleUtils.toLocale(language).getLanguage();
        String content_locale = LocaleUtils.toLocale(content_language).getLanguage();

        boolean content_locale_only = PrefUtils.get(context, Prefs.CONTENT_LOCALE_ONLY, false);

        params.add(new AbstractMap.SimpleEntry<>("locale", locale));
        if (!locale.equals(content_locale)) {
            params.add(new AbstractMap.SimpleEntry<>("contentLocale", content_locale));
        }
        if (!content_locale_only) {
            params.add(new AbstractMap.SimpleEntry<>("showAll", "1"));
        }

        String sort;
        switch (filters.sort) {
            default:
            case POPULARITY:
                sort = "popularity";
                break;
            case YEAR:
                sort = "year";
                break;
            case DATE:
                sort = "last added";
                break;
            case RATING:
                sort = "rating";
                break;
            case ALPHABET:
                sort = "name";
                break;
            case TRENDING:
                sort = "trending";
                break;
        }

        params.add(new AbstractMap.SimpleEntry<>("sort", sort));

        final String[] apiUrls = getApiUrls();
        if (apiUrls.length == 0) {
            callback.onFailure(new IOException("No compatible catalog API source configured"));
            return;
        }
        final int apiIndex = 0;
        String url = apiUrls[apiIndex] + itemsPath;
        if (filters.page != null) {
            url += filters.page;
        } else {
            url += "1";
        }

        Request.Builder requestBuilder = new Request.Builder();
        String query = buildQuery(params);
        url = url + "?" + query;
        requestBuilder.url(url);

        Timber.d(this.getClass().getSimpleName(), "Making request to: " + url);

        fetchList(currentList, requestBuilder, filters, callback, apiUrls, apiIndex);
    }

    /**
     * Fetch the list of movies from API
     *
     * @param currentList    Current shown list to be extended
     * @param requestBuilder Request to be executed
     * @param callback       Network callback
     */
    private void fetchList(final ArrayList<Media> currentList, final Request.Builder requestBuilder,
                           final Filters filters, final Callback callback, final String[] apiUrls,
                           final int apiIndex) {
        enqueue(requestBuilder.build(), new okhttp3.Callback() {
            @Override
            public void onFailure(Call call, IOException e) {
                if (apiIndex >= apiUrls.length - 1) {
                    callback.onFailure(e);
                    return;
                }

                String url = requestBuilder.build().url().toString();
                String currentBase = apiUrls[apiIndex];
                if (!url.startsWith(currentBase)) {
                    callback.onFailure(e);
                    return;
                }

                int nextIndex = apiIndex + 1;
                requestBuilder.url(apiUrls[nextIndex] + url.substring(currentBase.length()));
                fetchList(currentList, requestBuilder, filters, callback, apiUrls, nextIndex);
            }

            @Override
            public void onResponse(Call call, Response response) throws IOException {
                try {
                    if (!response.isSuccessful() || response.body() == null) {
                        onFailure(call, new IOException("Couldn't connect to API"));
                        return;
                    }
                    String responseStr = response.body().string();
                    if (responseStr.isEmpty()) {
                        onFailure(call, new IOException("Empty response"));
                        return;
                    }
                    try {
                        ArrayList<Media> responseItems = getResponseFormattedList(responseStr, currentList);
                        callback.onSuccess(filters, responseItems);
                    } catch (Exception e) {
                        onFailure(call, e instanceof IOException ? (IOException) e : new IOException(e));
                    }
                } finally {
                    response.close();
                }
            }
        });
    }

    public void getDetail(ArrayList<Media> currentList, Integer index, final Callback callback) {
        if (currentList == null || index == null || index < 0 || index >= currentList.size()
                || currentList.get(index) == null || currentList.get(index).videoId == null) {
            callback.onFailure(new IOException("Invalid media detail selection"));
            return;
        }
        Request.Builder requestBuilder = new Request.Builder();

        // Locale support
        String language = PrefUtils.get(context, Prefs.LOCALE, ButterApplication.getSystemLanguage());
        String content_language = PrefUtils.get(context, Prefs.CONTENT_LOCALE, language);
        String locale = LocaleUtils.toLocale(language).getLanguage();
        String content_locale = LocaleUtils.toLocale(content_language).getLanguage();

        ArrayList<AbstractMap.SimpleEntry<String, String>> params = new ArrayList<>();
        params.add(new AbstractMap.SimpleEntry<>("locale", locale));
        params.add(new AbstractMap.SimpleEntry<>("contentLocale", content_locale));
        boolean content_locale_only = PrefUtils.get(context, Prefs.CONTENT_LOCALE_ONLY, false);
        if (!content_locale_only) {
            params.add(new AbstractMap.SimpleEntry<>("showAll", "1"));
        }
        String query = params.isEmpty() ? "" : ("?" + buildQuery(params));

        String[] apiUrls = getApiUrls();
        if (apiUrls.length == 0) {
            callback.onFailure(new IOException("No compatible catalog API source configured"));
            return;
        }
        int apiIndex = 0;
        String url = apiUrls[apiIndex] + itemDetailsPath + currentList.get(index).videoId + query;
        requestBuilder.url(url);

        Timber.d(this.getClass().getSimpleName(), "Making request to: " + url);
        fetchDetail(requestBuilder, callback, apiUrls, apiIndex);
    }

    private void fetchDetail(final Request.Builder requestBuilder, final Callback callback,
                             final String[] apiUrls, final int apiIndex) {
        enqueue(requestBuilder.build(), new okhttp3.Callback() {
            @Override
            public void onFailure(Call call, IOException e) {
                if (apiIndex >= apiUrls.length - 1) {
                    callback.onFailure(e);
                    return;
                }

                String url = requestBuilder.build().url().toString();
                String currentBase = apiUrls[apiIndex];
                if (!url.startsWith(currentBase)) {
                    callback.onFailure(e);
                    return;
                }

                int nextIndex = apiIndex + 1;
                requestBuilder.url(apiUrls[nextIndex] + url.substring(currentBase.length()));
                fetchDetail(requestBuilder, callback, apiUrls, nextIndex);
            }

            @Override
            public void onResponse(Call call, Response response) throws IOException {
                try {
                    if (!response.isSuccessful() || response.body() == null) {
                        onFailure(call, new IOException("Couldn't connect to API"));
                        return;
                    }
                    String responseStr = response.body().string();
                    if (responseStr.isEmpty()) {
                        onFailure(call, new IOException("Empty response"));
                        return;
                    }

                    ArrayList<Media> formattedData = getResponseDetailsFormattedList(responseStr);
                    if (formattedData.isEmpty()) {
                        onFailure(call, new IOException("Empty list"));
                        return;
                    }
                    enrichDetails(formattedData, callback);
                } catch (Exception e) {
                    onFailure(call, e instanceof IOException ? (IOException) e : new IOException(e));
                } finally {
                    response.close();
                }
            }
        });
    }

    public int getLoadingMessage() {
        return R.string.loading;
    }

    public ArrayList<Media> getResponseFormattedList(String responseStr, ArrayList<Media> currentList) throws IOException {
        return new ArrayList<>();
    }

    public ArrayList<Media> getResponseDetailsFormattedList(String responseStr) throws IOException {
        return new ArrayList<>();
    }

    /**
     * Allows a provider to enrich catalog details asynchronously without
     * changing the existing catalog API contract.
     */
    protected void enrichDetails(ArrayList<Media> formattedData, Callback callback) {
        callback.onSuccess(null, formattedData);
    }

    public List<NavInfo> getNavigation() {
        return new ArrayList<>();
    }

    public int getDefaultNavigationIndex() {
        return DEFAULT_NAVIGATION_INDEX;
    }

    public List<Genre> getGenres() {
        return new ArrayList<>();
    }

    @Nullable
    public SubsProvider getSubsProvider() {
        return subsProvider;
    }

    public boolean hasSubsProvider() {
        return subsProvider != null && subsProvider.isAvailable();
    }


    public interface Callback {
        void onSuccess(Filters filters, ArrayList<Media> items);

        void onFailure(Exception e);
    }

    public static class Filters {
        String keywords = null;
        String genre = null;
        Order order = Order.DESC;
        Sort sort = Sort.POPULARITY;
        Integer page = null;

        public Filters() {
        }

        public Filters(Filters filters) {
            keywords = filters.keywords;
            genre = filters.genre;
            order = filters.order;
            sort = filters.sort;
            page = filters.page;
        }

        public String getKeywords() {
            return keywords;
        }

        public void setKeywords(String keywords) {
            this.keywords = keywords;
        }

        public String getGenre() {
            return genre;
        }

        public void setGenre(String genre) {
            this.genre = genre;
        }

        public Order getOrder() {
            return order;
        }

        public void setOrder(Order order) {
            this.order = order;
        }

        public Sort getSort() {
            return sort;
        }

        public void setSort(Sort sort) {
            this.sort = sort;
        }

        public Integer getPage() {
            return page;
        }

        public void setPage(Integer page) {
            this.page = page;
        }

        public enum Order {ASC, DESC}

        public enum Sort {POPULARITY, YEAR, DATE, RATING, ALPHABET, TRENDING}
    }

    public static class NavInfo {
        private final Integer mIconId;
        private int mId;
        private Filters.Sort mSort;
        private Filters.Order mDefOrder;
        private String mLabel;

        NavInfo(int id, Filters.Sort sort, Filters.Order defOrder, String label, @Nullable @DrawableRes Integer icon) {
            mId = id;
            mSort = sort;
            mDefOrder = defOrder;
            mLabel = label;
            mIconId = icon;
        }

        public Filters.Sort getFilter() {
            return mSort;
        }

        public int getId() {
            return mId;
        }

        @DrawableRes
        public int getIcon() {
            return mIconId;
        }

        public Filters.Order getOrder() {
            return mDefOrder;
        }

        public String getLabel() {
            return mLabel;
        }
    }

}

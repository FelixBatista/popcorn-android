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

package butter.droid.tv.service;

import android.content.Context;
import androidx.work.Worker;
import androidx.work.WorkerParameters;
import android.app.PendingIntent;
import android.app.TaskStackBuilder;
import android.content.Intent;
import androidx.annotation.NonNull;

import java.io.IOException;
import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import javax.inject.Inject;

import butter.droid.base.ButterApplication;
import butter.droid.base.content.preferences.Prefs;
import butter.droid.base.providers.media.CinemetaProvider;
import com.fasterxml.jackson.databind.ObjectMapper;
import okhttp3.OkHttpClient;
import butter.droid.base.providers.media.MediaProvider;
import butter.droid.base.providers.media.models.Episode;
import butter.droid.base.providers.media.models.Media;
import butter.droid.base.providers.media.models.Movie;
import butter.droid.base.providers.media.models.Show;
import butter.droid.base.utils.LocaleUtils;
import butter.droid.base.utils.PrefUtils;
import butter.droid.base.utils.VersionUtils;
import butter.droid.tv.R;
import butter.droid.tv.TVButterApplication;
import butter.droid.tv.activities.TVMediaDetailActivity;
import butter.droid.tv.service.recommendation.RecommendationBuilder;
import timber.log.Timber;

public class RecommendationWorker extends Worker {

    private static final int MAX_MOVIE_RECOMMENDATIONS = 10;
    private static final int MAX_SHOW_RECOMMENDATIONS = 10;
    @Inject
    OkHttpClient client;
    @Inject
    ObjectMapper mapper;
    private ArrayList<Media> mMovies = new ArrayList<>();
    private ArrayList<Media> mShows = new ArrayList<>();
    private int PRIORITY = MAX_MOVIE_RECOMMENDATIONS + MAX_SHOW_RECOMMENDATIONS;
    private int TOTAL_COUNT = 0;
    public RecommendationWorker(@NonNull Context context, @NonNull WorkerParameters parameters) {
        super(context, parameters);
    }

    @NonNull
    @Override
    public Result doWork() {
        if (!RecommendationScheduler.isEnabled(getApplicationContext()) || !VersionUtils.isAndroidTV()) {
            return Result.success();
        }
        TVButterApplication.getAppContext().getComponent().inject(this);
        mMovies.clear();
        mShows.clear();
        MediaProvider.Filters filters = new MediaProvider.Filters();
        filters.setOrder(MediaProvider.Filters.Order.DESC);
        filters.setSort(MediaProvider.Filters.Sort.TRENDING);
        CinemetaProvider catalog = new CinemetaProvider(getApplicationContext(), client, mapper);
        CountDownLatch finished = new CountDownLatch(2);
        java.util.concurrent.atomic.AtomicReference<ArrayList<Media>> movies = new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.atomic.AtomicReference<ArrayList<Media>> shows = new java.util.concurrent.atomic.AtomicReference<>();
        fetchCatalog(catalog, true, filters, movies, finished);
        fetchCatalog(catalog, false, filters, shows, finished);
        try {
            if (!finished.await(40, TimeUnit.SECONDS)) return Result.retry();
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            return Result.retry();
        }
        if (movies.get() != null) mMovies.addAll(movies.get());
        if (shows.get() != null) mShows.addAll(shows.get());

        Timber.d("Updating recommendation cards");
        if (mMovies.size() == 0 && mShows.size() == 0) return Result.retry();


        RecommendationBuilder builder = new RecommendationBuilder()
                .setContext(getApplicationContext())
                .setSmallIcon(R.drawable.header_logo);

        buildMovieRecommendations(builder);
        buildShowRecommendations(builder);
        return Result.success();
    }

    private void fetchCatalog(CinemetaProvider catalog, boolean movies, MediaProvider.Filters filters,
                              java.util.concurrent.atomic.AtomicReference<ArrayList<Media>> result,
                              CountDownLatch finished) {
        catalog.getCatalog(movies, filters, new CinemetaProvider.Callback() {
            @Override
            public void onSuccess(ArrayList<Media> items) {
                result.set(items);
                finished.countDown();
            }
            @Override
            public void onFailure(Exception error) {
                Timber.w(error, "Could not fetch TV recommendations");
                finished.countDown();
            }
        });
    }

    private void buildMovieRecommendations(@NonNull RecommendationBuilder builder) {
        Timber.d("building movie recommendations");
        try {
            int count = 0;
            for (Media media : mMovies) {
                Movie movie = (Movie) media;

                Timber.d("Recommendation - " + movie.title);
                PRIORITY--;
                TOTAL_COUNT--;
                builder.setBackgroundContentUri(safeImageUri(movie.headerImage))
                        .setId(TOTAL_COUNT)
                        .setPriority(PRIORITY)
                        .setTitle(movie.title)
                        .setDescription(movie.synopsis)
                        .setImage(movie.image)
                        .setIntent(buildPendingIntent(movie))
                        .build();

                if (++count >= MAX_MOVIE_RECOMMENDATIONS) {
                    break;
                }

            }
        } catch (IOException e) {
            Timber.e(e, "Unable to update recommendation");
        }
    }

    private void buildShowRecommendations(@NonNull RecommendationBuilder builder) {
        Timber.d("building show recommendations");
        try {
            int count = 0;
            for (Media media : mShows) {
                Show show = (Show) media;

                Timber.d("Recommendation - " + show.title);

                Episode latestEpisode = findLatestEpisode(show);

                PRIORITY--;
                TOTAL_COUNT--;
                builder.setBackgroundContentUri(safeImageUri(show.headerImage))
                        .setId(TOTAL_COUNT)
                        .setPriority(PRIORITY)
                        .setTitle(show.title)
                        .setDescription(latestEpisode == null ? show.synopsis : getApplicationContext().getString(R.string.episode_number_format, latestEpisode.episode))
                        .setImage(show.image)
                        .setIntent(buildPendingIntent(show))
                        .build();

                if (++count >= MAX_SHOW_RECOMMENDATIONS) {
                    break;
                }

            }
        } catch (IOException e) {
            Timber.e(e, "Unable to update recommendation");
        }
    }

    private Episode findLatestEpisode(Show show) {
        if (show.episodes == null || show.episodes.isEmpty()) return null;
        return show.episodes.get(show.episodes.size() - 1);
    }

    /** Android TV can consume a direct HTTPS image URI without an exported proxy provider. */
    private String safeImageUri(String image) {
        return image != null && image.startsWith("https://") ? image : null;
    }

    private PendingIntent buildPendingIntent(Media media) {
        Intent detailIntent = TVMediaDetailActivity.buildIntent(getApplicationContext(), media);

        TaskStackBuilder stackBuilder = TaskStackBuilder.create(getApplicationContext());
        stackBuilder.addParentStack(TVMediaDetailActivity.class);
        detailIntent.setAction(media.videoId);
        stackBuilder.addNextIntent(detailIntent);

        PendingIntent intent = stackBuilder.getPendingIntent(0, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return intent;
    }
}

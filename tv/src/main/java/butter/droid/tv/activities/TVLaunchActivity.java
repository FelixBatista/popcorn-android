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

package butter.droid.tv.activities;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;

import butter.droid.base.content.preferences.Prefs;
import butter.droid.base.torrent.StreamInfo;
import butter.droid.base.torrent.TorrentSourceResolver;
import butter.droid.base.utils.PrefUtils;
import butter.droid.tv.service.RecommendationScheduler;

public class TVLaunchActivity extends Activity {

	@Override
	protected void onCreate(Bundle savedInstanceState) {
		super.onCreate(savedInstanceState);

		proceedCreate();
	}

	private void proceedCreate() {
		Boolean firstRun = PrefUtils.get(this, Prefs.FIRST_RUN, true);

		if (firstRun) {
			//run the welcome wizard
			TVWelcomeActivity.startActivity(this);
            finish();
		} else {
            RecommendationScheduler.scheduleIfEnabled(this);
			String action = getIntent().getAction();
			Uri data = getIntent().getData();
			if (action != null && action.equals(Intent.ACTION_VIEW) && data != null) {
            TorrentSourceResolver.resolve(this, data, location -> {
                TVStreamLoadingActivity.startActivity(this, new StreamInfo(location));
                finish();
            });
				return;
			}
			TVMainActivity.startActivity(this);
            finish();
		}
	}

}

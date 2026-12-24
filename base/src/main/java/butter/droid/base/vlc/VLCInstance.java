/*****************************************************************************
 * VLCInstance.java
 *****************************************************************************
 * Copyright Â© 2011-2014 VLC authors and VideoLAN
 *
 * This program is free software; you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation; either version 2 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program; if not, write to the Free Software
 * Foundation, Inc., 51 Franklin Street, Fifth Floor, Boston MA 02110-1301, USA.
 *****************************************************************************/

package butter.droid.base.vlc;

import android.content.Context;

import org.videolan.libvlc.LibVLC;
import org.videolan.libvlc.util.VLCUtil;

import butter.droid.base.BuildConfig;
import butter.droid.base.content.preferences.Prefs;
import butter.droid.base.utils.PrefUtils;
import timber.log.Timber;

public class VLCInstance {

    /** Creates a player-owned instance. The caller releases it with its MediaPlayer. */
    public static LibVLC get(Context context) throws IllegalStateException {
        Context app = context.getApplicationContext();
        if (!VLCUtil.hasCompatibleCPU(app)) {
            throw new IllegalStateException("LibVLC initialization failed: " + VLCUtil.getErrorMsg());
        }
        String chroma = PrefUtils.get(app, Prefs.PIXEL_FORMAT, "");
        return new LibVLC(app, VLCOptions.getLibOptions(app, true, "UTF-8", true, chroma, false));
    }

    public static boolean hasCompatibleCPU(Context context) {
        return VLCUtil.hasCompatibleCPU(context.getApplicationContext());
    }
}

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

package butter.droid.base.utils;

import java.util.Arrays;
import java.util.Comparator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class SortUtils {

    private static final Pattern RESOLUTION = Pattern.compile("(?i)(\\d{3,4})p");

    public static String[] sortQualities(String[] qualities) {
        Arrays.sort(qualities, new Comparator<String>() {
            @Override
            public int compare(String lhs, String rhs) {
                if (lhs == rhs) {
                    return 0;
                }
                if (lhs == null) {
                    return 1;
                }
                if (rhs == null) {
                    return -1;
                }
                Integer q1 = resolution(lhs);
                Integer q2 = resolution(rhs);
                if (q1 != null && q2 != null) {
                    return q2.compareTo(q1);
                }
                if (q1 != null) {
                    return -1;
                }
                if (q2 != null) {
                    return 1;
                }
                if (lhs.equals("3D") && !rhs.equals("3D")) {
                    return 1;
                }
                if (rhs.equals("3D") && !lhs.equals("3D")) {
                    return -1;
                }
                return lhs.compareToIgnoreCase(rhs);
            }
        });
        return qualities;
    }

    private static Integer resolution(String quality) {
        if (quality == null) {
            return null;
        }
        Matcher matcher = RESOLUTION.matcher(quality);
        return matcher.find() ? Integer.valueOf(matcher.group(1)) : null;
    }

}

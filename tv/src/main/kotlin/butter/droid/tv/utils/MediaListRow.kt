// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.tv.utils

import androidx.leanback.widget.HeaderItem
import androidx.leanback.widget.ListRow
import androidx.leanback.widget.ObjectAdapter

class MediaListRow : ListRow {
    var rowIndex: Int = 0
    constructor(header: HeaderItem, adapter: ObjectAdapter) : super(header, adapter)
    constructor(id: Long, header: HeaderItem, adapter: ObjectAdapter) : super(id, header, adapter)
    constructor(adapter: ObjectAdapter) : super(adapter)
}

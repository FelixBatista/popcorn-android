// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.tv.service.recommendation

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.os.Build
import android.os.Bundle
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import butter.droid.tv.R
import com.squareup.picasso.Picasso
import timber.log.Timber
import java.io.IOException

/** Creates TV recommendation notifications. Call build from a background worker. */
class RecommendationBuilder {
    private lateinit var context: Context
    private var id = 0
    private var priority = 0
    private var icon = 0
    private var title: String? = null
    private var description: String? = null
    private var image: String? = null
    private var background: String? = null
    private var intent: PendingIntent? = null

    fun setContext(value: Context) = apply { context = value.applicationContext }
    fun setId(value: Int) = apply { id = value }
    fun setPriority(value: Int) = apply { priority = value }
    fun setSmallIcon(value: Int) = apply { icon = value }
    fun setTitle(value: String?) = apply { title = value }
    fun setDescription(value: String?) = apply { description = value }
    fun setImage(value: String?) = apply { image = value }
    fun setBackgroundContentUri(value: String?) = apply { background = value }
    fun setIntent(value: PendingIntent?) = apply { intent = value }

    fun build(): Notification? {
        ensureChannel(context)
        val notifications = NotificationManagerCompat.from(context)
        if (!notifications.areNotificationsEnabled()) return null
        val bitmap = image?.takeIf { it.isNotBlank() }?.let {
            try {
                Picasso.get().load(it).resize(context.resources.getDimensionPixelSize(R.dimen.card_width),
                    context.resources.getDimensionPixelSize(R.dimen.card_height)).get()
            } catch (error: IOException) {
                Timber.w(error, "Could not load recommendation image")
                null
            }
        }
        val extras = Bundle().apply { background?.let { putString(Notification.EXTRA_BACKGROUND_IMAGE_URI, it) } }
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setContentTitle(title).setContentText(description).setPriority(priority.coerceIn(-2, 2))
            .setLocalOnly(true).setAutoCancel(true).setColor(ContextCompat.getColor(context, R.color.primary))
            .setCategory(Notification.CATEGORY_RECOMMENDATION).setLargeIcon(bitmap)
            .setSmallIcon(icon).setContentIntent(intent).setExtras(extras)
            .apply { if (bitmap != null) setStyle(NotificationCompat.BigPictureStyle().bigPicture(bitmap)) }
            .build()
        return try { notifications.notify(id, notification); notification }
        catch (_: SecurityException) { null }
    }

    companion object {
        private const val CHANNEL = "tv_recommendations"
        @JvmStatic fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                manager.createNotificationChannel(NotificationChannel(CHANNEL,
                    context.getString(R.string.tv_recommendations_title), NotificationManager.IMPORTANCE_LOW))
            }
        }
    }
}

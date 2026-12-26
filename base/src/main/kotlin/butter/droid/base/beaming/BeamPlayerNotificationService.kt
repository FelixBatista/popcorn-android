// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.beaming

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.media.app.NotificationCompat.MediaStyle
import butter.droid.base.ButterApplication
import butter.droid.base.R
import com.connectsdk.device.ConnectableDevice
import com.connectsdk.service.capability.MediaControl
import com.connectsdk.service.capability.listeners.ResponseListener
import com.connectsdk.service.command.ServiceCommandError
import com.connectsdk.service.command.ServiceSubscription
import com.squareup.picasso.Picasso
import com.squareup.picasso.Target

/** Notification controls for a remote player. All subscriptions end with the service. */
class BeamPlayerNotificationService : Service() {
    private var manager: BeamManager? = null
    private var control: MediaControl? = null
    private var subscription: ServiceSubscription<MediaControl.PlayStateListener>? = null
    private var playing = false
    private var image: Bitmap? = null
    private val notifications get() = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    private val deviceListener = object : BeamDeviceListener() {
        override fun onDeviceDisconnected(device: ConnectableDevice) { stopSelf() }
    }
    private val stateListener = object : MediaControl.PlayStateListener {
        override fun onSuccess(state: MediaControl.PlayStateStatus) {
            playing = state == MediaControl.PlayStateStatus.Playing
            showNotification()
        }
        override fun onError(error: ServiceCommandError) = Unit
    }
    private val imageTarget = object : Target {
        override fun onBitmapLoaded(bitmap: Bitmap, from: Picasso.LoadedFrom) {
            image = bitmap
            showNotification()
        }
        override fun onBitmapFailed(error: Exception, drawable: Drawable?) = Unit
        override fun onPrepareLoad(placeHolderDrawable: Drawable?) = Unit
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (manager == null) {
            val current = BeamManager.getInstance(this)
            val info = current.streamInfo
            val media = current.mediaControl
            if (info == null || media == null) {
                stopSelf()
                return START_NOT_STICKY
            }
            manager = current
            control = media
            current.addDeviceListener(deviceListener)
            subscription = media.subscribePlayState(stateListener)
            media.getPlayState(stateListener)
            info.getImageUrl()?.takeIf(String::isNotBlank)?.let {
                Picasso.get().load(it).resize(400, 400).centerInside().into(imageTarget)
            }
        } else {
            handleAction(intent?.action)
        }
        return START_NOT_STICKY
    }

    private fun handleAction(action: String?) {
        val media = control ?: return
        when (action) {
            ACTION_PLAY, ACTION_PAUSE -> {
                val response = object : ResponseListener<Any> {
                    override fun onSuccess(result: Any) { media.getPlayState(stateListener) }
                    override fun onError(error: ServiceCommandError) { media.getPlayState(stateListener) }
                }
                if (action == ACTION_PLAY) media.play(response) else media.pause(response)
            }
            ACTION_REWIND, ACTION_FORWARD -> media.getPosition(object : MediaControl.PositionListener {
                override fun onSuccess(position: Long) {
                    val delta = if (action == ACTION_REWIND) -10_000L else 10_000L
                    media.seek((position + delta).coerceAtLeast(0), null)
                }
                override fun onError(error: ServiceCommandError) = Unit
            })
            ACTION_STOP -> { manager?.stopVideo(); stopSelf() }
        }
    }

    private fun action(icon: Int, title: String, action: String): NotificationCompat.Action {
        val intent = Intent(this, BeamPlayerNotificationService::class.java).setAction(action)
        val pending = PendingIntent.getService(this, action.hashCode(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Action.Builder(icon, title, pending).build()
    }

    private fun showNotification() {
        val info = manager?.streamInfo ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            notifications.createNotificationChannel(NotificationChannel(CHANNEL_ID, "Remote playback",
                NotificationManager.IMPORTANCE_LOW))
        }
        val stop = Intent(this, BeamPlayerNotificationService::class.java).setAction(ACTION_STOP)
        val pending = PendingIntent.getService(this, ACTION_STOP.hashCode(), stop,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notif_logo)
            .setContentTitle(info.getTitle() ?: "Video")
            .setContentText(getString(R.string.app_name))
            .setDeleteIntent(pending)
            .setStyle(MediaStyle().setShowActionsInCompactView(0, 1, 2))
            .setOngoing(true).setOnlyAlertOnce(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .addAction(action(R.drawable.ic_av_rewind, "Rewind", ACTION_REWIND))
            .addAction(if (playing) action(R.drawable.ic_av_pause, "Pause", ACTION_PAUSE)
                else action(R.drawable.ic_av_play, "Play", ACTION_PLAY))
            .addAction(action(R.drawable.ic_av_forward, "Fast forward", ACTION_FORWARD))
        image?.let { builder.setLargeIcon(it) }
        try {
            notifications.notify(NOTIFICATION_ID, builder.build())
        } catch (_: SecurityException) {
            // Android may deny notification permission.
        }
    }

    override fun onDestroy() {
        subscription?.unsubscribe()
        manager?.removeDeviceListener(deviceListener)
        Picasso.get().cancelRequest(imageTarget)
        notifications.cancel(NOTIFICATION_ID)
        subscription = null
        control = null
        manager = null
        super.onDestroy()
    }

    companion object {
        const val ACTION_PLAY = "action_play"
        const val ACTION_PAUSE = "action_pause"
        private const val ACTION_REWIND = "action_rewind"
        private const val ACTION_FORWARD = "action_fast_foward"
        private const val ACTION_STOP = "action_stop"
        private const val NOTIFICATION_ID = 6991
        private const val CHANNEL_ID = "remote_playback"

        @JvmStatic fun cancelNotification() {
            val context = ButterApplication.getAppContext()
            (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(NOTIFICATION_ID)
        }
    }
}

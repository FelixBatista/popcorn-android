// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.tv.activities

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationManagerCompat
import butter.droid.tv.R
import butter.droid.tv.service.RecommendationScheduler

class TVRecommendationSettingsActivity : Activity() {
    private lateinit var toggle: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val padding = (32 * resources.displayMetrics.density + 0.5f).toInt()
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, padding, padding, padding)
        }
        layout.addView(TextView(this).apply {
            setText(R.string.tv_recommendations_summary)
            textSize = 20f
        })
        toggle = Button(this).apply { setOnClickListener { toggleRecommendations() } }
        layout.addView(toggle)
        setContentView(layout)
        updateButton()
    }

    private fun toggleRecommendations() {
        if (RecommendationScheduler.isEnabled(this)) {
            RecommendationScheduler.setEnabled(this, false)
            updateButton()
        } else if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFICATIONS)
        } else if (NotificationManagerCompat.from(this).areNotificationsEnabled()) {
            RecommendationScheduler.setEnabled(this, true)
            updateButton()
        } else showPermissionMessage()
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<String>, results: IntArray) {
        super.onRequestPermissionsResult(code, permissions, results)
        if (code != REQUEST_NOTIFICATIONS) return
        if (results.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            RecommendationScheduler.setEnabled(this, true)
            updateButton()
        } else showPermissionMessage()
    }

    private fun updateButton() {
        toggle.setText(if (RecommendationScheduler.isEnabled(this)) R.string.tv_recommendations_disable
            else R.string.tv_recommendations_enable)
    }

    private fun showPermissionMessage() {
        Toast.makeText(this, R.string.tv_recommendations_permission, Toast.LENGTH_LONG).show()
    }

    private companion object { const val REQUEST_NOTIFICATIONS = 1 }
}

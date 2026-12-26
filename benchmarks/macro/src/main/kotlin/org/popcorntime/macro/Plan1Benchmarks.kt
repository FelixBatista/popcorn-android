// SPDX-License-Identifier: GPL-3.0-or-later
package org.popcorntime.macro

import android.content.Intent
import android.os.SystemClock
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.BaselineProfileMode
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private val pkg get() = InstrumentationRegistry.getArguments().getString("targetPackage")
    ?: InstrumentationRegistry.getArguments().getString("targetPackageName")
    ?: if (InstrumentationRegistry.getArguments().getString("targetPackageOverride") == "tv")
        "org.popcorntime.android.modern.tv.dev" else "org.popcorntime.android.modern"

private fun launcher(): Intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    .setClassName(pkg, if (pkg.contains(".tv.")) "butter.droid.tv.activities.TVLaunchActivity"
        else "butter.droid.activities.MainActivity")
    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

@RunWith(AndroidJUnit4::class)
class Plan1Macrobenchmark {
    @get:Rule val rule = MacrobenchmarkRule()

    @Test fun coldStartup() = rule.measureRepeated(
        packageName = pkg, metrics = listOf(StartupTimingMetric(), FrameTimingMetric()),
        compilationMode = CompilationMode.None(), startupMode = StartupMode.COLD, iterations = 20,
        setupBlock = { pressHome() }, measureBlock = {
            startActivityAndWait(launcher())
            // Keep the trace open through the frame following reportFullyDrawn.
            SystemClock.sleep(1000)
        }
    )

    @Test fun coldStartupWithBaseline() = rule.measureRepeated(
        packageName = pkg, metrics = listOf(StartupTimingMetric(), FrameTimingMetric()),
        compilationMode = CompilationMode.Partial(BaselineProfileMode.Require),
        startupMode = StartupMode.COLD, iterations = 20,
        setupBlock = { pressHome() }, measureBlock = {
            startActivityAndWait(launcher())
            SystemClock.sleep(1000)
        }
    )

    @Test fun catalogFrames() = rule.measureRepeated(
        packageName = pkg, metrics = listOf(FrameTimingMetric()),
        compilationMode = CompilationMode.None(), iterations = 10,
        setupBlock = {
            startActivityAndWait(Intent().setClassName(pkg, "org.popcorntime.profile.ProfileJourneyActivity")
                .putExtra("journey", "catalog").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        },
        measureBlock = {
            val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
            device.swipe(device.displayWidth / 2, device.displayHeight * 4 / 5,
                device.displayWidth / 2, device.displayHeight / 5, 25)
        }
    )
}

@RunWith(AndroidJUnit4::class)
class Plan1BaselineProfile {
    @get:Rule val profile = BaselineProfileRule()

    @Test fun startup() = profile.collect(packageName = pkg, maxIterations = 5, stableIterations = 2,
        strictStability = false, includeInStartupProfile = true) {
        startActivityAndWait(launcher())
    }

    @Test fun catalogDetailPlayer() = profile.collect(packageName = pkg, maxIterations = 5, stableIterations = 2,
        strictStability = false, includeInStartupProfile = false) {
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        for (journey in listOf("catalog", "detail", "player")) {
            startActivityAndWait(Intent().setClassName(pkg, "org.popcorntime.profile.ProfileJourneyActivity")
                .putExtra("journey", journey).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            device.wait(Until.hasObject(By.pkg(pkg).depth(0)), 5000)
            SystemClock.sleep(2000)
            if (journey == "catalog") device.swipe(device.displayWidth / 2, device.displayHeight * 4 / 5,
                device.displayWidth / 2, device.displayHeight / 5, 25)
            device.pressBack()
        }
    }
}

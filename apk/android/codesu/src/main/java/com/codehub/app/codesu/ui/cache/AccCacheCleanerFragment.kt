package com.codehub.app.codesu.ui.cache

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.navigation.fragment.findNavController
import com.codehub.app.codesu.MainActivity
import com.codehub.app.codesu.R
import com.codehub.app.codesu.acc.MainViewModel
import com.codehub.app.codesu.acc.ui.AccTheme
import com.codehub.app.codesu.acc.ui.App
import com.codehub.app.codesu.acc.ui.AppActions
import com.codehub.app.codesu.acc.UiState

/** ACC cleaner UI hosted inside CodeSu; the surrounding CodeSu navigation stays intact. */
class AccCacheCleanerFragment : Fragment() {
    private val vm: MainViewModel by viewModels()
    private val notifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { vm.refresh() }

    override fun onResume() {
        super.onResume()
        vm.refresh()
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, state: Bundle?): View =
        ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                AccTheme {
                    App(
                        vm = vm,
                        actions = AppActions(
                            statusAction = ::onStatusAction,
                            requestNotifications = ::askNotifications,
                            openAppInfo = {
                                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.fromParts("package", requireContext().packageName, null)))
                            },
                            openUsageAccess = { openSettings(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) },
                            openAccessibility = { openSettings(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
                            openShizuku = ::openCodeService,
                            getShizuku = ::openCodeService,
                            openUrl = { url -> if (url.startsWith("https://")) openSettings(Intent(Intent.ACTION_VIEW, Uri.parse(url))) },
                        ),
                        initialScreen = arguments?.getString("acc_screen") ?: "home",
                        onExit = { runCatching { findNavController().navigateUp() } },
                    )
                }
            }
        }

    private fun onStatusAction(ui: UiState) {
        when {
            ui.active != null && !ui.usageAccess -> openSettings(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
            ui.backend == com.codehub.app.codesu.acc.Backend.Accessibility ->
                openSettings(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            ui.shizuku == com.codehub.app.codesu.acc.ShizukuState.NeedsPermission -> vm.requestPermission()
            else -> openCodeService()
        }
    }

    private fun openCodeService() {
        runCatching { findNavController().navigate(R.id.navigation_code_engine) }
    }

    private fun openSettings(intent: Intent) { runCatching { startActivity(intent) } }

    private fun askNotifications() {
        if (Build.VERSION.SDK_INT >= 33 &&
            requireContext().checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}

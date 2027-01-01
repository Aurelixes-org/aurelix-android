package link.aurelixes.android

import android.Manifest
import android.content.ClipData
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.browser.customtabs.CustomTabsIntent
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import link.aurelixes.android.core.service.OAuthPkceHelper
import link.aurelixes.android.core.shared.AurelixEndpoints
import link.aurelixes.android.ui.AurelixApp
import link.aurelixes.android.ui.AurelixViewModel
import java.io.File

class MainActivity : ComponentActivity() {

    private val viewModel: AurelixViewModel by viewModels {
        AurelixViewModel.factory((application as AurelixApplication).container)
    }

    private var pendingApkToInstall: File? = null

    private val vpnPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        viewModel.logUiEvent("vpnPermissionResult resultCode=${result.resultCode}")
        if (result.resultCode == RESULT_OK) {
            viewModel.connectVpnAfterPermissionGranted()
        } else {
            viewModel.onVpnPermissionDenied()
        }
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        viewModel.logUiEvent("notificationPermissionResult granted=$granted")
        proceedWithVpnPrepare()
    }

    private val unknownSourcesLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        val pending = pendingApkToInstall
        if (pending != null && packageManager.canRequestPackageInstalls()) {
            pendingApkToInstall = null
            launchApkInstaller(pending)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleDeepLink(intent)

        setContent {
            AurelixApp(
                viewModel = viewModel,
                onRequestToggleVpn = ::handleToggleVpnRequest,
                onOpenOAuthBrowser = ::launchCustomTab,
                onOpenRegisterPage = { launchExternalUrl(OAuthPkceHelper.DEFAULT_REGISTER_URL) },
                onOpenPricingPage = { launchExternalUrl(PORTAL_PRICING_URL) },
                onDownloadAndInstallUpdate = {
                    viewModel.downloadAndInstallUpdate(
                        cacheDir = cacheDir,
                        onReadyToInstall = ::requestApkInstall,
                    )
                },
            )
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.syncVpnState()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleDeepLink(intent)
    }

    private fun handleToggleVpnRequest() {
        val activeOrStarting = viewModel.isVpnActiveOrStarting()
        viewModel.logUiEvent("tap toggleVpn activeOrStarting=$activeOrStarting")
        if (activeOrStarting) {
            viewModel.disconnectVpn()
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            viewModel.logUiEvent("requesting POST_NOTIFICATIONS permission")
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            proceedWithVpnPrepare()
        }
    }

    private fun proceedWithVpnPrepare() {
        val prepareIntent = VpnService.prepare(this)
        if (prepareIntent != null) {
            viewModel.logUiEvent("VpnService.prepare returned consent intent")
            vpnPermissionLauncher.launch(prepareIntent)
        } else {
            viewModel.logUiEvent("VpnService.prepare already granted -> connect")
            viewModel.connectVpnAfterPermissionGranted()
        }
    }

    private fun requestApkInstall(apkFile: File) {
        if (!packageManager.canRequestPackageInstalls()) {
            pendingApkToInstall = apkFile
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:$packageName"),
            )
            unknownSourcesLauncher.launch(intent)
            return
        }
        launchApkInstaller(apkFile)
    }

    private fun launchApkInstaller(apkFile: File) {
        val uri = FileProvider.getUriForFile(
            this,
            "${BuildConfig.APPLICATION_ID}.fileprovider",
            apkFile,
        )
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            clipData = ClipData.newRawUri(null, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { startActivity(installIntent) }
            .onFailure { Log.e("MainActivity", "Failed to launch APK installer", it) }
    }

    private fun handleDeepLink(intent: Intent?) {
        val uri = intent?.data ?: return
        if (uri.scheme == "aurelix" && uri.host == "auth" && uri.path?.startsWith("/callback") == true) {
            val code = uri.getQueryParameter("code")
            val state = uri.getQueryParameter("state")
            // Clear the consumed deep link data so Activity recreation never replays a stale single-use code.
            intent.data = null
            viewModel.handleOAuthCallback(code = code, state = state)
        }
    }

    private fun launchCustomTab(url: String) {
        val uri = Uri.parse(url)
        runCatching {
            CustomTabsIntent.Builder()
                .setShowTitle(true)
                .build()
                .launchUrl(this, uri)
        }.onFailure {
            launchExternalUrl(url)
        }
    }

    private fun launchExternalUrl(url: String) {
        runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }
    }

    companion object {
        const val PORTAL_PRICING_URL = AurelixEndpoints.PRICING_URL
    }
}

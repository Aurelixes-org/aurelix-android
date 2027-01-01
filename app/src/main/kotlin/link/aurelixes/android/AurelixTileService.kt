package link.aurelixes.android

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.VpnService
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.core.content.ContextCompat
import link.aurelixes.android.core.vpn.AurelixVpnService
import link.aurelixes.android.core.vpn.RuleSetAssetExtractor
import link.aurelixes.android.core.vpn.SingBoxConfigBuilder
import link.aurelixes.android.core.vpn.SingBoxLocalOptions
import link.aurelixes.android.core.vpn.VpnIpcContract
import link.aurelixes.android.core.vpn.VpnRuntimeStorage

/**
 * Quick Settings Tile for one-tap VPN toggle and live status reflection from the notification shade.
 */
class AurelixTileService : TileService() {

    private var lastKnownState: String = VpnIpcContract.STATE_STOPPED

    private val stateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != VpnIpcContract.ACTION_STATE_CHANGED) return
            lastKnownState = intent.getStringExtra(VpnIpcContract.EXTRA_STATE)
                ?: VpnIpcContract.STATE_STOPPED
            renderTile(
                stateName = lastKnownState,
                activeNode = intent.getStringExtra(VpnIpcContract.EXTRA_SELECTED_NODE),
            )
        }
    }

    override fun onStartListening() {
        super.onStartListening()
        ContextCompat.registerReceiver(
            this,
            stateReceiver,
            IntentFilter(VpnIpcContract.ACTION_STATE_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        runCatching {
            val queryIntent = Intent(this, AurelixVpnService::class.java).apply {
                action = VpnIpcContract.ACTION_QUERY_STATE
            }
            startService(queryIntent)
        }
        renderTile(lastKnownState, activeNode = null)
    }

    override fun onStopListening() {
        runCatching { unregisterReceiver(stateReceiver) }
        super.onStopListening()
    }

    override fun onClick() {
        super.onClick()
        if (lastKnownState == VpnIpcContract.STATE_CONNECTED ||
            lastKnownState == VpnIpcContract.STATE_STARTING ||
            lastKnownState == VpnIpcContract.STATE_RECONNECTING
        ) {
            val stopIntent = Intent(this, AurelixVpnService::class.java).apply {
                action = VpnIpcContract.ACTION_STOP
            }
            runCatching { startService(stopIntent) }
            return
        }

        // Check if VPN permission is already granted and a cached sing-box config exists.
        if (VpnService.prepare(this) != null) {
            openMainApp()
            return
        }

        val container = (application as? AurelixApplication)?.container
        val membershipId = container?.tokenStore?.readSelectedMembershipId()
        val cached = membershipId?.let { container.profileCacheStore.read(it) }
        if (container == null || cached == null) {
            openMainApp()
            return
        }

        val mode = container.vpnController.routingMode.value
        val versionCode = VpnRuntimeStorage.resolveCurrentVersionCode(this)
        val migrated = VpnRuntimeStorage.migrateIfAppVersionChanged(
            filesDir = filesDir,
            cacheDir = cacheDir,
            currentVersionCode = versionCode,
        )
        val cacheDb = VpnRuntimeStorage.cacheDbFile(filesDir).absolutePath
        val localRuleSets = RuleSetAssetExtractor.ensureExtracted(this, forceRefresh = migrated)
        val builtConfig = container.configBuilder.build(
            rawConfigJson = cached.rawSingBoxConfigJson,
            routingMode = mode,
            selectedNodeId = SingBoxConfigBuilder.DEFAULT_AUTO_TAG,
            localOptions = SingBoxLocalOptions(
                cacheFilePath = cacheDb,
                localRuleSetPaths = localRuleSets,
            ),
            customRules = container.customRuleManager.rules.value,
        ).getOrNull()

        if (builtConfig == null) {
            openMainApp()
            return
        }

        val configPath = runCatching {
            VpnRuntimeStorage.writeActiveConfig(filesDir, builtConfig).absolutePath
        }.getOrNull()
        if (configPath == null) {
            openMainApp()
            return
        }

        val startIntent = Intent(this, AurelixVpnService::class.java).apply {
            action = VpnIpcContract.ACTION_START
            putExtra(VpnIpcContract.EXTRA_CONFIG_PATH, configPath)
            putExtra(VpnIpcContract.EXTRA_ROUTING_MODE, mode.wireValue)
            putExtra(VpnIpcContract.EXTRA_SELECTED_NODE, SingBoxConfigBuilder.DEFAULT_AUTO_TAG)
            putStringArrayListExtra(
                VpnIpcContract.EXTRA_BYPASS_PACKAGES,
                ArrayList(container.tokenStore.readBypassPackages()),
            )
            putExtra(VpnIpcContract.EXTRA_NOTIFICATION_TITLE, getString(R.string.app_name))
            putExtra(VpnIpcContract.EXTRA_NOTIFICATION_CONNECTED_TEXT, getString(R.string.vpn_state_connected))
            putExtra(VpnIpcContract.EXTRA_NOTIFICATION_DISCONNECT_TEXT, getString(R.string.vpn_action_disconnect))
        }
        runCatching { ContextCompat.startForegroundService(this, startIntent) }
            .onFailure { openMainApp() }
    }

    private fun openMainApp() {
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pi = PendingIntent.getActivity(
                this,
                0,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            startActivityAndCollapse(pi)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    private fun renderTile(stateName: String, activeNode: String?) {
        val tile = qsTile ?: return
        tile.label = getString(R.string.app_name)
        when (stateName) {
            VpnIpcContract.STATE_CONNECTED -> {
                tile.state = Tile.STATE_ACTIVE
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = activeNode?.takeIf { it.isNotBlank() }
                        ?: getString(R.string.vpn_state_connected)
                }
            }
            VpnIpcContract.STATE_STARTING,
            VpnIpcContract.STATE_RECONNECTING,
            -> {
                tile.state = Tile.STATE_ACTIVE
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = getString(R.string.vpn_state_starting)
                }
            }
            else -> {
                tile.state = Tile.STATE_INACTIVE
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = getString(R.string.vpn_state_stopped)
                }
            }
        }
        tile.updateTile()
    }
}

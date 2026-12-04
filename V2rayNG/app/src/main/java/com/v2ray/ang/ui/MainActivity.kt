package com.v2ray.ang.ui

import android.animation.ObjectAnimator
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.view.View
import android.net.NetworkCapabilities
import android.net.ConnectivityManager
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import android.view.Menu
import android.view.MenuItem
import android.view.animation.LinearInterpolator
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.ActionBarDrawerToggle
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.PopupMenu
import androidx.appcompat.widget.SearchView
import androidx.constraintlayout.widget.ConstraintSet
import androidx.drawerlayout.widget.DrawerLayout
import androidx.core.content.ContextCompat
import androidx.core.view.GravityCompat
import androidx.core.view.isVisible
import androidx.core.widget.ImageViewCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.tabs.TabLayoutMediator
import com.v2ray.ang.AppConfig
import com.v2ray.ang.AppConfig.PROXY_ONLY
import com.v2ray.ang.AppConfig.VPN
import com.v2ray.ang.BuildConfig
import com.v2ray.ang.R
import com.v2ray.ang.core.CoreServiceManager
import com.v2ray.ang.databinding.ActivityMainBinding
import com.v2ray.ang.databinding.ItemNavSumraxBinding
import com.v2ray.ang.databinding.NavTrafficFooterBinding
import com.v2ray.ang.enums.EConfigType
import com.v2ray.ang.extension.isGroupType
import com.v2ray.ang.extension.toSpeedString
import com.v2ray.ang.extension.toTrafficString
import com.v2ray.ang.enums.PermissionType
import com.v2ray.ang.extension.toast
import com.v2ray.ang.extension.toastError
import com.v2ray.ang.dto.entities.SubscriptionCache
import com.v2ray.ang.dto.entities.SubscriptionItem
import com.v2ray.ang.handler.AngConfigManager
import com.v2ray.ang.handler.AppUpdateRunner
import com.v2ray.ang.handler.ConnectionOrchestrator
import com.v2ray.ang.handler.MmkvManager
import com.v2ray.ang.handler.MonthlyTrafficTracker
import com.v2ray.ang.handler.SettingsChangeManager
import com.v2ray.ang.handler.SettingsManager
import com.v2ray.ang.handler.ServerListsManager
import com.v2ray.ang.handler.SubscriptionRenewalReminder
import com.v2ray.ang.handler.SubscriptionUpdater
import com.v2ray.ang.handler.TrafficStatsHelper
import com.v2ray.ang.util.LogUtil
import com.v2ray.ang.util.ProfileAutoSelector
import com.v2ray.ang.util.ProfileDaysCountdown
import com.v2ray.ang.util.ProfileRemarkParser
import com.v2ray.ang.util.SumrakServerProtocol
import com.v2ray.ang.util.HwidManager
import com.v2ray.ang.util.NpvsImportHelper
import com.v2ray.ang.util.npvs.NpvsV5Decryptor
import com.v2ray.ang.util.ServerDisplayName
import com.v2ray.ang.util.SubscriptionDisplayNames
import com.v2ray.ang.util.ProfileSettingsApplier
import com.v2ray.ang.util.Utils
import com.v2ray.ang.util.encrypt.EncryptedCryptResolver
import com.sumrax.app.redesign.VpnRedesignViewModel
import com.v2ray.ang.viewmodel.MainViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : HelperBaseActivity() {
    internal enum class ConnectionUiState {
        DISCONNECTED, CONNECTING, CONNECTED, ERROR
    }

    private enum class BottomTab { HOME, SERVERS, SETTINGS }

    internal val binding by lazy {
        ActivityMainBinding.inflate(layoutInflater)
    }

    val mainViewModel: MainViewModel by viewModels()
    internal val vpnRedesignViewModel: VpnRedesignViewModel by viewModels()
    private lateinit var groupPagerAdapter: GroupPagerAdapter
    private var tabMediator: TabLayoutMediator? = null
    private var speedometerJob: Job? = null
    private var subscriptionRenewHourlyJob: Job? = null
    private var connectionStatusTickerJob: Job? = null
    private var pendingRenewSubscriptionId: String? = null
    private var navTrafficBinding: NavTrafficFooterBinding? = null
    private var lastQueryTime = 0L
    private var sessionProxyDownBytes = 0L
    private var sessionProxyUpBytes = 0L
    private var sessionDirectDownBytes = 0L
    private var sessionDirectUpBytes = 0L
    internal var connectionUiState = ConnectionUiState.DISCONNECTED
    internal var connectionErrorMessage: String? = null
    private var lastHandshakeDelayMs: Long? = null
    private var lastHandshakeIp: String? = null
    private var watchDaysGuid: String? = null
    private var watchDaysSubId: String? = null
    private var watchDaysRemarks: String? = null
    private var isSmartScanning = false
    private var smartConnectGeneration = 0
    private var showingServerScreen = false
    private lateinit var homeServerAdapter: SumrakHomeConfigAdapter
    private var serversListHidden = false
    private var expandedSubscriptionIds: MutableSet<String> = mutableSetOf()
    private val connectionOrchestrator by lazy { ConnectionOrchestrator(lifecycleScope) }
    private var userWantsVpnConnected = false
    private var pendingVpnConnectAction: (() -> Unit)? = null
    private var smartConnectWaitJob: Job? = null
    private val connectivityManager by lazy {
        getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager
    }
    private var bottomTab = BottomTab.HOME
    private var serversSearchQuery = ""

    private val homePanel get() = binding.jumpjumpHomeInclude
    private val homeAuthorFooter get() = homePanel.homeAuthorFooter

    private val requestVpnPermission = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode == RESULT_OK) {
            pendingVpnConnectAction?.invoke() ?: startV2RayAfterPermission()
            pendingVpnConnectAction = null
        } else {
            pendingVpnConnectAction = null
            userWantsVpnConnected = false
            connectionOrchestrator.cancelAll()
            connectionOrchestrator.markConnectFinished()
            connectionErrorMessage = getString(R.string.toast_permission_denied)
            connectionUiState = ConnectionUiState.ERROR
            applyConnectionUi()
        }
    }
    private val requestActivityLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (SettingsChangeManager.consumeRestartService() && mainViewModel.isRunning.value == true) {
            restartV2Ray()
        }
        if (SettingsChangeManager.consumeSetupGroupTab()) {
            setupGroupTab()
        }
    }
    private val addSubscriptionLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode != RESULT_OK) return@registerForActivityResult
        MmkvManager.decodeSubscriptions().forEach { expandedSubscriptionIds.add(it.guid) }
        saveExpandedSubscriptions()
        mainViewModel.reloadServerList()
        setupGroupTab()
        refreshGroupTabTitles()
        refreshPickerList()
        refreshHomeSubscriptionCard()
        setBottomTab(BottomTab.SERVERS)
    }


    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(binding.root)
        setupToolbar(binding.toolbar, false, getString(R.string.title_server))

        // setup viewpager and tablayout
        groupPagerAdapter = GroupPagerAdapter(this, emptyList())
        binding.viewPager.adapter = groupPagerAdapter
        binding.viewPager.isUserInputEnabled = true

        // setup navigation drawer
        setupNavigationDrawer()

        MonthlyTrafficTracker.checkPeriodOnLaunch(this)

        binding.fab.setOnClickListener { handleFabAction() }
        binding.fabUpdateSub.setOnClickListener { handleUpdateSubscription() }
        binding.fabPing.setOnClickListener { handlePingProfiles() }
        binding.layoutTest.setOnClickListener { handleLayoutTestClick() }

        setupServerPicker()
        setupHomeControls()
        setupComposeRedesignIfEnabled()
        setupFabBackgrounds()
        setupGroupTab()
        setupViewModel()
        SubscriptionUpdater.sync()
        mainViewModel.reloadServerList()
        refreshDaysRemaining()

        maybeShowOnboarding()
        maybeUpdateSubscriptionsOnLaunch()
        maybeCheckAppUpdate()

        checkAndRequestPermission(PermissionType.POST_NOTIFICATIONS) {
        }

        if (savedInstanceState == null) {
            handleIncomingImportIntent(intent)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingImportIntent(intent)
    }

    private fun maybeShowOnboarding() {
        if (MmkvManager.decodeSettingsBool(AppConfig.PREF_ONBOARDING_DONE, false)) return
        startActivity(Intent(this, OnboardingActivity::class.java))
    }

    private fun maybeUpdateSubscriptionsOnLaunch() {
        if (!SettingsManager.isSubscriptionUpdateOnLaunchEnabled()) return
        lifecycleScope.launch(Dispatchers.IO) {
            val result = mainViewModel.updateConfigViaSubAll()
            withContext(Dispatchers.Main) {
                if (result.configCount > 0) {
                    mainViewModel.reloadServerList()
                    refreshGroupTabTitles()
                    SubscriptionUpdater.sync(forceReschedule = true)
                }
            }
        }
    }

    private fun maybeCheckAppUpdate() {
        com.v2ray.ang.handler.AppUpdateScheduler.enqueueImmediate()
    }

    private fun setupHomeControls() {
        homePanel.toolbarMainSettings.setOnClickListener {
            requestActivityLauncher.launch(Intent(this, SettingsActivity::class.java))
        }
        homePanel.toolbarMainAdd.setOnClickListener {
            addSubscriptionLauncher.launch(Intent(this, SumrakAddSubscriptionActivity::class.java))
        }
        homePanel.connectionModeSwitch.isSmartMode = SettingsManager.isSmartConnectionMode()
        homePanel.connectionModeSwitch.onModeChanged = { smart ->
            SettingsManager.setConnectionMode(smart)
            updateSmartPickedLabel()
            toast(
                if (smart) getString(R.string.sumrax_smart_tap_hint)
                else getString(R.string.sumrax_manual_tap_hint)
            )
        }
        homePanel.tvSubscriptionRenewToggle.setOnClickListener {
            pendingRenewSubscriptionId?.takeIf { it.isNotBlank() }?.let { refreshSubscriptionGroup(it) }
        }
        homePanel.btnPower.setOnClickListener { handleFabAction() }
        homePanel.tvConnectionRetry.setOnClickListener {
            connectionErrorMessage = null
            userWantsVpnConnected = true
            beginServiceConnect()
        }
        homePanel.btnAiHelper.setOnClickListener {
            toast(getString(R.string.sumrax_nav_ai_coming_soon))
        }
        homePanel.btnAddSubscription.setOnClickListener {
            addSubscriptionLauncher.launch(Intent(this, SumrakAddSubscriptionActivity::class.java))
        }
        homePanel.root.findViewById<View>(R.id.card_subscription_summary)?.setOnClickListener {
            expandPrimarySubscriptionOnHome()
        }
        homePanel.btnClipboard.setOnClickListener { importClipboard(fromHome = true) }
        homePanel.btnQrCode.setOnClickListener { importQRcode(fromHome = true) }
        homeAuthorFooter.tvHomeFooterPing.setOnClickListener { handleLayoutTestClick() }
        homePanel.tvHomeConnectionTest.setOnClickListener { handleLayoutTestClick() }
        homePanel.tvHideAll.setOnClickListener { toggleServersListHidden() }
        homePanel.btnCopyHwid.setOnClickListener { copyHomeHwid() }
        homePanel.llHwid.setOnClickListener {
            if (HwidManager.isUseCustomHwid()) {
                showCustomHwidDialog()
            } else {
                copyHomeHwid()
            }
        }
        homePanel.hwidSendSwitch.isHwidOn = HwidManager.isSendHwidEnabled()
        homePanel.hwidSendSwitch.onChanged = { enabled ->
            HwidManager.setSendHwidEnabled(enabled)
            refreshHomeHwid()
            val toastRes = if (enabled) R.string.sumrax_hwid_enabled_toast else R.string.sumrax_hwid_disabled_toast
            val hwid = HwidManager.resolveHwid(this)
            toast(
                if (enabled && hwid.length > 8) {
                    getString(toastRes, hwid.take(8))
                } else {
                    getString(toastRes, "")
                }
            )
        }
        homePanel.hwidSourceSwitch.isCustomMode = HwidManager.isUseCustomHwid()
        homePanel.hwidSourceSwitch.onChanged = { custom ->
            if (custom && HwidManager.customHwidValue().isEmpty()) {
                homePanel.hwidSourceSwitch.isCustomMode = false
                showCustomHwidDialog(pendingEnableCustom = true)
            } else {
                HwidManager.setUseCustomHwid(custom)
                refreshHomeHwid()
            }
        }

        refreshHomeHwid()
        refreshServerPickerBar()
        applyConnectionUi()
        setupBottomNavigation()
        applyBottomTabUi()
        setupGlassBackdrop()
        showHomeScreen()
    }

    private fun setupGlassBackdrop() {
        homePanel.root.findViewById<View>(R.id.sumrax_bottom_nav)?.let { SumraxGlassBackdrop.enable(it) }
        homePanel.root.findViewById<View>(R.id.card_subscription_summary)?.let { SumraxGlassBackdrop.enable(it) }
        homePanel.root.findViewById<View>(R.id.et_servers_search)?.let { SumraxGlassBackdrop.enable(it) }
    }

    private fun toggleServersListHidden() {
        if (!hasAnyHomeServers()) return
        serversListHidden = !serversListHidden
        homePanel.rlConfigGroups.isVisible = !serversListHidden
        homePanel.tvHideAll.text = if (serversListHidden) {
            getString(R.string.sumrax_home_show_all)
        } else {
            getString(R.string.hide_everything)
        }
    }

    private fun showHomeAddMenu(anchor: View) {
        val popup = PopupMenu(this, anchor)
        popup.menuInflater.inflate(R.menu.menu_home_add, popup.menu)
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.home_add_subscription -> {
                    startActivity(Intent(this, SubSettingActivity::class.java))
                    true
                }
                else -> onOptionsItemSelected(item)
            }
        }
        popup.show()
    }

    private fun copyHomeHwid() {
        val hwid = HwidManager.resolveHwid(this)
        if (hwid.isEmpty()) return
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("HWID", hwid))
        toast(getString(R.string.toast_success))
    }

    private fun refreshHomeHwid() {
        val hwid = HwidManager.resolveHwid(this)
        homePanel.tvHwid.text = if (hwid.isEmpty() && HwidManager.isUseCustomHwid()) {
            getString(R.string.toast_custom_hwid_required)
        } else {
            getString(R.string.sumrax_home_hwid_format, hwid.ifEmpty { "—" })
        }
        homePanel.hwidSendSwitch.isHwidOn = HwidManager.isSendHwidEnabled()
        homePanel.hwidSourceSwitch.isCustomMode = HwidManager.isUseCustomHwid()
    }

    private fun showCustomHwidDialog(pendingEnableCustom: Boolean = false) {
        val input = android.widget.EditText(this).apply {
            setText(HwidManager.customHwidValue())
            hint = getString(R.string.dialog_custom_hwid_hint)
            setSingleLine()
            val pad = resources.getDimensionPixelSize(R.dimen.padding_spacing_dp16)
            setPadding(pad, pad / 2, pad, pad / 2)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.dialog_custom_hwid_title)
            .setView(input)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val value = input.text?.toString().orEmpty().trim()
                if (value.isEmpty()) {
                    toast(getString(R.string.toast_custom_hwid_required))
                    return@setPositiveButton
                }
                HwidManager.setCustomHwidValue(value)
                if (pendingEnableCustom || !HwidManager.isUseCustomHwid()) {
                    HwidManager.setUseCustomHwid(true)
                }
                refreshHomeHwid()
            }
            .setNegativeButton(android.R.string.cancel) { dialog, _ ->
                dialog.dismiss()
            }
            .show()
    }

    private fun syncHomeLayout() {
        val hasServers = hasAnyHomeServers()
        val onServersTab = bottomTab == BottomTab.SERVERS
        homePanel.emptyStateFooter.isVisible = !hasServers && bottomTab == BottomTab.HOME
        homePanel.rlConfigGroups.isVisible = hasServers && onServersTab
        homePanel.tvHideAll.isVisible = false
        homePanel.root.findViewById<View>(R.id.panel_servers_top)?.isVisible = onServersTab
        if (!hasServers) {
            serversListHidden = false
        }
    }

    private fun updateNavModeBadge() {
        val sidebar = binding.navSidebarInclude
        val isVpn = SettingsManager.isVpnMode()
        sidebar.navBrandInclude.tvNavModeBadge.text = if (isVpn) {
            getString(R.string.sumrax_mode_badge_vpn)
        } else {
            getString(R.string.sumrax_mode_badge_proxy)
        }
    }

    private fun setupServerPicker() {
        expandedSubscriptionIds = loadExpandedSubscriptions().toMutableSet()
        homeServerAdapter = SumrakHomeConfigAdapter(
            object : SumrakHomeConfigAdapter.Callbacks {
                override fun onSelectServer(guid: String) = selectServerFromPicker(guid)
                override fun onEditServer(guid: String, subscriptionId: String) =
                    openHomeServerEditor(guid, subscriptionId)
                override fun onToggleGroup(subscriptionId: String) = toggleHomeGroup(subscriptionId)
                override fun onRefreshGroup(subscriptionId: String) =
                    refreshSubscriptionGroup(subscriptionId)
                override fun onPingGroup(subscriptionId: String) = pingSubscriptionGroup(subscriptionId)
                override fun onMoreGroup(subscriptionId: String, anchor: View) =
                    showHomeGroupMenu(subscriptionId, anchor)
                override fun onServerPingTap(guid: String) = showHomeServerPingDetails(guid)
            }
        )
        homePanel.watchDaysRemaining.setOnClickListener { showSubscriptionExpiryDialog() }
        homePanel.layoutConnectionStatus.setOnClickListener {
            if (connectionUiState == ConnectionUiState.CONNECTED) {
                showConnectionDetailsDialog()
            }
        }
        homePanel.rvConfigGroups.layoutManager = LinearLayoutManager(this)
        homePanel.rvConfigGroups.adapter = homeServerAdapter
        homePanel.rvConfigGroups.setBackgroundResource(android.R.color.transparent)
        homePanel.rvConfigGroups.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (dy != 0) SumraxGlassBackdrop.refreshAll()
            }
        })
        refreshPickerList()
    }

    internal fun refreshPickerList() {
        var rows = SumrakHomeListBuilder.build(expandedSubscriptionIds)
        if (serversSearchQuery.isNotBlank()) {
            rows = SumrakHomeListBuilder.filter(rows, serversSearchQuery)
        }
        homeServerAdapter.submit(rows)
        syncHomeLayout()
    }

    private fun hasAnyHomeServers(): Boolean = countHomeProfiles() > 0

    private fun countHomeProfiles(): Int {
        val subs = MmkvManager.decodeSubscriptions()
        var count = 0
        for (sub in subs) {
            count += MmkvManager.decodeServerList(sub.guid).count { guid ->
                val profile = MmkvManager.decodeServerConfig(guid) ?: return@count false
                !profile.configType.isGroupType()
            }
        }
        if (count > 0) return count
        return MmkvManager.decodeAllServerList().count { guid ->
            val profile = MmkvManager.decodeServerConfig(guid) ?: return@count false
            !profile.configType.isGroupType()
        }
    }

    private fun loadExpandedSubscriptions(): Set<String> {
        var raw = MmkvManager.decodeSettingsString(AppConfig.PREF_HOME_EXPANDED_SUBS, "").orEmpty()
        if (raw.isBlank()) {
            raw = MmkvManager.decodeSettingsString(AppConfig.PREF_HOME_EXPANDED_SUBS_LEGACY, "").orEmpty()
        }
        if (raw.isBlank()) return SumrakHomeListBuilder.defaultExpandedIds()
        return raw.split(',').filter { it.isNotBlank() }.toSet()
    }

    private fun saveExpandedSubscriptions() {
        MmkvManager.encodeSettings(
            AppConfig.PREF_HOME_EXPANDED_SUBS,
            expandedSubscriptionIds.joinToString(",")
        )
    }

    private fun toggleHomeGroup(subscriptionId: String) {
        if (subscriptionId in expandedSubscriptionIds) {
            expandedSubscriptionIds.remove(subscriptionId)
        } else {
            expandedSubscriptionIds.add(subscriptionId)
        }
        saveExpandedSubscriptions()
        refreshPickerList()
    }

    /** After a subscription URL import: expand groups and refresh the home server list. */
    private fun applyHomeUiAfterSubscriptionImport() {
        MmkvManager.decodeSubscriptions().forEach { expandedSubscriptionIds.add(it.guid) }
        saveExpandedSubscriptions()
        mainViewModel.reloadServerList()
        setupGroupTab()
        refreshPickerList()
        refreshServerPickerBar()
        refreshGroupTabTitles()
        refreshDaysRemaining()
        SubscriptionUpdater.sync(forceReschedule = true)
        val profiles = countHomeProfiles()
        val newestSub = MmkvManager.decodeSubscriptions().maxByOrNull { it.subscription.addedTime }
        if (profiles > 0 && newestSub != null) {
            val groupName = SubscriptionDisplayNames.title(
                this,
                newestSub.guid,
                newestSub.subscription.remarks,
            )
            toast(getString(R.string.sumrax_import_sub_result, groupName, profiles))
        } else if (profiles > 0) {
            toast(getString(R.string.title_update_config_count, profiles))
        } else {
            toastError(R.string.toast_failure)
        }
    }

    private fun refreshSubscriptionGroup(subscriptionId: String) {
        lifecycleScope.launch(Dispatchers.IO) {
            val sub = MmkvManager.decodeSubscriptions().find { it.guid == subscriptionId }
                ?: return@launch
            val result = AngConfigManager.updateConfigViaSub(SubscriptionCache(subscriptionId, sub.subscription))
            withContext(Dispatchers.Main) {
                mainViewModel.reloadServerList()
                refreshPickerList()
                val msg = if (result.configCount > 0) {
                    getString(R.string.result_subscription_updated, result.configCount)
                } else if (result.failureCount > 0) {
                    val lastOk = sub.subscription.lastUpdated
                    if (lastOk > 0) {
                        getString(
                            R.string.sumrax_sub_update_failed_last,
                            Utils.formatTimestamp(lastOk, "dd.MM.yyyy HH:mm"),
                        )
                    } else {
                        getString(R.string.title_update_subscription_no_subscription)
                    }
                } else {
                    getString(R.string.title_update_subscription_no_subscription)
                }
                if (result.failureCount > 0) {
                    toastError(msg)
                } else {
                    toast(msg)
                }
            }
        }
    }

    private fun pingSubscriptionGroup(subscriptionId: String) {
        mainViewModel.subscriptionId = subscriptionId
        mainViewModel.reloadServerList()
        handlePingProfiles(showAnimation = false)
        refreshPickerList()
    }

    private fun showHomeServerPingDetails(guid: String) {
        val profile = MmkvManager.decodeServerConfig(guid) ?: return
        val subscriptionId = profile.subscriptionId
        val delay = MmkvManager.decodeServerAffiliationInfo(guid)?.testDelayMillis ?: 0L

        fun presentDialog(measuredDelay: Long) {
            val pingLine = when {
                measuredDelay > 0L -> getString(R.string.sumrax_server_detail_ping, measuredDelay)
                measuredDelay < 0L -> getString(R.string.sumrax_server_detail_ping_fail)
                else -> getString(R.string.sumrax_server_detail_ping_unknown)
            }
            val protocol = SumrakServerProtocol.format(profile)
            val days = ProfileRemarkParser.resolveLiveRemainingDays(
                profile.remarks,
                subscriptionId,
                guid,
            )
            val message = buildString {
                appendLine(pingLine)
                if (protocol.isNotBlank()) {
                    appendLine(getString(R.string.sumrax_server_detail_protocol, protocol))
                }
                days?.let {
                    appendLine(
                        getString(
                            R.string.sumrax_server_detail_days,
                            ProfileRemarkParser.formatRemainingDays(this@MainActivity, it),
                        ),
                    )
                }
                val host = profile.server?.trim()
                if (!host.isNullOrBlank()) {
                    appendLine(getString(R.string.sumrax_server_detail_host, host))
                }
                val remark = profile.remarks?.trim().orEmpty()
                if (remark.isNotBlank()) {
                    appendLine(getString(R.string.sumrax_server_detail_remark, remark))
                }
            }.trimEnd()
            MaterialAlertDialogBuilder(this)
                .setTitle(ServerDisplayName.fromProfile(profile.remarks, profile.server))
                .setMessage(message)
                .setPositiveButton(R.string.sumrax_ping_retest) { _, _ ->
                    setTestState(getString(R.string.connection_test_testing))
                    mainViewModel.testSingleServerPing(guid) { result ->
                        refreshServerPickerBar()
                        refreshPickerList()
                        presentDialog(result)
                    }
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }

        if (delay == 0L) {
            setTestState(getString(R.string.connection_test_testing))
            mainViewModel.testSingleServerPing(guid) { result ->
                refreshServerPickerBar()
                refreshPickerList()
                presentDialog(result)
            }
        } else {
            presentDialog(delay)
        }
    }

    private fun showHomeGroupMenu(subscriptionId: String, @Suppress("UNUSED_PARAMETER") anchor: View) {
        val pinned = subscriptionId in loadPinnedSubscriptionIds()
        val showSubActions = subscriptionId != AppConfig.DEFAULT_SUBSCRIPTION_ID
        val sheet = HomeConfigGroupActionsBottomSheet.newInstance(
            subscriptionId = subscriptionId,
            pinned = pinned,
            showSubscriptionActions = showSubActions,
        )
        sheet.setListener(object : HomeConfigGroupActionsBottomSheet.Listener {
            override fun onGroupAction(
                subId: String,
                action: HomeConfigGroupActionsBottomSheet.Action,
            ) {
                when (action) {
                    HomeConfigGroupActionsBottomSheet.Action.SETTINGS ->
                        openHomeSubscriptionSettings(subId)
                    HomeConfigGroupActionsBottomSheet.Action.ROUTING ->
                        startActivity(Intent(this@MainActivity, RoutingSettingActivity::class.java))
                    HomeConfigGroupActionsBottomSheet.Action.UPDATE_SUBSCRIPTION ->
                        refreshSubscriptionGroup(subId)
                    HomeConfigGroupActionsBottomSheet.Action.PING ->
                        pingSubscriptionGroup(subId)
                    HomeConfigGroupActionsBottomSheet.Action.PIN ->
                        togglePinnedSubscription(subId)
                    HomeConfigGroupActionsBottomSheet.Action.DELETE ->
                        confirmDeleteHomeSubscription(subId)
                }
            }
        })
        sheet.show(supportFragmentManager, HomeConfigGroupActionsBottomSheet.TAG)
    }

    private fun openHomeSubscriptionSettings(subscriptionId: String) {
        startActivity(
            Intent(this, SubEditActivity::class.java).putExtra("subId", subscriptionId)
        )
    }

    private fun loadPinnedSubscriptionIds(): Set<String> =
        SumrakHomeListBuilder.loadPinnedSubscriptionIds().toSet()

    private fun savePinnedSubscriptionIds(ids: List<String>) {
        MmkvManager.encodeSettings(AppConfig.PREF_HOME_PINNED_SUBS, ids.joinToString(","))
    }

    private fun togglePinnedSubscription(subscriptionId: String) {
        val pinned = SumrakHomeListBuilder.loadPinnedSubscriptionIds().toMutableList()
        if (subscriptionId in pinned) {
            pinned.remove(subscriptionId)
        } else {
            pinned.add(0, subscriptionId)
        }
        savePinnedSubscriptionIds(pinned)
        refreshPickerList()
    }

    private fun confirmDeleteHomeSubscription(subscriptionId: String) {
        if (subscriptionId == AppConfig.DEFAULT_SUBSCRIPTION_ID) return
        val runDelete = {
            lifecycleScope.launch(Dispatchers.IO) {
                SettingsManager.removeSubscriptionWithDefault(subscriptionId)
                expandedSubscriptionIds.remove(subscriptionId)
                saveExpandedSubscriptions()
                withContext(Dispatchers.Main) {
                    mainViewModel.reloadServerList()
                    refreshPickerList()
                }
            }
        }
        if (MmkvManager.decodeSettingsBool(AppConfig.PREF_CONFIRM_REMOVE)) {
            AlertDialog.Builder(this)
                .setMessage(R.string.del_config_comfirm)
                .setPositiveButton(android.R.string.ok) { _, _ -> runDelete() }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        } else {
            runDelete()
        }
    }

    private fun openHomeServerEditor(guid: String, subscriptionId: String) {
        val profile = MmkvManager.decodeServerConfig(guid) ?: return
        val intent = Intent(this, ServerActivity::class.java)
            .putExtra("guid", guid)
            .putExtra("subscriptionId", subscriptionId)
            .putExtra("isRunning", mainViewModel.isRunning.value == true)
            .putExtra("createConfigType", profile.configType.value)
        startActivity(intent)
    }

    fun selectServerFromPicker(guid: String) {
        val selected = MmkvManager.getSelectServer()
        ServerListsManager.recordRecent(guid)
        if (guid != selected) {
            MmkvManager.setSelectServer(guid)
            if (mainViewModel.isRunning.value == true) {
                restartV2Ray()
            }
        }
        refreshDaysRemaining()
        refreshServerPickerBar()
        refreshPickerList()
    }

    fun showHomeScreen() {
        showingServerScreen = false
        binding.layoutServerScreen.isVisible = false
        homePanel.root.isVisible = true
        setHomeAppBarVisible(false)
        binding.drawerLayout.setDrawerLockMode(DrawerLayout.LOCK_MODE_LOCKED_CLOSED)
        title = getString(R.string.title_server)
        syncHomeLayout()
    }

    fun showServerScreen() {
        showingServerScreen = true
        homePanel.root.isVisible = false
        binding.layoutServerScreen.isVisible = true
        setHomeAppBarVisible(true)
        binding.drawerLayout.setDrawerLockMode(DrawerLayout.LOCK_MODE_UNLOCKED)
        title = getString(R.string.jumpjump_servers_title)
    }

    private fun setHomeAppBarVisible(visible: Boolean) {
        (binding.toolbar.parent as? android.view.View)?.isVisible = visible
    }

    fun refreshServerPickerBar() {
        homeServerAdapter.notifyDataSetChanged()
        syncHomeLayout()
    }

    private fun extractLeadingEmoji(text: String): String? {
        if (text.isEmpty()) return null
        val first = text.codePointAt(0)
        if (first !in 0x1F300..0x1FAFF && first !in 0x2600..0x27BF && first !in 0x1F1E6..0x1F1FF) {
            return null
        }
        val end = text.offsetByCodePoints(0, 1)
        return text.substring(0, end)
    }

    private fun setupFabBackgrounds() {
        binding.fabPing.setBackgroundResource(R.drawable.bg_fab_glass_cyan)
        binding.fabUpdateSub.setBackgroundResource(R.drawable.bg_fab_glass_magenta)
        binding.fab.backgroundTintList = null
        binding.fab.setBackgroundResource(R.drawable.bg_fab_glass_connect)
    }

    private fun handleUpdateSubscription() {
        animateFabRotation(binding.fabUpdateSub)
        setTestState(getString(R.string.title_updating_subscription))

        lifecycleScope.launch(Dispatchers.IO) {
            val result = mainViewModel.updateConfigViaSubAll()
            delay(300L)
            withContext(Dispatchers.Main) {
                val message = when {
                    result.successCount + result.failureCount + result.skipCount == 0 ->
                        getString(R.string.title_update_subscription_no_subscription)
                    result.configCount > 0 ->
                        getString(R.string.result_subscription_updated, result.configCount)
                    else -> getString(R.string.title_update_subscription_result,
                        result.configCount, result.successCount, result.failureCount, result.skipCount)
                }
                setTestState(message)
                if (result.configCount > 0) {
                    mainViewModel.reloadServerList()
                    refreshGroupTabTitles()
                }
            }
        }
    }

    private fun handlePingProfiles(showAnimation: Boolean = true) {
        if (showAnimation) {
            animateFabPulse(binding.fabPing)
        }
        mainViewModel.testAllPingWithSort(
            onStatus = { setTestState(it) },
            onComplete = { message ->
                if (message != MainViewModel.PING_CANCELLED) {
                    setTestState(message)
                }
            }
        )
    }

    private fun animateFabRotation(fab: com.google.android.material.floatingactionbutton.FloatingActionButton) {
        ObjectAnimator.ofFloat(fab, "rotation", 0f, 360f).apply {
            duration = 800
            interpolator = LinearInterpolator()
            start()
        }
    }

    private fun animateFabPulse(fab: com.google.android.material.floatingactionbutton.FloatingActionButton) {
        ObjectAnimator.ofFloat(fab, "alpha", 0.92f, 0.4f, 0.92f).apply {
            duration = 600
            repeatCount = 2
            start()
        }
        ObjectAnimator.ofFloat(fab, "scaleX", 1f, 1.15f, 1f).apply {
            duration = 600
            repeatCount = 2
            start()
        }
        ObjectAnimator.ofFloat(fab, "scaleY", 1f, 1.15f, 1f).apply {
            duration = 600
            repeatCount = 2
            start()
        }
    }

    private fun setupNavigationDrawer() {
        val toggle = ActionBarDrawerToggle(
            this,
            binding.drawerLayout,
            binding.toolbar,
            R.string.navigation_drawer_open,
            R.string.navigation_drawer_close
        )
        binding.drawerLayout.addDrawerListener(toggle)
        toggle.syncState()
        setupSumraxNav()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    binding.drawerLayout.isDrawerOpen(GravityCompat.START) -> {
                        binding.drawerLayout.closeDrawer(GravityCompat.START)
                    }
                    showingServerScreen -> showHomeScreen()
                    else -> {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                        isEnabled = true
                    }
                }
            }
        })
    }

    private fun setupSumraxNav() {
        val sidebar = binding.navSidebarInclude

        fun bindNavItem(includeBinding: ItemNavSumraxBinding, icon: String, label: String, selected: Boolean = false) {
            includeBinding.tvNavIcon.text = icon
            includeBinding.tvNavLabel.text = label
            includeBinding.navItemRoot.isSelected = selected
            if (selected) {
                includeBinding.tvNavLabel.setTextColor(ContextCompat.getColor(this, R.color.sumrax_success))
            }
        }

        bindNavItem(sidebar.navItemHome, "▣", getString(R.string.sumrax_nav_home), selected = true)
        bindNavItem(sidebar.navItemProtection, "⬡", getString(R.string.sumrax_nav_protection))
        bindNavItem(sidebar.navItemAi, "◎", getString(R.string.sumrax_nav_ai_label))
        bindNavItem(sidebar.navItemSettings, "⚙", getString(R.string.sumrax_nav_settings))

        sidebar.navItemHome.navItemRoot.setOnClickListener {
            binding.drawerLayout.closeDrawer(GravityCompat.START)
            showHomeScreen()
        }
        sidebar.navItemProtection.navItemRoot.setOnClickListener {
            binding.drawerLayout.closeDrawer(GravityCompat.START)
            requestActivityLauncher.launch(Intent(this, PerAppProxyActivity::class.java))
        }
        sidebar.navItemAi.navItemRoot.setOnClickListener {
            binding.drawerLayout.closeDrawer(GravityCompat.START)
            toast(getString(R.string.sumrax_nav_ai_coming_soon))
        }
        sidebar.navItemSettings.navItemRoot.setOnClickListener {
            binding.drawerLayout.closeDrawer(GravityCompat.START)
            requestActivityLauncher.launch(Intent(this, SettingsActivity::class.java))
        }

        navTrafficBinding = sidebar.navTrafficFooterInclude
        sidebar.navFooterInclude.tvNavVersion.text = "v${BuildConfig.VERSION_NAME}"

        updateNavModeBadge()

        updateTrafficFooterUi(0.0, 0.0, 0.0, 0.0, MonthlyTrafficTracker.loadCurrentTotals())
    }

    private fun setupViewModel() {
        mainViewModel.updateTestResultAction.observe(this) { setTestState(it) }
        mainViewModel.updateListAction.observe(this) {
            refreshDaysRemaining()
            refreshServerPickerBar()
            refreshPickerList()
        }
        mainViewModel.connectionStartFailure.observe(this) { message ->
            if (message.isNullOrBlank()) return@observe
            connectionOrchestrator.markConnectFinished()
            connectionErrorMessage = message
            connectionUiState = ConnectionUiState.ERROR
            applyConnectionUi()
            mainViewModel.connectionStartFailure.value = null
        }
        mainViewModel.isRunning.observe(this) { isRunning ->
            if (isRunning) {
                connectionOrchestrator.markConnectFinished()
                userWantsVpnConnected = true
                connectionUiState = ConnectionUiState.CONNECTED
                connectionErrorMessage = null
            } else when (connectionUiState) {
                ConnectionUiState.CONNECTED -> {
                    userWantsVpnConnected = false
                    connectionUiState = ConnectionUiState.DISCONNECTED
                }
                ConnectionUiState.CONNECTING -> {
                    if (connectionErrorMessage.isNullOrBlank() && !userWantsVpnConnected) {
                        connectionUiState = ConnectionUiState.DISCONNECTED
                    }
                }
                else -> Unit
            }
            applyConnectionUi()
            refreshDaysRemaining()
            refreshServerPickerBar()
            if (isRunning) {
                startSpeedometerUpdates()
                lifecycleScope.launch {
                    delay(2000)
                    if (mainViewModel.isRunning.value == true) {
                        setTestState(getString(R.string.connection_test_testing))
                        mainViewModel.testCurrentServerRealPing()
                    }
                }
            } else {
                stopSpeedometerUpdates()
            }
        }
        mainViewModel.startListenBroadcast()
        mainViewModel.initAssets(assets)
    }

    fun refreshDaysRemaining() {
        val selectedGuid = MmkvManager.getSelectServer()
        val selectedProfile = selectedGuid?.let { MmkvManager.decodeServerConfig(it) }
        val selectedRemarks = selectedProfile?.remarks
        val runningRemarks = CoreServiceManager.getRunningServerName().takeIf { it.isNotBlank() }
        val fallback = findFirstProfileWithDays()

        val subscriptionId = selectedProfile?.subscriptionId?.takeIf { it.isNotBlank() }
            ?: fallback?.let { MmkvManager.decodeServerConfig(it.first)?.subscriptionId }?.takeIf { it.isNotBlank() }
            ?: MmkvManager.decodeSubscriptions()
                .firstOrNull { it.subscription.enabled && it.subscription.url.isNotBlank() }
                ?.guid
            ?: MmkvManager.decodeSubscriptions().firstOrNull { it.subscription.enabled }?.guid

        // Prefer provider expire from the subscription (Happ-style); fall back to profile remarks.
        val daysFromSub = subscriptionId?.let { ProfileDaysCountdown.resolveForSubscription(it) }
        val remarks = if (daysFromSub != null) {
            null
        } else {
            ProfileRemarkParser.resolveRemarksWithDays(
                selectedRemarks,
                runningRemarks,
                fallback?.second
            )
        }
        val guid = when {
            daysFromSub != null -> selectedGuid
            selectedRemarks != null && ProfileRemarkParser.parseRemainingDays(selectedRemarks) != null -> selectedGuid
            fallback != null && remarks == fallback.second -> fallback.first
            else -> selectedGuid
        }

        val days = daysFromSub ?: remarks?.let {
            ProfileRemarkParser.resolveLiveRemainingDays(it, subscriptionId, guid)
        }
        homePanel.watchDaysRemaining.setRemainingDays(days)
        binding.layoutDaysRemaining.isVisible = false
        if (days != null) {
            binding.tvDaysRemaining.text = ProfileRemarkParser.formatRemainingDays(this, days)
        }
        applySubscriptionRenewalUi(days, subscriptionId)
        watchDaysGuid = guid
        watchDaysSubId = subscriptionId
        watchDaysRemarks = remarks ?: selectedRemarks
        updateSmartPickedLabel()
        refreshHomeSubscriptionCard()
    }

    private fun refreshHomeSubscriptionCard() {
        val card = homePanel.root.findViewById<View>(R.id.card_subscription_summary) ?: return
        val titleView = homePanel.root.findViewById<android.widget.TextView>(R.id.tv_sub_card_title)
        val subtitleView = homePanel.root.findViewById<android.widget.TextView>(R.id.tv_sub_card_subtitle)
        if (!hasAnyHomeServers()) {
            card.isVisible = false
            return
        }
        val subs = MmkvManager.decodeSubscriptions().filter { it.subscription.enabled }
        val primary = subs.firstOrNull { it.subscription.url.isNotBlank() } ?: subs.firstOrNull()
        if (primary == null) {
            card.isVisible = false
            return
        }
        card.isVisible = true
        val displayTitle = SubscriptionDisplayNames.title(
            this,
            primary.guid,
            primary.subscription.remarks,
        ).ifBlank { getString(R.string.sumrax_home_my_subscription) }
        titleView.text = displayTitle
        val daysLine = ProfileDaysCountdown.groupDaysLabel(this, primary.guid)
        subtitleView.text = when {
            !daysLine.isNullOrBlank() -> daysLine
            primary.subscription.lastUpdated > 0 ->
                getString(
                    R.string.sumrax_group_last_updated,
                    Utils.formatTimestamp(primary.subscription.lastUpdated, "dd.MM.yyyy HH:mm"),
                )
            else -> getString(R.string.jumpjump_servers_title)
        }
    }

    private fun expandPrimarySubscriptionOnHome() {
        if (!hasAnyHomeServers()) {
            addSubscriptionLauncher.launch(Intent(this, SumrakAddSubscriptionActivity::class.java))
            return
        }
        val subs = MmkvManager.decodeSubscriptions().filter { it.subscription.enabled }
        val primary = subs.firstOrNull { it.subscription.url.isNotBlank() } ?: subs.firstOrNull()
        if (primary != null) {
            expandedSubscriptionIds.add(primary.guid)
            saveExpandedSubscriptions()
        }
        setBottomTab(BottomTab.SERVERS)
        homePanel.rvConfigGroups.post {
            homePanel.rvConfigGroups.smoothScrollToPosition(0)
        }
    }

    private fun setupBottomNavigation() {
        val navRoot = homePanel.root.findViewById<View>(R.id.sumrax_bottom_nav) ?: return
        navRoot.findViewById<View>(R.id.nav_item_home)?.setOnClickListener { setBottomTab(BottomTab.HOME) }
        navRoot.findViewById<View>(R.id.nav_item_servers)?.setOnClickListener { setBottomTab(BottomTab.SERVERS) }
        navRoot.findViewById<View>(R.id.nav_item_settings)?.setOnClickListener {
            requestActivityLauncher.launch(Intent(this, SettingsActivity::class.java))
        }
        homePanel.root.findViewById<View>(R.id.btn_servers_refresh)?.setOnClickListener {
            handleUpdateSubscription()
        }
        homePanel.root.findViewById<android.widget.EditText>(R.id.et_servers_search)?.let { search ->
            search.addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    serversSearchQuery = s?.toString().orEmpty()
                    refreshPickerList()
                }
                override fun afterTextChanged(s: android.text.Editable?) = Unit
            })
        }
    }

    private fun setBottomTab(tab: BottomTab) {
        if (tab == BottomTab.SETTINGS) return
        bottomTab = tab
        applyBottomTabUi()
    }

    private fun applyBottomTabUi() {
        val home = bottomTab == BottomTab.HOME
        val servers = bottomTab == BottomTab.SERVERS
        val accent = ContextCompat.getColor(this, R.color.sumrax_accent)
        val muted = ContextCompat.getColor(this, R.color.sumrax_ui_home_muted)
        val navRoot = homePanel.root.findViewById<View>(R.id.sumrax_bottom_nav)
        navRoot?.findViewById<android.widget.TextView>(R.id.nav_label_home)?.setTextColor(
            if (home) accent else muted
        )
        navRoot?.findViewById<android.widget.TextView>(R.id.nav_label_servers)?.setTextColor(
            if (servers) accent else muted
        )
        navRoot?.findViewById<android.widget.TextView>(R.id.nav_label_settings)?.setTextColor(muted)
        navRoot?.findViewById<android.widget.ImageView>(R.id.nav_icon_home)?.let {
            ImageViewCompat.setImageTintList(it, android.content.res.ColorStateList.valueOf(if (home) accent else muted))
        }
        navRoot?.findViewById<android.widget.ImageView>(R.id.nav_icon_servers)?.let {
            ImageViewCompat.setImageTintList(it, android.content.res.ColorStateList.valueOf(if (servers) accent else muted))
        }
        navRoot?.findViewById<android.widget.ImageView>(R.id.nav_icon_settings)?.let {
            ImageViewCompat.setImageTintList(it, android.content.res.ColorStateList.valueOf(muted))
        }
        navRoot?.findViewById<View>(R.id.nav_indicator_home)?.isVisible = home
        navRoot?.findViewById<View>(R.id.nav_indicator_servers)?.isVisible = servers
        navRoot?.findViewById<View>(R.id.nav_indicator_settings)?.isVisible = false

        with(homePanel) {
            toolbar.isVisible = home
            toolbarMainTitle.isVisible = home
            connectionModeContainer.isVisible = home
            btnPower.isVisible = home
            layoutConnectionStatus.isVisible = home
            homePanel.root.findViewById<View>(R.id.card_subscription_summary)?.isVisible =
                home && hasAnyHomeServers()
            homeAuthorFooter.root.isVisible = home
            if (home) {
                refreshDaysRemaining()
        } else {
                watchDaysRemaining.isVisible = false
                tvSmartPickedServer.isVisible = false
                tvHomeSpeedCompact.isVisible = false
            }
        }

        val marginPx = resources.getDimensionPixelSize(R.dimen.padding_spacing_dp8)
        val set = ConstraintSet()
        set.clone(homePanel.layoutMain)
        if (home) {
            set.connect(R.id.rl_config_groups, ConstraintSet.TOP, R.id.barrier_below_power, ConstraintSet.BOTTOM, marginPx)
        } else {
            set.connect(R.id.rl_config_groups, ConstraintSet.TOP, R.id.panel_servers_top, ConstraintSet.BOTTOM, marginPx)
        }
        set.applyTo(homePanel.layoutMain)
        syncHomeLayout()
        refreshPickerList()
    }

    private fun updateSmartPickedLabel() {
        val smart = SettingsManager.isSmartConnectionMode()
        if (!smart) {
            homePanel.tvSmartPickedServer.isVisible = false
            return
        }
        val name = resolveSelectedServerDisplayName()
        if (name == getString(R.string.sumrax_no_server_selected)) {
            homePanel.tvSmartPickedServer.isVisible = false
            return
        }
        homePanel.tvSmartPickedServer.text = getString(R.string.sumrax_smart_picked_server, name)
        homePanel.tvSmartPickedServer.isVisible = true
    }

    private fun showSubscriptionExpiryDialog() {
        val days = watchDaysSubId?.let { ProfileDaysCountdown.resolveForSubscription(it) }
            ?: watchDaysRemarks?.let {
                ProfileDaysCountdown.resolve(it, watchDaysSubId, watchDaysGuid)
            }
            ?: return
        val expiry = ProfileDaysCountdown.estimateExpiryDateForSubscription(watchDaysSubId)
            ?: ProfileDaysCountdown.estimateExpiryDate(watchDaysRemarks, watchDaysSubId, watchDaysGuid)
        val message = buildString {
            append(ProfileDaysCountdown.formatDaysLabel(this@MainActivity, days))
            expiry?.let {
                append("\n")
                append(
                    getString(
                        R.string.sumrax_subscription_expires_on,
                        ProfileDaysCountdown.formatExpiryDate(it),
                    ),
                )
            }
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.sumrax_subscription_expires_title)
            .setMessage(message)
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun showConnectionDetailsDialog() {
        val server = resolveSelectedServerDisplayName()
        val message = buildString {
            appendLine(server)
            lastHandshakeDelayMs?.takeIf { it > 0L }?.let {
                appendLine(getString(R.string.sumrax_connection_details_handshake, it))
            }
            lastHandshakeIp?.takeIf { it.isNotBlank() }?.let {
                appendLine(getString(R.string.sumrax_connection_details_ip, it))
            }
            val startMs = MmkvManager.decodeSettingsLong(AppConfig.PREF_VPN_SESSION_START_MS, 0L)
            if (startMs > 0L) {
                appendLine(getString(R.string.sumrax_session_duration_format, formatVpnSessionDuration(startMs)))
            }
        }.trimEnd()
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.sumrax_connection_details_title)
            .setMessage(message.ifBlank { server })
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun captureHandshakeFromTestResult(content: String?) {
        if (content.isNullOrBlank()) return
        val lines = content.lines().filter { it.isNotBlank() }
        val first = lines.firstOrNull().orEmpty()
        val msRegex = Regex("(\\d+)\\s*мс|(\\d+)\\s*ms", RegexOption.IGNORE_CASE)
        msRegex.find(first)?.let { match ->
            val ms = match.groupValues.drop(1).firstOrNull { it.isNotBlank() }?.toLongOrNull()
            if (ms != null) lastHandshakeDelayMs = ms
        }
        val ipLine = lines.getOrNull(1)?.trim().orEmpty()
        if (ipLine.matches(Regex("""\\d{1,3}(\\.\\d{1,3}){3}"""))) {
            lastHandshakeIp = ipLine
        } else if (ipLine.isNotBlank() && !ipLine.contains("мс", true) && !ipLine.contains("ms", true)) {
            lastHandshakeIp = ipLine
        }
    }

    private fun applySubscriptionRenewalUi(days: Int?, subscriptionId: String?) {
        pendingRenewSubscriptionId = subscriptionId?.takeIf { it.isNotBlank() }
        val toggleRenewal = SubscriptionRenewalReminder.resolveExpiredToggle(this, days)

        if (toggleRenewal != null) {
            homePanel.tvSubscriptionRenewToggle.text = toggleRenewal.message
            homePanel.tvSubscriptionRenewToggle.isVisible = true
            homePanel.connectionModeSwitch.isVisible = false
            if (days == 0 && SubscriptionRenewalReminder.shouldHourlyExpiredPulse(subscriptionId)) {
                SubscriptionRenewalReminder.markHourlyExpiredPulse(subscriptionId)
                pulseSubscriptionRenewToggle()
            }
            if (days == 0) {
                ensureSubscriptionRenewHourlyLoop()
            } else {
                stopSubscriptionRenewHourlyLoop()
            }
        } else {
            homePanel.tvSubscriptionRenewToggle.isVisible = false
            homePanel.connectionModeSwitch.isVisible = true
            stopSubscriptionRenewHourlyLoop()
        }

        if (days != null && SubscriptionRenewalReminder.shouldShowDailyLowDaysReminder(days, subscriptionId)) {
            SubscriptionRenewalReminder.markDailyLowDaysReminderShown(subscriptionId)
            toast(SubscriptionRenewalReminder.dailyReminderMessage(this, days))
        }
    }

    private fun pulseSubscriptionRenewToggle() {
        homePanel.tvSubscriptionRenewToggle.alpha = 0.4f
        homePanel.tvSubscriptionRenewToggle.animate().alpha(1f).setDuration(400).start()
    }

    private fun ensureSubscriptionRenewHourlyLoop() {
        if (subscriptionRenewHourlyJob?.isActive == true) return
        subscriptionRenewHourlyJob = lifecycleScope.launch {
            while (isActive) {
                delay(AppConfig.SUBSCRIPTION_RENEW_HOURLY_INTERVAL_MS)
                refreshDaysRemaining()
            }
        }
    }

    private fun stopSubscriptionRenewHourlyLoop() {
        subscriptionRenewHourlyJob?.cancel()
        subscriptionRenewHourlyJob = null
    }

    private fun findFirstProfileWithDays(): Pair<String, String>? {
        val serverList = if (mainViewModel.subscriptionId.isEmpty()) {
            MmkvManager.decodeAllServerList()
        } else {
            MmkvManager.decodeServerList(mainViewModel.subscriptionId)
        }
        return serverList.firstNotNullOfOrNull { guid ->
            val remarks = MmkvManager.decodeServerConfig(guid)?.remarks
            if (remarks != null && ProfileRemarkParser.parseRemainingDays(remarks) != null) {
                guid to remarks
            } else {
                null
            }
        }
    }

    private fun startSpeedometerUpdates() {
        speedometerJob?.cancel()
        lastQueryTime = System.currentTimeMillis()
        speedometerJob = lifecycleScope.launch(Dispatchers.IO) {
            while (isActive) {
                updateSpeedometer()
                delay(2000)
            }
        }
    }

    private fun stopSpeedometerUpdates() {
        speedometerJob?.cancel()
        speedometerJob = null
        sessionProxyDownBytes = 0L
        sessionProxyUpBytes = 0L
        sessionDirectDownBytes = 0L
        sessionDirectUpBytes = 0L
        runOnUiThread {
            homePanel.layoutHomeTraffic.isVisible = false
            homePanel.tvHomeConnectionTest.isVisible = false
            homePanel.tvHomeConnectionIp.isVisible = false
            homePanel.tvHomeSpeedCompact.isVisible = false
            updateTrafficFooterUi(0.0, 0.0, 0.0, 0.0, MonthlyTrafficTracker.loadCurrentTotals())
        }
    }

    private fun formatTrafficSpeedLine(tag: String, upBps: Double, downBps: Double): String {
        return "$tag • ${upBps.toLong().toSpeedString()}↑  ${downBps.toLong().toSpeedString()}↓"
    }

    private fun formatCompactProxySpeed(proxyUpBps: Double, proxyDownBps: Double): String {
        return getString(
            R.string.sumrax_home_speed_compact,
            proxyUpBps.toLong().toSpeedString(),
            proxyDownBps.toLong().toSpeedString(),
        )
    }

    private fun updateHomeSpeedCompact(proxyUpBps: Double, proxyDownBps: Double) {
        val running = mainViewModel.isRunning.value == true
        if (!running || (proxyUpBps < 1.0 && proxyDownBps < 1.0)) {
            homePanel.tvHomeSpeedCompact.isVisible = false
            return
        }
        homePanel.tvHomeSpeedCompact.text = formatCompactProxySpeed(proxyUpBps, proxyDownBps)
        homePanel.tvHomeSpeedCompact.isVisible = true
    }

    private fun updateTrafficFooterUi(
        proxyUpBps: Double,
        proxyDownBps: Double,
        directUpBps: Double,
        directDownBps: Double,
        monthlyTotals: MonthlyTrafficTracker.TrafficTotals = MonthlyTrafficTracker.loadCurrentTotals()
    ) {
        navTrafficBinding?.apply {
            tvProxyTraffic.text = formatTrafficSpeedLine(AppConfig.TAG_PROXY, proxyUpBps, proxyDownBps)
            tvDirectTraffic.text = formatTrafficSpeedLine(AppConfig.TAG_DIRECT, directUpBps, directDownBps)
            tvProxyTotal.text = getString(
                R.string.drawer_traffic_session_total,
                sessionProxyUpBytes.toTrafficString(),
                sessionProxyDownBytes.toTrafficString()
            )
            tvDirectTotal.text = getString(
                R.string.drawer_traffic_session_total,
                sessionDirectUpBytes.toTrafficString(),
                sessionDirectDownBytes.toTrafficString()
            )
            tvMonthlyTraffic.text = MonthlyTrafficTracker.formatMonthlyLine(this@MainActivity, monthlyTotals)
        }
    }

    private suspend fun updateSpeedometer() {
        if (mainViewModel.isRunning.value != true) return

        val queryTime = System.currentTimeMillis()
        val sinceLastQuery = (queryTime - lastQueryTime).coerceAtLeast(1000L)
        val sinceSeconds = sinceLastQuery / 1000.0

        val traffic = TrafficStatsHelper.aggregate(CoreServiceManager.queryAllOutboundTrafficStats())

        sessionProxyDownBytes += traffic.proxyDownlink
        sessionProxyUpBytes += traffic.proxyUplink
        sessionDirectDownBytes += traffic.directDownlink
        sessionDirectUpBytes += traffic.directUplink
        lastQueryTime = queryTime
        val monthlyTotals = MonthlyTrafficTracker.recordDelta(
            traffic.proxyUplink,
            traffic.proxyDownlink,
            traffic.directUplink,
            traffic.directDownlink,
            applicationContext
        )

        withContext(Dispatchers.Main) {
            val proxyUpBps = traffic.proxyUplink / sinceSeconds
            val proxyDownBps = traffic.proxyDownlink / sinceSeconds
            updateHomeSpeedCompact(proxyUpBps, proxyDownBps)
            updateTrafficFooterUi(
                proxyUpBps,
                proxyDownBps,
                traffic.directUplink / sinceSeconds,
                traffic.directDownlink / sinceSeconds,
                monthlyTotals
            )
        }
    }

    private fun setupGroupTab() {
        val groups = mainViewModel.getSubscriptions(this)
        groupPagerAdapter.update(groups)

        tabMediator?.detach()
        tabMediator = TabLayoutMediator(binding.tabGroup, binding.viewPager) { tab, position ->
            groupPagerAdapter.groups.getOrNull(position)?.let {
                tab.text = it.remarks
                tab.tag = it.id
            }
        }.also { it.attach() }

        val targetIndex = groups.indexOfFirst { it.id == mainViewModel.subscriptionId }.takeIf { it >= 0 } ?: (groups.size - 1)
        binding.viewPager.setCurrentItem(targetIndex, false)

        binding.tabGroup.isVisible = groups.size > 1
        refreshGroupTabTitles(true)
    }

    fun refreshGroupTabTitles(refreshAll: Boolean = false) {
        val groupsToRefresh = if (refreshAll || mainViewModel.subscriptionId.isEmpty()) {
            groupPagerAdapter.groups
        } else {
            groupPagerAdapter.groups.filter { it.id == mainViewModel.subscriptionId }
        }

        groupsToRefresh.forEach { group ->
            if (group.id.isEmpty()) {
                return@forEach
            }
            val tabIndex = groupPagerAdapter.groups.indexOfFirst { it.id == group.id }
            if (tabIndex >= 0) {
                val count = MmkvManager.decodeServerList(group.id).size
                binding.tabGroup.getTabAt(tabIndex)?.text = "${group.remarks} ($count)"
            }
        }
    }

    internal fun handleFabAction() {
        if (mainViewModel.isRunning.value == true ||
            isSmartScanning ||
            connectionUiState == ConnectionUiState.CONNECTING
        ) {
            userWantsVpnConnected = false
            cancelAllConnectionWork()
            connectionUiState = ConnectionUiState.DISCONNECTED
            connectionErrorMessage = null
            applyConnectionUi()
            return
        }

        if (!hasActiveNetwork()) {
            connectionErrorMessage = getString(R.string.sumrax_connection_failed)
            connectionUiState = ConnectionUiState.ERROR
            applyConnectionUi()
            return
        }

        userWantsVpnConnected = true
        connectionErrorMessage = null
        if (SettingsManager.isSmartConnectionMode()) {
            when (SettingsManager.getAutoConnectType(mainViewModel.subscriptionId)) {
                AppConfig.AUTO_CONNECT_LAST_USED -> beginServiceConnect()
                AppConfig.AUTO_CONNECT_RANDOM -> {
                    val picked = ProfileAutoSelector.applyRandomSelection(mainViewModel.subscriptionId)
                    if (picked == null) {
                        userWantsVpnConnected = false
                        connectionErrorMessage = getString(R.string.sumrax_smart_no_servers)
                        connectionUiState = ConnectionUiState.ERROR
                        applyConnectionUi()
                        toastError(R.string.sumrax_smart_no_servers)
                    } else {
                        refreshServerPickerBar()
                        beginServiceConnect()
                    }
                }
                else -> startSmartConnect()
            }
        } else {
            beginServiceConnect()
        }
    }

    private fun cancelAllConnectionWork() {
        smartConnectGeneration++
        connectionOrchestrator.cancelAll()
        smartConnectWaitJob?.cancel()
        smartConnectWaitJob = null
        isSmartScanning = false
        mainViewModel.cancelAllPingTests()
        if (mainViewModel.isRunning.value == true) {
        CoreServiceManager.stopVService(this)
        }
    }

    private fun cancelSmartOrConnecting() {
        userWantsVpnConnected = false
        cancelAllConnectionWork()
        connectionUiState = ConnectionUiState.DISCONNECTED
        connectionErrorMessage = null
        applyConnectionUi()
    }

    private fun startSmartConnect() {
        if (mainViewModel.serversCache.isEmpty()) {
            userWantsVpnConnected = false
            connectionErrorMessage = getString(R.string.sumrax_no_server_selected)
            connectionUiState = ConnectionUiState.ERROR
            applyConnectionUi()
            return
        }

        isSmartScanning = true
        connectionUiState = ConnectionUiState.CONNECTING
        applyConnectionUi()

        val generation = ++smartConnectGeneration
        mainViewModel.testAllPingWithSort(
            onStatus = { status ->
                if (generation != smartConnectGeneration) return@testAllPingWithSort
                setTestState(status)
            },
            onComplete = { message ->
                if (generation != smartConnectGeneration) return@testAllPingWithSort
                isSmartScanning = false

                if (message == MainViewModel.PING_CANCELLED || !userWantsVpnConnected) {
                    connectionUiState = ConnectionUiState.DISCONNECTED
                    applyConnectionUi()
                    return@testAllPingWithSort
                }

                if (!hasActiveNetwork()) {
                    userWantsVpnConnected = false
                    connectionErrorMessage = getString(R.string.sumrax_connection_failed)
                    connectionUiState = ConnectionUiState.ERROR
                    applyConnectionUi()
                    return@testAllPingWithSort
                }

                if (ProfileAutoSelector.rankedReachableProfiles(mainViewModel.subscriptionId).isEmpty()) {
                    userWantsVpnConnected = false
                    connectionErrorMessage = getString(R.string.sumrax_smart_no_servers)
                    connectionUiState = ConnectionUiState.ERROR
                    applyConnectionUi()
                    toastError(R.string.sumrax_smart_no_servers)
                    return@testAllPingWithSort
                }

                if (SettingsManager.isVpnMode()) {
                    val intent = VpnService.prepare(this)
                    if (intent != null) {
                        pendingVpnConnectAction = { runSmartConnectAttemptsAfterPing() }
                        requestVpnPermission.launch(intent)
                        return@testAllPingWithSort
                    }
                }
                runSmartConnectAttemptsAfterPing()
            },
        )
    }

    private fun runSmartConnectAttemptsAfterPing() {
        if (!userWantsVpnConnected) return
        connectionUiState = ConnectionUiState.CONNECTING
        applyConnectionUi()
        connectionOrchestrator.runSmartConnectAttempts(
            subscriptionId = mainViewModel.subscriptionId,
            tryServer = { candidate, _ ->
                attemptConnectToGuid(candidate.guid)
            },
            onProgress = { candidate, _ ->
                MmkvManager.setSelectServer(candidate.guid)
                refreshServerPickerBar()
                updateSmartPickedLabel()
            },
            onDone = { winner ->
                smartConnectWaitJob?.cancel()
                smartConnectWaitJob = null
                if (!userWantsVpnConnected) {
                    connectionUiState = ConnectionUiState.DISCONNECTED
                    applyConnectionUi()
                    return@runSmartConnectAttempts
                }
                if (winner != null) {
                    refreshServerPickerBar()
                    return@runSmartConnectAttempts
                }
                userWantsVpnConnected = false
                connectionErrorMessage = getString(R.string.sumrax_connection_failed)
                connectionUiState = ConnectionUiState.ERROR
                applyConnectionUi()
                toastError(R.string.sumrax_connection_failed)
            },
            onFatal = { reason ->
                smartConnectWaitJob?.cancel()
                smartConnectWaitJob = null
                when (reason) {
                    ConnectionOrchestrator.SmartAbortReason.CANCELLED -> {
                        connectionUiState = ConnectionUiState.DISCONNECTED
                    }
                    ConnectionOrchestrator.SmartAbortReason.TIMEOUT -> {
                        userWantsVpnConnected = false
                        connectionErrorMessage = getString(R.string.sumrax_connection_failed)
                        connectionUiState = ConnectionUiState.ERROR
                    }
                    ConnectionOrchestrator.SmartAbortReason.NO_NETWORK -> {
                        userWantsVpnConnected = false
                        connectionErrorMessage = getString(R.string.sumrax_connection_failed)
                        connectionUiState = ConnectionUiState.ERROR
                    }
                    ConnectionOrchestrator.SmartAbortReason.VPN_PERMISSION_DENIED -> {
                        userWantsVpnConnected = false
                        connectionErrorMessage = getString(R.string.toast_permission_denied)
                        connectionUiState = ConnectionUiState.ERROR
                    }
                }
                applyConnectionUi()
            },
        )
    }

    private suspend fun attemptConnectToGuid(guid: String): Boolean {
        if (!userWantsVpnConnected) return false
        val generation = connectionOrchestrator.currentGeneration()
        withContext(Dispatchers.Main) {
            MmkvManager.setSelectServer(guid)
            ProfileSettingsApplier.applyForCurrentSelection()
            connectionErrorMessage = null
            connectionUiState = ConnectionUiState.CONNECTING
            applyConnectionUi()
            connectionOrchestrator.markConnectStarted()
            startV2Ray()
        }
        val deadline = SystemClock.elapsedRealtime() + AppConfig.SMART_CONNECT_ATTEMPT_WAIT_MS
        while (generation == connectionOrchestrator.currentGeneration()) {
            if (!userWantsVpnConnected) {
                withContext(Dispatchers.Main) {
                    CoreServiceManager.stopVService(this@MainActivity)
                }
                connectionOrchestrator.markConnectFinished()
                return false
            }
            if (mainViewModel.isRunning.value == true) {
                connectionOrchestrator.markConnectFinished()
                return true
            }
            if (connectionUiState == ConnectionUiState.ERROR) {
                withContext(Dispatchers.Main) {
                    CoreServiceManager.stopVService(this@MainActivity)
                }
                connectionOrchestrator.markConnectFinished()
                return false
            }
            if (SystemClock.elapsedRealtime() > deadline) {
                withContext(Dispatchers.Main) {
                    CoreServiceManager.stopVService(this@MainActivity)
                }
                connectionOrchestrator.markConnectFinished()
                return false
            }
            delay(250)
        }
        return false
    }

    private fun beginServiceConnect() {
        if (!connectionOrchestrator.beginConnectIfIdle { doBeginServiceConnect() }) return
    }

    private fun doBeginServiceConnect() {
        connectionErrorMessage = null
        connectionUiState = ConnectionUiState.CONNECTING
        applyConnectionUi()
        ProfileSettingsApplier.applyForCurrentSelection()

        if (SettingsManager.isVpnMode()) {
            val intent = VpnService.prepare(this)
            if (intent == null) {
                startV2RayAfterPermission()
            } else {
                connectionOrchestrator.markConnectFinished()
                pendingVpnConnectAction = {
                    connectionOrchestrator.beginConnectIfIdle { doBeginServiceConnectVpnGranted() }
                }
                requestVpnPermission.launch(intent)
            }
        } else {
            startV2RayAfterPermission()
        }
    }

    private fun doBeginServiceConnectVpnGranted() {
        connectionErrorMessage = null
        connectionUiState = ConnectionUiState.CONNECTING
        applyConnectionUi()
        ProfileSettingsApplier.applyForCurrentSelection()
        startV2RayAfterPermission()
    }

    private fun startV2RayAfterPermission() {
        startV2Ray()
    }

    private fun handleLayoutTestClick() {
        if (mainViewModel.isRunning.value == true) {
            setTestState(getString(R.string.connection_test_testing))
            mainViewModel.testCurrentServerRealPing()
        } else {
            // service not running: keep existing no-op (could show a message if desired)
        }
    }

    private fun startV2Ray() {
        ProfileSettingsApplier.applyForCurrentSelection()
        if (MmkvManager.getSelectServer().isNullOrEmpty()) {
            connectionOrchestrator.markConnectFinished()
            userWantsVpnConnected = false
            connectionErrorMessage = getString(R.string.title_file_chooser)
            connectionUiState = ConnectionUiState.ERROR
            applyConnectionUi()
            return
        }
        CoreServiceManager.startVService(this)
    }

    fun restartV2Ray() {
        if (mainViewModel.isRunning.value == true) {
            CoreServiceManager.stopVService(this)
        }
        lifecycleScope.launch {
            delay(500)
            startV2Ray()
        }
    }

    private fun setTestState(content: String?) {
        binding.tvTestState.text = content
        if (content.isNullOrBlank()) {
            applyHomeFooterPingStatus(null, null)
            homePanel.tvHomeConnectionTest.isVisible = false
            homePanel.tvHomeConnectionIp.isVisible = false
            return
        }
        val lines = content.lines().filter { it.isNotBlank() }
        if (connectionUiState == ConnectionUiState.CONNECTED) {
            captureHandshakeFromTestResult(content)
        }
        // Show ping delay in the YayLym / Sumrak footer (also while connected).
        applyHomeFooterPingStatus(lines.firstOrNull(), lines.getOrNull(1))

        homePanel.layoutHomeTraffic.isVisible = false
        homePanel.tvHomeProxyTraffic.isVisible = false
        homePanel.tvHomeDirectTraffic.isVisible = false
        homePanel.tvHomeConnectionTest.isVisible = false
        homePanel.tvHomeConnectionIp.isVisible = false
    }

    private fun applyHomeFooterPingStatus(primary: String?, secondary: String?) {
        val mainLine = primary?.trim().orEmpty()
        val extraLine = secondary?.trim().orEmpty()
        if (mainLine.isEmpty()) {
            homeAuthorFooter.tvHomeFooterPing.isVisible = false
            homeAuthorFooter.tvHomeFooterPingExtra.isVisible = false
            homeAuthorFooter.tvHomeAuthorLabel.isVisible = true
            return
        }
        val inProgress = isPingProgressMessage(mainLine)
        homeAuthorFooter.tvHomeFooterPing.text = mainLine
        homeAuthorFooter.tvHomeFooterPing.isVisible = true
        homeAuthorFooter.tvHomeAuthorLabel.isVisible = !inProgress
        homeAuthorFooter.tvHomeFooterPingExtra.text = extraLine
        homeAuthorFooter.tvHomeFooterPingExtra.isVisible = extraLine.isNotEmpty()
    }

    private fun isPingProgressMessage(content: String): Boolean {
        if (content == getString(R.string.connection_test_testing)) return true
        val sample = getString(R.string.result_ping_testing, 1)
        val digitIdx = sample.indexOf('1')
        if (digitIdx < 0) return false
        val prefix = sample.substring(0, digitIdx)
        val suffix = sample.substring(digitIdx + 1)
        if (!content.startsWith(prefix) || !content.endsWith(suffix)) return false
        val middle = content.substring(prefix.length, content.length - suffix.length)
        return middle.isNotEmpty() && middle.all { it.isDigit() }
    }

    private fun updateStatusDot(isRunning: Boolean) {
        binding.viewStatusDot.setBackgroundResource(
            if (isRunning) R.drawable.bg_status_dot_connected else R.drawable.bg_status_dot_idle
        )
    }

    private fun syncConnectionUiFromService() {
        if (mainViewModel.isRunning.value != true) return
        if (connectionUiState == ConnectionUiState.CONNECTING) {
            return
        }
        connectionUiState = ConnectionUiState.CONNECTED
        connectionErrorMessage = null
        if (MmkvManager.decodeSettingsLong(AppConfig.PREF_VPN_SESSION_START_MS, 0L) == 0L) {
            MmkvManager.encodeSettings(AppConfig.PREF_VPN_SESSION_START_MS, System.currentTimeMillis())
        }
    }

    private fun formatVpnSessionDuration(sessionStartMs: Long): String {
        val elapsedSec = ((System.currentTimeMillis() - sessionStartMs).coerceAtLeast(0)) / 1000
        val hours = elapsedSec / 3600
        val minutes = (elapsedSec % 3600) / 60
        val seconds = elapsedSec % 60
        return if (hours > 0) {
            String.format("%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format("%02d:%02d", minutes, seconds)
        }
    }

    private fun resolveSelectedServerDisplayName(): String {
        val guid = MmkvManager.getSelectServer().orEmpty()
        val profile = guid.takeIf { it.isNotBlank() }?.let { MmkvManager.decodeServerConfig(it) }
        if (profile != null) {
            return ServerDisplayName.fromProfile(profile.remarks, profile.server)
        }
        val running = CoreServiceManager.getRunningServerName()
        if (running.isNotBlank()) return running
        return getString(R.string.sumrax_no_server_selected)
    }

    private fun updateConnectedStatusLabels() {
        val accent = ContextCompat.getColor(this, R.color.sumrax_accent)
        val connectedRes = if (SettingsManager.isVpnMode()) {
            R.string.sumrax_vpn_connected
        } else {
            R.string.sumrax_proxy_connected
        }
        homePanel.tvConnectionStatusPrimary.text = getString(connectedRes)
        homePanel.tvConnectionStatusPrimary.setTextColor(accent)
        val serverLine = resolveSelectedServerDisplayName()
        val startMs = MmkvManager.decodeSettingsLong(AppConfig.PREF_VPN_SESSION_START_MS, 0L)
        val duration = if (startMs > 0L) formatVpnSessionDuration(startMs) else "00:00"
        homePanel.tvConnectionStatusSecondary.text = getString(
            R.string.sumrax_connected_server_line,
            serverLine,
            duration,
        )
        homePanel.tvConnectionStatusSecondary.isVisible = true
        updateSmartPickedLabel()
    }

    private fun startConnectionStatusTicker() {
        if (connectionStatusTickerJob?.isActive == true) return
        connectionStatusTickerJob = lifecycleScope.launch {
            while (isActive) {
                if (connectionUiState == ConnectionUiState.CONNECTED) {
                    updateConnectedStatusLabels()
                }
                delay(1000L)
            }
        }
    }

    private fun stopConnectionStatusTicker() {
        connectionStatusTickerJob?.cancel()
        connectionStatusTickerJob = null
    }

    private fun applyConnectionUi() {
        syncConnectionUiFromService()
        val isRunning = connectionUiState == ConnectionUiState.CONNECTED

        homePanel.btnPower.contentDescription = getString(
            when (connectionUiState) {
                ConnectionUiState.CONNECTED -> R.string.sumrax_disconnect
                ConnectionUiState.CONNECTING -> android.R.string.cancel
                ConnectionUiState.DISCONNECTED, ConnectionUiState.ERROR -> R.string.jumpjump_btn_connect
            },
        )

        homePanel.btnPower.powerState = when (connectionUiState) {
            ConnectionUiState.CONNECTED -> SumrakPowerButtonView.PowerState.CONNECTED
            ConnectionUiState.CONNECTING -> SumrakPowerButtonView.PowerState.CONNECTING
            ConnectionUiState.ERROR -> SumrakPowerButtonView.PowerState.ERROR
            ConnectionUiState.DISCONNECTED -> SumrakPowerButtonView.PowerState.IDLE
        }

        when (connectionUiState) {
            ConnectionUiState.DISCONNECTED -> {
                homePanel.tvConnectionStatusPrimary.text = getString(R.string.jumpjump_btn_connect)
                homePanel.tvConnectionStatusPrimary.setTextColor(
                    ContextCompat.getColor(this, R.color.sumrax_ui_text_primary),
                )
                homePanel.tvConnectionStatusSecondary.isVisible = false
                homePanel.tvConnectionError.isVisible = false
                homePanel.tvConnectionRetry.isVisible = false
                stopConnectionStatusTicker()
            }
            ConnectionUiState.CONNECTING -> {
                homePanel.tvConnectionStatusPrimary.text = getString(R.string.sumrax_connecting)
                homePanel.tvConnectionStatusPrimary.setTextColor(
                    ContextCompat.getColor(this, R.color.sumrax_ui_text_primary),
                )
                homePanel.tvConnectionStatusSecondary.isVisible = false
                homePanel.tvConnectionError.isVisible = false
                homePanel.tvConnectionRetry.isVisible = false
            }
            ConnectionUiState.CONNECTED -> {
                updateConnectedStatusLabels()
                homePanel.tvConnectionError.isVisible = false
                homePanel.tvConnectionRetry.isVisible = false
                startConnectionStatusTicker()
            }
            ConnectionUiState.ERROR -> {
                homePanel.tvConnectionStatusPrimary.text = getString(R.string.jumpjump_btn_connect)
                homePanel.tvConnectionStatusPrimary.setTextColor(
                    ContextCompat.getColor(this, R.color.sumrax_ui_text_primary),
                )
                homePanel.tvConnectionStatusSecondary.isVisible = false
        val error = connectionErrorMessage
                homePanel.tvConnectionError.isVisible = !error.isNullOrBlank()
        homePanel.tvConnectionError.text = error.orEmpty()
                homePanel.tvConnectionRetry.isVisible = true
                stopConnectionStatusTicker()
            }
        }

        if (!isRunning) {
            homePanel.layoutHomeTraffic.isVisible = false
            homePanel.tvHomeConnectionTest.isVisible = false
            homePanel.tvHomeConnectionIp.isVisible = false
            homePanel.tvHomeSpeedCompact.isVisible = false
        }

        updateStatusDot(isRunning)
        syncVpnRedesignOverlay()
    }

    private var checkingCachedUpdate = false

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) SumraxGlassBackdrop.refreshAll()
        if (!hasFocus || checkingCachedUpdate || !SettingsManager.isAutoInstallAppUpdateEnabled()) return
        val version = MmkvManager.decodeSettingsString(AppConfig.PREF_LAST_APP_UPDATE_VERSION)
        if (version.isNullOrBlank()) return
        checkingCachedUpdate = true
        lifecycleScope.launch {
            try {
                val apk = withContext(Dispatchers.IO) {
                    AppUpdateRunner.cachedUpgrade(this@MainActivity, version)
                } ?: return@launch
                if (!hasWindowFocus() || isFinishing || isDestroyed) return@launch
                if (!AppUpdateRunner.claimLaunchPrompt(version)) return@launch
                startActivity(AppUpdateRunner.buildInstallIntent(this@MainActivity, apk))
            } catch (e: android.content.ActivityNotFoundException) {
                LogUtil.w(AppConfig.TAG, "APK installer unavailable: ${e.message}")
            } catch (e: SecurityException) {
                LogUtil.w(AppConfig.TAG, "APK installer unavailable: ${e.message}")
            } finally {
                checkingCachedUpdate = false
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshHomeHwid()
        homePanel.connectionModeSwitch.isSmartMode = SettingsManager.isSmartConnectionMode()
        refreshDaysRemaining()
        refreshPickerList()
        updateNavModeBadge()
        syncConnectionUiFromService()
        applyConnectionUi()
        applyBottomTabUi()
    }

    override fun onPause() {
        stopConnectionStatusTicker()
        stopSubscriptionRenewHourlyLoop()
        super.onPause()
    }

    private fun hasActiveNetwork(): Boolean {
        val network = connectivityManager.activeNetwork ?: return false
        val caps = connectivityManager.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.menu_main, menu)

        val searchItem = menu.findItem(R.id.search_view)
        if (searchItem != null) {
            val searchView = searchItem.actionView as SearchView
            searchView.setOnQueryTextListener(object : SearchView.OnQueryTextListener {
                override fun onQueryTextSubmit(query: String?): Boolean = false

                override fun onQueryTextChange(newText: String?): Boolean {
                    mainViewModel.filterConfig(newText.orEmpty())
                    return false
                }
            })

            searchView.setOnCloseListener {
                mainViewModel.filterConfig("")
                false
            }
        }
        return super.onCreateOptionsMenu(menu)
    }

    override fun onOptionsItemSelected(item: MenuItem) = when (item.itemId) {
        R.id.import_qrcode -> {
            importQRcode()
            true
        }

        R.id.import_clipboard -> {
            importClipboard()
            true
        }

        R.id.import_local -> {
            importConfigLocal()
            true
        }

        R.id.import_manually_policy_group -> {
            importManually(EConfigType.POLICYGROUP.value)
            true
        }

        R.id.import_manually_proxy_chain -> {
            importManually(EConfigType.PROXYCHAIN.value)
            true
        }

        R.id.import_manually_vmess -> {
            importManually(EConfigType.VMESS.value)
            true
        }

        R.id.import_manually_vless -> {
            importManually(EConfigType.VLESS.value)
            true
        }

        R.id.import_manually_ss -> {
            importManually(EConfigType.SHADOWSOCKS.value)
            true
        }

        R.id.import_manually_socks -> {
            importManually(EConfigType.SOCKS.value)
            true
        }

        R.id.import_manually_http -> {
            importManually(EConfigType.HTTP.value)
            true
        }

        R.id.import_manually_trojan -> {
            importManually(EConfigType.TROJAN.value)
            true
        }

        R.id.import_manually_wireguard -> {
            importManually(EConfigType.WIREGUARD.value)
            true
        }

        R.id.import_manually_hysteria2 -> {
            importManually(EConfigType.HYSTERIA2.value)
            true
        }

        R.id.ping_all -> {
            toast(getString(R.string.connection_test_testing_count, mainViewModel.serversCache.count()))
            mainViewModel.testAllTcping()
            true
        }

        R.id.real_ping_all -> {
            toast(getString(R.string.connection_test_testing_count, mainViewModel.serversCache.count()))
            mainViewModel.testAllRealPing()
            true
        }

        R.id.service_restart -> {
            restartV2Ray()
            true
        }

        R.id.del_all_config -> {
            delAllConfig()
            true
        }

        R.id.del_duplicate_config -> {
            delDuplicateConfig()
            true
        }

        R.id.del_invalid_config -> {
            delInvalidConfig()
            true
        }

        R.id.sort_by_test_results -> {
            sortByTestResults()
            true
        }

        R.id.sub_update -> {
            importConfigViaSub()
            true
        }

        R.id.locate_selected_config -> {
            locateSelectedServer()
            true
        }

        else -> super.onOptionsItemSelected(item)
    }

    private fun importManually(createConfigType: Int) {
        if (createConfigType == EConfigType.POLICYGROUP.value) {
            startActivity(
                Intent()
                    .putExtra("subscriptionId", mainViewModel.subscriptionId)
                    .setClass(this, ServerGroupActivity::class.java)
            )
        } else if (createConfigType == EConfigType.PROXYCHAIN.value) {
            startActivity(
                Intent()
                    .putExtra("subscriptionId", mainViewModel.subscriptionId)
                    .setClass(this, ServerProxyChainActivity::class.java)
            )
        } else {
            startActivity(
                Intent()
                    .putExtra("createConfigType", createConfigType)
                    .putExtra("subscriptionId", mainViewModel.subscriptionId)
                    .setClass(this, ServerActivity::class.java)
            )
        }
    }

    /**
     * import config from qrcode
     */
    private fun importQRcode(fromHome: Boolean = false): Boolean {
        launchQRCodeScanner { scanResult ->
            if (scanResult != null) {
                importBatchConfig(scanResult, fromHome)
            }
        }
        return true
    }

    /**
     * import config from clipboard
     */
    private fun importClipboard(fromHome: Boolean = false): Boolean {
        try {
            val clipboard = Utils.getClipboard(this)
            importBatchConfig(clipboard, fromHome)
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to import config from clipboard", e)
            return false
        }
        return true
    }

    private fun importTargetSubscriptionId(fromHome: Boolean): String {
        return if (fromHome) AppConfig.DEFAULT_SUBSCRIPTION_ID else mainViewModel.subscriptionId
    }

    private fun applyHomeUiAfterProfileImportToDefault() {
        if (MmkvManager.decodeSubscription(AppConfig.DEFAULT_SUBSCRIPTION_ID) == null) {
            MmkvManager.encodeSubscription(
                AppConfig.DEFAULT_SUBSCRIPTION_ID,
                SubscriptionItem(remarks = "Default"),
            )
            setupGroupTab()
        }
        expandedSubscriptionIds.add(AppConfig.DEFAULT_SUBSCRIPTION_ID)
        saveExpandedSubscriptions()
        refreshPickerList()
        refreshServerPickerBar()
    }

    private fun importBatchConfig(server: String?, fromHome: Boolean = false) {
        showLoading()
        val subId = importTargetSubscriptionId(fromHome)

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val (count, countSub) = AngConfigManager.importBatchConfig(server, subId, true)
                delay(500L)
                withContext(Dispatchers.Main) {
                    when {
                        count > 0 -> {
                            toast(getString(R.string.title_import_config_count, count))
                            mainViewModel.reloadServerList()
                            refreshGroupTabTitles()
                            refreshPickerList()
                            if (fromHome) applyHomeUiAfterProfileImportToDefault()
                        }

                        countSub > 0 -> applyHomeUiAfterSubscriptionImport()
                        EncryptedCryptResolver.isEncryptedDeeplink(server?.let { EncryptedCryptResolver.canonicalize(it) }) ->
                            toastError(R.string.toast_encrypted_import_failed)
                        server != null && NpvsImportHelper.isNpvt1Text(server) ->
                            toastError(R.string.toast_npvt1_unsupported)
                        server != null && NpvsImportHelper.isLikelyEncryptedNpvsEnvelope(server) -> {
                            hideLoading()
                            promptNpvsPassword { password ->
                                val unwrapped = NpvsImportHelper.unwrapEncryptedText(applicationContext, server, password)
                                if (unwrapped.isNullOrBlank()) {
                                    toastError(R.string.toast_npvs_wrong_password)
                                } else {
                                    importBatchConfig(unwrapped, fromHome)
                                }
                            }
                        }
                        else -> toastError(R.string.toast_failure)
                    }
                    hideLoading()
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    toastError(R.string.toast_failure)
                    hideLoading()
                }
                LogUtil.e(AppConfig.TAG, "Failed to import batch config", e)
            }
        }
    }

    /**
     * import config from local config file
     */
    private fun importConfigLocal(): Boolean {
        try {
            showFileChooser()
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to import config from local file", e)
            return false
        }
        return true
    }


    /**
     * import config from sub
     */
    fun importConfigViaSub(): Boolean {
        showLoading()

        lifecycleScope.launch(Dispatchers.IO) {
            val result = mainViewModel.updateConfigViaSubAll()
            delay(500L)
            launch(Dispatchers.Main) {
                if (result.successCount + result.failureCount + result.skipCount == 0) {
                    toast(R.string.title_update_subscription_no_subscription)
                } else if (result.successCount > 0 && result.failureCount + result.skipCount == 0) {
                    toast(getString(R.string.title_update_config_count, result.configCount))
                } else {
                    toast(
                        getString(
                            R.string.title_update_subscription_result,
                            result.configCount, result.successCount, result.failureCount, result.skipCount
                        )
                    )
                }
                if (result.configCount > 0) {
                    mainViewModel.reloadServerList()
                    refreshGroupTabTitles()
                }
                hideLoading()
            }
        }
        return true
    }

    private fun delAllConfig() {
        AlertDialog.Builder(this).setMessage(R.string.del_config_comfirm)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                showLoading()
                lifecycleScope.launch(Dispatchers.IO) {
                    val ret = mainViewModel.removeAllServer()
                    launch(Dispatchers.Main) {
                        mainViewModel.reloadServerList()
                        refreshGroupTabTitles()
                        toast(getString(R.string.title_del_config_count, ret))
                        hideLoading()
                    }
                }
            }
            .setNegativeButton(android.R.string.cancel) { _, _ ->
                //do noting
            }
            .show()
    }

    private fun delDuplicateConfig() {
        AlertDialog.Builder(this).setMessage(R.string.del_config_comfirm)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                showLoading()
                lifecycleScope.launch(Dispatchers.IO) {
                    val ret = mainViewModel.removeDuplicateServer()
                    launch(Dispatchers.Main) {
                        mainViewModel.reloadServerList()
                        refreshGroupTabTitles()
                        toast(getString(R.string.title_del_duplicate_config_count, ret))
                        hideLoading()
                    }
                }
            }
            .setNegativeButton(android.R.string.cancel) { _, _ ->
                //do noting
            }
            .show()
    }

    private fun delInvalidConfig() {
        AlertDialog.Builder(this).setMessage(R.string.del_invalid_config_comfirm)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                showLoading()
                lifecycleScope.launch(Dispatchers.IO) {
                    val ret = mainViewModel.removeInvalidServer()
                    launch(Dispatchers.Main) {
                        mainViewModel.reloadServerList()
                        refreshGroupTabTitles()
                        toast(getString(R.string.title_del_config_count, ret))
                        hideLoading()
                    }
                }
            }
            .setNegativeButton(android.R.string.cancel) { _, _ ->
                //do noting
            }
            .show()
    }

    private fun sortByTestResults() {
        showLoading()
        lifecycleScope.launch(Dispatchers.IO) {
            mainViewModel.sortByTestResults()
            launch(Dispatchers.Main) {
                mainViewModel.reloadServerList()
                hideLoading()
            }
        }
    }

    /**
     * show file chooser
     */
    private fun showFileChooser() {
        launchFileChooser { uri ->
            if (uri == null) {
                return@launchFileChooser
            }

            readContentFromUri(uri)
        }
    }

    private fun handleIncomingImportIntent(intent: Intent?) {
        val action = intent?.action ?: return
        when (action) {
            Intent.ACTION_VIEW -> {
                val uri = intent.data ?: return
                if (!isImportableNpvsUri(uri, intent.type)) return
                readContentFromUri(uri)
                intent.setAction(null)
                intent.data = null
            }

            Intent.ACTION_SEND -> {
                if (intent.type == "text/plain") return
                val streamUri = getSendStreamUri(intent) ?: return
                if (!isImportableNpvsUri(streamUri, intent.type)) return
                readContentFromUri(streamUri)
                intent.setAction(null)
            }
        }
    }

    private fun getSendStreamUri(intent: Intent): Uri? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_STREAM)
        }

    private fun isImportableNpvsUri(uri: Uri, mimeType: String?): Boolean {
        val name = uri.lastPathSegment?.lowercase().orEmpty()
        if (name.endsWith(".npvs") || name.endsWith(".npvt") || name.endsWith(".npvo")) {
            return true
        }
        if (mimeType?.contains("octet", ignoreCase = true) == true) {
            return true
        }
        val prefix = readUriPrefixBytes(uri)
        return prefix.isNotEmpty() && NpvsImportHelper.isBinaryNpvsV5(prefix)
    }

    private fun readUriPrefixBytes(uri: Uri, maxLen: Int = 16): ByteArray {
        return try {
            contentResolver.openInputStream(uri)?.use { input ->
                val buf = ByteArray(maxLen)
                val n = input.read(buf)
                when {
                    n <= 0 -> ByteArray(0)
                    n >= maxLen -> buf
                    else -> buf.copyOf(n)
                }
            } ?: ByteArray(0)
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to peek NPVS file", e)
            ByteArray(0)
        }
    }

    /**
     * read content from uri
     */
    private fun readContentFromUri(uri: Uri) {
        try {
            contentResolver.openInputStream(uri).use { input ->
                if (input == null) return
                val bytes = input.readBytes()
                if (NpvsImportHelper.isBinaryNpvsV5(bytes)) {
                    importBatchConfigBytes(bytes)
                } else {
                    importBatchConfig(bytes.toString(Charsets.UTF_8))
                }
            }
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to read content from URI", e)
            toastError(R.string.toast_failure)
        }
    }

    private fun importBatchConfigBytes(data: ByteArray, password: String = "") {
        showLoading()
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val (count, countSub) = AngConfigManager.importBatchConfigFromBytes(
                    applicationContext,
                    data,
                    mainViewModel.subscriptionId,
                    true,
                    password,
                )
                delay(500L)
                withContext(Dispatchers.Main) {
                    val needsPassword = count == 0 && countSub == 0 &&
                        NpvsImportHelper.isBinaryNpvsV5(data) &&
                        NpvsV5Decryptor.isPassphraseProtected(data) &&
                        password.isEmpty()
                    when {
                        count > 0 -> {
                            toast(getString(R.string.title_import_config_count, count))
                            mainViewModel.reloadServerList()
                            refreshGroupTabTitles()
                        }
                        countSub > 0 -> setupGroupTab()
                        needsPassword -> {
                            hideLoading()
                            promptNpvsPassword { entered ->
                                importBatchConfigBytes(data, entered)
                            }
                        }
                        password.isNotEmpty() -> toastError(R.string.toast_npvs_wrong_password)
                        else -> toastError(R.string.toast_npvs_encrypted)
                    }
                    if (!needsPassword) {
                        hideLoading()
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    toastError(R.string.toast_failure)
                    hideLoading()
                }
                LogUtil.e(AppConfig.TAG, "Failed to import NPVS binary", e)
            }
        }
    }

    private fun promptNpvsPassword(onPassword: (String) -> Unit) {
        val input = android.widget.EditText(this).apply {
            hint = getString(R.string.dialog_npvs_password_hint)
            setSingleLine()
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            val pad = resources.getDimensionPixelSize(R.dimen.padding_spacing_dp16)
            setPadding(pad, pad / 2, pad, pad / 2)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.dialog_npvs_password_title)
            .setView(input)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                onPassword(input.text?.toString().orEmpty())
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /**
     * Locates and scrolls to the currently selected server.
     * If the selected server is in a different group, automatically switches to that group first.
     */
    private fun locateSelectedServer() {
        showServerScreen()
        val targetSubscriptionId = mainViewModel.findSubscriptionIdBySelect()
        if (targetSubscriptionId.isNullOrEmpty()) {
            toast(R.string.title_file_chooser)
            return
        }

        val targetGroupIndex = groupPagerAdapter.groups.indexOfFirst { it.id == targetSubscriptionId }
        if (targetGroupIndex < 0) {
            toast(R.string.toast_server_not_found_in_group)
            return
        }

        // Switch to target group if needed, then scroll to the server
        if (binding.viewPager.currentItem != targetGroupIndex) {
            binding.viewPager.setCurrentItem(targetGroupIndex, true)
            binding.viewPager.postDelayed({ scrollToSelectedServer(targetGroupIndex) }, 1000)
        } else {
            scrollToSelectedServer(targetGroupIndex)
        }
    }

    /**
     * Scrolls to the selected server in the specified fragment.
     * @param groupIndex The index of the group/fragment to scroll in
     */
    private fun scrollToSelectedServer(groupIndex: Int) {
        val itemId = groupPagerAdapter.getItemId(groupIndex)
        val fragment = supportFragmentManager.findFragmentByTag("f$itemId") as? GroupServerFragment

        if (fragment?.isAdded == true && fragment.view != null) {
            fragment.scrollToSelectedServer()
        } else {
            toast(R.string.toast_fragment_not_available)
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_BUTTON_B) {
            moveTaskToBack(false)
            return true
        }
        return super.onKeyDown(keyCode, event)
    }


    override fun onDestroy() {
        speedometerJob?.cancel()
        tabMediator?.detach()
        super.onDestroy()
    }
}
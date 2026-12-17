package com.guardian.adblock

import android.app.Activity
import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.BitmapFactory
import android.util.Base64
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.VpnService
import android.net.Uri
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.ApplicationInfo
import android.provider.Settings
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.Button
import android.widget.CheckBox
import android.widget.CompoundButton
import android.widget.ArrayAdapter
import android.widget.AdapterView
import android.widget.Spinner
import android.widget.Switch
import androidx.core.content.ContextCompat
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import kotlin.concurrent.thread
import java.util.concurrent.atomic.AtomicBoolean
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

class MainActivity : Activity() {
    private lateinit var root: LinearLayout
    private lateinit var status: TextView
    private lateinit var statusTitle: TextView
    private lateinit var statusDot: TextView
    private var startButton: Button? = null
    private var protectionStatusText: TextView? = null
    private var protectionStatusDetail: TextView? = null
    private var protectionFeedback: TextView? = null
    private var securityFilterSwitch: Switch? = null
    private var androidAdsFilterSwitch: Switch? = null
    private var securityFilterCheckBox: CheckBox? = null
    private var androidAdsFilterCheckBox: CheckBox? = null
    private lateinit var blockRulesInput: EditText
    private lateinit var allowRulesInput: EditText
    private var ruleEditorExpandedOnBuild = false
    private var ruleEditorPanel: LinearLayout? = null
    private var rulesFeedback: TextView? = null
    private var statsText: TextView? = null
    private var recentText: TextView? = null
    private var diagnosticText: TextView? = null
    private var selfTestText: TextView? = null
    private var upstreamTestText: TextView? = null
    private var upstreamTestButton: Button? = null
    private var filterStatusText: TextView? = null
    private var filterUpdateButton: Button? = null
    private var homeFilterUpdateButton: Button? = null
    private var homeFilterStatusText: TextView? = null
    private var appFilterFeedback: TextView? = null
    private var appExclusionsAppliedStatus: TextView? = null
    private var appExclusionsSearchInput: EditText? = null
    private var compatibilityStatusText: TextView? = null
    private var compatibilityAppsButton: Button? = null
    private var compatibilityPauseSwitch: Switch? = null
    private var usageAccessSettingsOpened = false
    private var syncingCompatibilitySwitch = false
    private var focusAppExclusionsOnBuild = false
    private var blockRateValue: TextView? = null
    private var blockedCountValue: TextView? = null
    private var queryCountValue: TextView? = null
    private var adBlockedValue: TextView? = null
    private var trackerBlockedValue: TextView? = null
    private var analyticsBlockedValue: TextView? = null
    private var telemetryBlockedValue: TextView? = null
    private var fingerprintingBlockedValue: TextView? = null
    private var socialBlockedValue: TextView? = null
    private var otherBlockedValue: TextView? = null
    private var otherSubcategoryValue: TextView? = null
    private var savedDataValue: TextView? = null
    private var homeSavedDataValue: TextView? = null
    private var premiumProfileStatusValue: TextView? = null
    private var premiumProfileButtons: LinearLayout? = null
    private var activityChart: ActivityStatsChart? = null
    private var receiverRegistered = false
    private var currentTab = "home"
    // Reused across tab rebuilds to keep navigation taps responsive.
    private val companyLogoBitmaps = mutableMapOf<GuardianTheme, android.graphics.Bitmap>()
    private var contentScrollView: ScrollView? = null
    private var focusLicenseActivationOnBuild = false
    private var focusLicenseManagementOnBuild = false
    private var premiumLicenseManagementSection: View? = null
    private var licenseKeyInput: EditText? = null
    private val filterUpdateRunning = AtomicBoolean(false)
    private val startupFilterCheckStarted = AtomicBoolean(false)
    private val protectionCheckRunning = AtomicBoolean(false)
    @Volatile private var pendingFilterStartNotice: String? = null
    private var syncingFilterOptions = false

    private val stateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            refreshStatus()
            refreshAppExclusionsAppliedStatus()
            when (intent?.action) {
                FilterUpdateWorker.ACTION_FILTERS_CHANGED -> {
                    syncFilterOptionControls()
                    filterStatusText?.text = filterStatusDescription()
                }
                GuardianVpnService.ACTION_UPSTREAM_TEST_RESULT -> {
                    upstreamTestText?.text = upstreamTestDescription()
                    upstreamTestButton?.isEnabled = true
                    upstreamTestButton?.text = "업스트림 연결 테스트"
                }
                PremiumProfileAutomationManager.ACTION_PROFILE_AUTOMATION_CHANGED -> {
                    refreshPremiumProfileStatus()
                }
            }
        }
    }

    private val guardianTheme: GuardianTheme
        get() = GuardianTheme.fromStoredName(
            getSharedPreferences(GuardianTheme.PREFERENCES, MODE_PRIVATE)
                .getString(GuardianTheme.KEY_SELECTED, GuardianTheme.GUARDIAN.storageName)
        )
    private val palette: GuardianThemePalette
        get() = GuardianThemePalette.forTheme(guardianTheme)
    private val bg: Int get() = palette.background
    private val panel: Int get() = palette.panel
    private val panel2: Int get() = palette.panelElevated
    // Inputs and selectors use a distinct surface in every theme.
    private val inputSurface: Int get() = palette.inputSurface
    private val inputStroke: Int get() = palette.inputStroke
    private val selectionSurface: Int get() = palette.selectionSurface
    private val accent: Int get() = palette.accent
    private val muted: Int get() = palette.muted
    private val white: Int get() = palette.text
    private val red: Int get() = palette.danger

    private fun applyWindowTheme() {
        window.statusBarColor = bg
        window.navigationBarColor = bg
        window.decorView.systemUiVisibility = if (guardianTheme == GuardianTheme.WHITE) {
            View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or
                (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR else 0)
        } else {
            0
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applyWindowTheme()
        window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        val persistedTab = getSharedPreferences(UI_STATE_PREFS, MODE_PRIVATE)
            .getString(PREF_LAST_SELECTED_TAB, null)
        val restoredTab = ActivityScreenState.restoreTab(
            savedInstanceState?.getString(STATE_CURRENT_TAB),
            persistedTab
        )
        val restoredScrollY = savedInstanceState?.getInt(STATE_SCROLL_Y, 0) ?: 0
        val retainedRuleDraft = lastNonConfigurationInstance as? RuleEditorDraft
        val savedRuleDraft = if (savedInstanceState?.containsKey(STATE_RULE_BLOCK_DRAFT) == true) {
            RuleEditorDraft(
                savedInstanceState.getString(STATE_RULE_BLOCK_DRAFT).orEmpty(),
                savedInstanceState.getString(STATE_RULE_ALLOW_DRAFT).orEmpty(),
                savedInstanceState.getBoolean(STATE_RULE_EDITOR_EXPANDED)
            )
        } else null
        val restoredRuleDraft = retainedRuleDraft ?: savedRuleDraft
        ruleEditorExpandedOnBuild = savedInstanceState?.getBoolean(STATE_RULE_EDITOR_EXPANDED)
            ?: retainedRuleDraft?.editorExpanded
            ?: false
        if (savedInstanceState != null) {
            android.util.Log.i(
                "GuardianUI",
                "Activity restored after configuration change; tab=$restoredTab scrollY=$restoredScrollY hasRuleDraft=${restoredRuleDraft != null}"
            )
        }
        val restoreLicenseFocus = savedInstanceState?.getBoolean(STATE_FOCUS_LICENSE_ACTIVATION, false) == true
        showTab(restoredTab, focusLicenseActivation = restoreLicenseFocus)
        if (restoredRuleDraft != null && (restoredTab == "rules" || restoredTab == "settings")) {
            blockRulesInput.setText(restoredRuleDraft.blockRules)
            allowRulesInput.setText(restoredRuleDraft.allowRules)
        }
        // A focused rule EditText can make Android report outer scrollY=0
        // even though the expanded editor was scrolled into view. Restore its
        // position from the editor state rather than relying only on scrollY.
        val shouldRestoreRuleEditorPosition = restoredRuleDraft != null &&
            (restoredTab == "rules" ||
                (restoredTab == "settings" && ruleEditorExpandedOnBuild)) &&
            ::blockRulesInput.isInitialized
        if ((restoredScrollY > 0 || shouldRestoreRuleEditorPosition) && !restoreLicenseFocus) {
            contentScrollView?.let { scroll ->
                scroll.viewTreeObserver.addOnGlobalLayoutListener(object : android.view.ViewTreeObserver.OnGlobalLayoutListener {
                    override fun onGlobalLayout() {
                        scroll.viewTreeObserver.removeOnGlobalLayoutListener(this)
                        if (shouldRestoreRuleEditorPosition) {
                            val editorBounds = android.graphics.Rect()
                            blockRulesInput.getDrawingRect(editorBounds)
                            scroll.offsetDescendantRectToMyCoords(blockRulesInput, editorBounds)
                            scroll.scrollTo(0, (editorBounds.top - dp(24)).coerceAtLeast(0))
                        } else {
                            scroll.scrollTo(0, restoredScrollY)
                        }
                        val maximumScroll = (scroll.getChildAt(0)?.height ?: 0) - scroll.height
                        android.util.Log.i(
                            "GuardianUI",
                            "Restored Activity scroll position; requested=$restoredScrollY actual=${scroll.scrollY} max=${maximumScroll.coerceAtLeast(0)} ruleEditor=$shouldRestoreRuleEditorPosition"
                        )
                    }
                })
            }
        }
        requestNotificationPermissionIfNeeded()
        val filterPrefs = getSharedPreferences(GuardianVpnService.PREFS, MODE_PRIVATE)
        // Optional Android app-ad SDK filtering is opt-in. Older builds enabled
        // it by default; migrate that implicit default to off unless the user
        // has explicitly changed this option in the current preference model.
        if (!filterPrefs.getBoolean("android_ads_default_off_v1", false)) {
            val migration = filterPrefs.edit()
            if (!filterPrefs.getBoolean("android_ads_filter_user_choice_v1", false)) {
                migration.putBoolean(FilterListManager.KEY_ANDROID_ADS_ENABLED, false)
            }
            migration.putBoolean("android_ads_default_off_v1", true).apply()
        }
        // Keep the initial security-filter default, but never overwrite a user's
        // explicit choice on a later Activity/process start.
        if (!filterPrefs.getBoolean("security_filter_default_enabled_v1", false)) {
            val migration = filterPrefs.edit()
            if (!filterPrefs.getBoolean("security_filter_user_choice_v1", false)) {
                migration.putBoolean(FilterListManager.KEY_SECURITY_ENABLED, true)
            }
            migration.putBoolean("security_filter_default_enabled_v1", true).apply()
        }
        // Enable recurring filter refresh by default. Preserve an explicit user
        // choice made in Protection settings; migrate installations that only
        // received the old forced-off default to the safer current default.
        if (!filterPrefs.getBoolean("filter_auto_update_default_on_v2", false)) {
            if (!filterPrefs.getBoolean("filter_auto_update_user_choice_v1", false)) {
                filterPrefs.edit().putBoolean(FilterListManager.KEY_AUTO_UPDATE, true).apply()
            }
            filterPrefs.edit().putBoolean("filter_auto_update_default_on_v2", true).apply()
        }
        // App update discovery runs only when the Updates screen is opened.
        // Do not query update channels or show installer prompts on every app launch.
        checkStartupFilterReadiness()
        // WorkManager initialization/cancellation is not part of first-run filter
        // readiness. Run scheduler reconciliation away from the UI thread so a
        // slow WorkManager database cannot delay Settings/navigation or the
        // initial filter download request.
        thread(name = "guardian-background-scheduler-sync") {
            runCatching { LicenseRefreshScheduler.sync(applicationContext) }
                .onFailure { android.util.Log.e("Guardian", "License refresh scheduling failed: ${SafeFailureSummary.codeFor(it)}") }
            runCatching { FilterUpdateScheduler.sync(applicationContext) }
                .onFailure { android.util.Log.e("Guardian", "Filter refresh scheduling failed: ${SafeFailureSummary.codeFor(it)}") }
        }
    }

    /**
     * A missing first-run filter cache is setup, not an automatic update check.
     * Run the potentially expensive recovery/hash work on a background thread.
     */
    private fun checkStartupFilterReadiness() {
        if (!startupFilterCheckStarted.compareAndSet(false, true)) return
        val filterPrefs = getSharedPreferences(GuardianVpnService.PREFS, MODE_PRIVATE)
        thread(name = "guardian-startup-filter-check") {
            android.util.Log.i("Guardian", "Startup filter readiness check started")
            try {
                val autoUpdate = filterPrefs.getBoolean(FilterListManager.KEY_AUTO_UPDATE, true)
                val securityEnabled = filterPrefs.getBoolean(FilterListManager.KEY_SECURITY_ENABLED, false)
                val profileChanged = FilterListManager.hasCachedFile(this) &&
                    FilterListManager.selectedProfile(this).key != FilterListManager.cachedProfile(this).key
                val androidAdsEnabled = filterPrefs.getBoolean(FilterListManager.KEY_ANDROID_ADS_ENABLED, false)
                val initialMainMissing = !FilterListManager.hasCachedList(this)
                val initialSecurityMissing = securityEnabled && !FilterListManager.hasCachedSecurityList(this)
                val initialAndroidAdsMissing = androidAdsEnabled && !FilterListManager.hasCachedAndroidAdsList(this)
                val signedFilterConfigured = FilterDistributionSettings.configuredGuardianOwnedBaseUrl(this).isNotBlank() &&
                    BuildConfig.FIRST_PARTY_FILTER_PUBLIC_KEY.isNotBlank()
                val initialGuardianBaseMissing = signedFilterConfigured &&
                    !FilterListManager.hasCachedGuardianBaseList(this)
                // Age-based refreshes belong to the 05:00 WorkManager schedule.
                // App launch only recovers missing first-run caches or a changed profile.
                val scheduledRefreshDue = autoUpdate && profileChanged
                val needsUpdate = FilterStartupPolicy.shouldRefresh(
                    mainCacheMissing = initialMainMissing,
                    securityCacheMissing = initialSecurityMissing,
                    securityEnabled = securityEnabled,
                    androidAdsCacheMissing = initialAndroidAdsMissing,
                    androidAdsEnabled = androidAdsEnabled,
                    scheduledRefreshDue = scheduledRefreshDue || initialGuardianBaseMissing
                )
                android.util.Log.i(
                    "Guardian",
                    "Startup filter readiness: mainMissing=$initialMainMissing securityMissing=$initialSecurityMissing " +
                        "androidAdsMissing=$initialAndroidAdsMissing guardianBaseMissing=$initialGuardianBaseMissing " +
                        "autoUpdate=$autoUpdate scheduledDue=$scheduledRefreshDue"
                )
                if (needsUpdate) runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        startFilterUpdate()
                    } else {
                        startupFilterCheckStarted.set(false)
                    }
                }
            } catch (error: Exception) {
                startupFilterCheckStarted.set(false)
                android.util.Log.e("Guardian", "Startup filter readiness check failed: ${SafeFailureSummary.codeFor(error)}")
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        val savedScrollY = contentScrollView?.scrollY ?: 0
        // Read live editor visibility; the cached toggle can be stale during layout transitions.
        val editorExpanded = ruleEditorPanel?.visibility == View.VISIBLE || ruleEditorExpandedOnBuild
        android.util.Log.i("GuardianUI", "Saving Activity state; tab=$currentTab scrollY=$savedScrollY editorExpanded=$editorExpanded")
        outState.putString(STATE_CURRENT_TAB, currentTab)
        outState.putBoolean(STATE_FOCUS_LICENSE_ACTIVATION, focusLicenseActivationOnBuild)
        outState.putBoolean(STATE_RULE_EDITOR_EXPANDED, editorExpanded)
        // Save both fields whenever Settings is active. Do not gate unsaved drafts on the toggle flag.
        if (::blockRulesInput.isInitialized && ::allowRulesInput.isInitialized &&
            (currentTab == "rules" || currentTab == "settings")
        ) {
            outState.putString(STATE_RULE_BLOCK_DRAFT, blockRulesInput.text.toString())
            outState.putString(STATE_RULE_ALLOW_DRAFT, allowRulesInput.text.toString())
            android.util.Log.i("GuardianUI", "Saved rule editor draft; blockChars=${blockRulesInput.text.length} allowChars=${allowRulesInput.text.length}")
        }
        outState.putInt(STATE_SCROLL_Y, savedScrollY)
        super.onSaveInstanceState(outState)
    }

    private data class RuleEditorDraft(
        val blockRules: String,
        val allowRules: String,
        val editorExpanded: Boolean
    )

    override fun onRetainNonConfigurationInstance(): Any? {
        // The redesigned UI hosts the expanded filter editor inside the Settings
        // detail pane, so currentTab remains "settings" while these draft fields
        // are active. Retain that inline editor across Activity recreation too.
        val retainingInlineSettingsEditor = currentTab == "settings" && ruleEditorExpandedOnBuild
        if ((currentTab != "rules" && !retainingInlineSettingsEditor) ||
            !::blockRulesInput.isInitialized || !::allowRulesInput.isInitialized
        ) return null
        val draft = RuleEditorDraft(
            blockRulesInput.text.toString(),
            allowRulesInput.text.toString(),
            ruleEditorExpandedOnBuild
        )
        android.util.Log.i("GuardianUI", "Retaining rule editor draft; blockChars=${draft.blockRules.length} allowChars=${draft.allowRules.length}")
        return draft
    }

    private fun settingsBackTarget(tab: String): String? = when (tab) {
        "settings" -> "home"
        "settings-general", "settings-support", "settings-info", "rules", "premium" -> "settings"
        "updates" -> "settings-general"
        "app-exclusions" -> "home"
        else -> null
    }

    private fun settingsBackButton(target: String): View = Button(this).apply {
        text = "←  뒤로"
        isAllCaps = false
        textSize = 13f
        gravity = Gravity.CENTER_VERTICAL
        setTextColor(accent)
        background = shape(panel2, 10)
        contentDescription = "이전 화면으로 돌아가기"
        setOnClickListener { showTab(target) }
    }.also { it.layoutParams = LinearLayout.LayoutParams(-1, dp(42)).apply { bottomMargin = dp(12) } }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        settingsBackTarget(currentTab)?.let { target ->
            showTab(target)
            return
        }
        if (currentTab != "home") {
            showTab("home")
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Guardian 종료")
            .setMessage("앱을 종료하시겠습니까?\n\n종료해도 이미 실행 중인 DNS 보호 VPN은 별도로 중지하지 않는 한 계속 실행됩니다.")
            .setNegativeButton("취소", null)
            .setPositiveButton("종료") { _, _ -> finish() }
            .show()
            .apply {
                getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(red)
                getButton(AlertDialog.BUTTON_NEGATIVE)?.setTextColor(accent)
            }
    }

    override fun onStart() {
        super.onStart()
        val filter = IntentFilter(GuardianVpnService.ACTION_STATUS_CHANGED).apply {
            addAction(FilterUpdateWorker.ACTION_FILTERS_CHANGED)
            addAction(GuardianVpnService.ACTION_UPSTREAM_TEST_RESULT)
            addAction(PremiumProfileAutomationManager.ACTION_PROFILE_AUTOMATION_CHANGED)
        }
        ContextCompat.registerReceiver(this, stateReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        receiverRegistered = true
        refreshStatus()
        // A background worker may disable an optional source while this Activity
        // is stopped. Reconcile any already-created controls with persisted state.
        syncFilterOptionControls()
        // A filter update may finish while this Activity is stopped, when its
        // package-scoped broadcast receiver is not registered. Re-read persisted
        // cache metadata whenever the screen becomes visible again.
        filterStatusText?.text = filterStatusDescription()
        upstreamTestText?.text = upstreamTestDescription()
    }

    override fun onResume() {
        super.onResume()
        // Retry the first-run readiness check if Activity startup was interrupted
        // by a permission/settings transition. The atomic gate prevents duplicate
        // downloads when the onCreate check is already running.
        checkStartupFilterReadiness()
        if (usageAccessSettingsOpened) {
            usageAccessSettingsOpened = false
            if (currentTab == "settings") {
                showTab("settings")
                refreshStatus()
            }
        }
        restoreProtectionAfterUpdateIfNeeded()
    }

    /**
     * MY_PACKAGE_REPLACED is the primary restore signal. This UI-resume fallback
     * covers devices that defer or reject the receiver's foreground-service start.
     * It never overrides an explicit user stop or a deliberate compatibility pause.
     */
    private fun restoreProtectionAfterUpdateIfNeeded() {
        val prefs = getSharedPreferences(GuardianVpnService.PREFS, MODE_PRIVATE)
        if (!prefs.getBoolean(GuardianVpnService.KEY_RESTORE_REQUESTED, false) ||
            prefs.getBoolean(GuardianVpnService.KEY_ACTIVE, false) ||
            prefs.getBoolean(AppForegroundPauseSettings.KEY_PAUSED, false)
        ) return

        val now = System.currentTimeMillis()
        // Do not suppress this foreground retry just because the receiver marked
        // recovery pending. The service may have been accepted by Android but
        // never reached onStartCommand (or may have exited before establishing TUN).
        // A repeated ACTION_START is safe: GuardianVpnService coalesces concurrent
        // starts and only queues another attempt when the current start has failed.
        val lastAttempt = prefs.getLong("protection_ui_restore_retry_at", 0L)
        if (!ProtectionForegroundRestoreRetryPolicy.shouldRetry(now, lastAttempt)) return
        prefs.edit()
            .putLong("protection_ui_restore_retry_at", now)
            .putBoolean(GuardianVpnService.KEY_RECOVERY_PENDING, true)
            .putLong("protection_recovery_requested_at", now)
            .putString(GuardianVpnService.KEY_STATUS, "업데이트 후 VPN 보호를 자동으로 다시 연결하고 있습니다.")
            .commit()
        try {
            val service = Intent(this, GuardianVpnService::class.java)
                .setAction(GuardianVpnService.ACTION_START)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(service)
            } else {
                startService(service)
            }
        } catch (error: Exception) {
            android.util.Log.e("GuardianProtection", "UI fallback could not restart protection after update: ${SafeFailureSummary.codeFor(error)}")
            prefs.edit()
                .putBoolean(GuardianVpnService.KEY_RECOVERY_PENDING, false)
                .putString(GuardianVpnService.KEY_STATUS, "업데이트 후 VPN 자동 복구 요청에 실패했습니다. 다시 시도합니다.")
                .commit()
        }
    }

    override fun onPause() {
        val prefs = getSharedPreferences(GuardianVpnService.PREFS, MODE_PRIVATE)
        val restoreRequested = prefs.getBoolean(GuardianVpnService.KEY_RESTORE_REQUESTED, false)
        if (ActivityExitProtectionPolicy.shouldRequestContinuityCheck(
                restoreRequested = restoreRequested
            )
        ) {
            // Samsung DeX / tablet window-manager X closes the Activity without
            // invoking onBackPressed(), so the exit dialog is bypassed. Show a
            // brief system toast on this finishing path before the window goes away.
            if (isFinishing) {
                Toast.makeText(
                    applicationContext,
                    "Guardian 화면을 닫는 중입니다. DNS 보호 상태를 백그라운드에서 유지하도록 확인합니다. 완전히 중지하려면 앱에서 '보호 중지'를 선택하세요.",
                    Toast.LENGTH_LONG
                ).show()
                android.util.Log.i(
                    "GuardianProtection",
                    "Window-close notice displayed; requesting VPN continuity check"
                )
            } else {
                android.util.Log.i(
                    "GuardianProtection",
                    "Activity lost foreground focus; requesting VPN continuity check"
                )
            }
            val continuityIntent = Intent(this, GuardianVpnService::class.java)
                .setAction(GuardianVpnService.ACTION_ENSURE_RUNNING)
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    startForegroundService(continuityIntent)
                } else {
                    startService(continuityIntent)
                }
                android.util.Log.i(
                    "GuardianProtection",
                    "MainActivity is finishing; requested VPN continuity check without changing user restore intent"
                )
            } catch (error: Exception) {
                android.util.Log.e(
                    "GuardianProtection",
                    "Could not request VPN continuity check on Activity finish: ${SafeFailureSummary.codeFor(error)}"
                )
            }
        }
        super.onPause()
    }

    override fun onStop() {
        if (receiverRegistered) {
            unregisterReceiver(stateReceiver)
            receiverRegistered = false
        }
        super.onStop()
    }

    @Deprecated("Deprecated in Android API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_PREMIUM_APK && resultCode == RESULT_OK) {
            data?.data?.let(::inspectPremiumApk)
            return
        }
        if (requestCode == REQUEST_VPN) {
            if (resultCode == RESULT_OK) startProtection()
            else {
                pendingFilterStartNotice = null
                val message = "Android VPN 연결 요청이 승인되지 않아 DNS 보호를 시작하지 않았습니다."
                if (currentTab == "home" && ::statusTitle.isInitialized && ::status.isInitialized) {
                    statusTitle.text = "VPN 권한이 필요합니다"
                    status.text = message
                } else if (currentTab == "protection") {
                    protectionStatusText?.text = "VPN 권한이 필요합니다"
                    protectionFeedback?.text = message
                } else {
                    filterStatusText?.text = message
                }
            }
        }
    }

    private fun inspectPremiumApk(uri: Uri) {
        if (LicenseEntitlementStore.current(this) == null && !BuildConfig.DEBUG) {
            Toast.makeText(this, "APK 정적 검사는 PRO 라이선스 활성화 후 이용할 수 있습니다.", Toast.LENGTH_LONG).show()
            showTab("premium", focusLicenseActivation = true)
            return
        }
        Toast.makeText(this, "APK 파일을 기기 안에서 분석합니다.", Toast.LENGTH_SHORT).show()
        thread {
            var temp: File? = null
            try {
                val apkFile = File.createTempFile("guardian-apk-check-", ".apk", cacheDir)
                temp = apkFile
                val maxBytes = 150L * 1024L * 1024L
                contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(apkFile).use { output ->
                        val buffer = ByteArray(8192)
                        var total = 0L
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            total += count
                            require(total <= maxBytes) { "APK 파일은 150MB 이하여야 합니다." }
                            output.write(buffer, 0, count)
                        }
                    }
                } ?: error("선택한 APK 파일을 읽을 수 없습니다.")

                val flags = if (Build.VERSION.SDK_INT >= 28) {
                    PackageManager.GET_PERMISSIONS or PackageManager.GET_SIGNING_CERTIFICATES or
                        PackageManager.GET_ACTIVITIES or PackageManager.GET_SERVICES or
                        PackageManager.GET_RECEIVERS or PackageManager.GET_PROVIDERS
                } else {
                    @Suppress("DEPRECATION")
                    PackageManager.GET_PERMISSIONS or PackageManager.GET_SIGNATURES or
                        PackageManager.GET_ACTIVITIES or PackageManager.GET_SERVICES or
                        PackageManager.GET_RECEIVERS or PackageManager.GET_PROVIDERS
                }
                val info = packageManager.getPackageArchiveInfo(apkFile.absolutePath, flags)
                    ?: error("정상적인 Android APK로 해석할 수 없습니다.")
                val appInfo = info.applicationInfo ?: error("APK 애플리케이션 정보를 읽을 수 없습니다.")
                appInfo.sourceDir = apkFile.absolutePath
                appInfo.publicSourceDir = apkFile.absolutePath
                val signatures = if (Build.VERSION.SDK_INT >= 28) {
                    info.signingInfo?.apkContentsSigners?.toList().orEmpty()
                } else {
                    @Suppress("DEPRECATION")
                    info.signatures?.toList().orEmpty()
                }
                val signerHashes = signatures.map { signature ->
                    MessageDigest.getInstance("SHA-256").digest(signature.toByteArray())
                        .joinToString("") { "%02X".format(it) }
                }
                val versionCode = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else {
                    @Suppress("DEPRECATION")
                    info.versionCode.toLong()
                }
                val dexScan = PremiumDexStringScanner.scan(apkFile)
                val metadata = PremiumApkMetadata(
                    packageName = info.packageName.orEmpty(),
                    versionName = info.versionName,
                    versionCode = versionCode,
                    requestedPermissions = info.requestedPermissions?.toList().orEmpty(),
                    debuggable = (appInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0,
                    testOnly = (appInfo.flags and ApplicationInfo.FLAG_TEST_ONLY) != 0,
                    signerSha256 = signerHashes,
                    targetSdk = appInfo.targetSdkVersion,
                    usesCleartextTraffic = Build.VERSION.SDK_INT >= 23 &&
                        (appInfo.flags and ApplicationInfo.FLAG_USES_CLEARTEXT_TRAFFIC) != 0,
                    exportedUnprotectedComponentCount =
                        (info.activities?.count { it.exported && it.permission.isNullOrBlank() } ?: 0) +
                        (info.receivers?.count { it.exported && it.permission.isNullOrBlank() } ?: 0) +
                        (info.services?.count { it.exported && it.permission.isNullOrBlank() } ?: 0) +
                        (info.providers?.count {
                            it.exported && it.readPermission.isNullOrBlank() && it.writePermission.isNullOrBlank()
                        } ?: 0),
                    dexIndicators = dexScan.indicators,
                    dexScanTruncated = dexScan.truncated
                )
                val result = PremiumApkRiskScanner.analyze(metadata)
                runOnUiThread {
                    val risk = when (result.level) {
                        ApkRiskLevel.LOW -> "낮음 · 주요 정적 위험 신호 없음"
                        ApkRiskLevel.REVIEW -> "주의 · 권한 검토 필요"
                        ApkRiskLevel.HIGH -> "높음 · 민감한 신호 발견"
                    }
                    val details = buildString {
                        appendLine("분석 결과: $risk")
                        appendLine("패키지: ${result.packageName}")
                        appendLine("버전: ${result.versionName ?: "알 수 없음"} (${metadata.versionCode})")
                        appendLine("정적 위험 점수: ${result.riskScore}/100")
                        appendLine("요청 권한 수: ${result.requestedPermissionCount}")
                        appendLine("targetSdk: ${metadata.targetSdk}")
                        appendLine("HTTP 평문 통신 허용: ${if (metadata.usesCleartextTraffic) "예" else "아니요"}")
                        appendLine("외부 노출·무보호 구성요소: ${metadata.exportedUnprotectedComponentCount}개")
                        appendLine("DEX 검사 크기: ${dexScan.scannedBytes / 1024}KB${if (dexScan.truncated) " (용량 제한으로 일부 검사)" else ""}")
                        appendLine("DEX 메서드 참조: ${dexScan.methodReferenceCount}개")
                        appendLine()
                        if (result.indicators.isEmpty()) appendLine("탐지된 정적 위험 신호가 없습니다.")
                        else result.indicators.forEach { appendLine("• $it") }
                        appendLine()
                        appendLine("서명 인증서 SHA-256:")
                        if (result.signerSha256.isEmpty()) appendLine("확인 불가")
                        else result.signerSha256.forEach { appendLine(it) }
                        appendLine()
                        append("주의: Manifest·서명, 제한된 DEX 문자열과 민감 API 메서드 참조를 검사했습니다. 전체 메서드 디컴파일, 호출 경로·실행 행위 분석, 온라인 평판 조회는 하지 않으며 메서드 참조만으로 실제 호출·악성 여부를 확정하지 않습니다.")
                    }
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("Guardian APK 정적 검사")
                        .setMessage(details)
                        .setPositiveButton("확인", null)
                        .show()
                }
            } catch (error: Exception) {
                runOnUiThread {
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("APK 검사 실패")
                        .setMessage(error.message ?: "APK를 분석하지 못했습니다.")
                        .setPositiveButton("확인", null)
                        .show()
                }
            } finally {
                temp?.delete()
            }
        }
    }

    /**
     * Give Settings an immediate visual response before constructing its many controls.
     * The previous synchronous render built the entire long settings form on the tap
     * callback, so slower devices could appear to ignore the button.
     */
    private fun navigateToTab(tab: String) {
        if (tab != "settings") {
            showTab(tab)
            return
        }
        currentTab = tab
        val loadingRoot = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(bg)
            addView(android.widget.ProgressBar(this@MainActivity).apply {
                isIndeterminate = true
                indeterminateTintList = ColorStateList.valueOf(accent)
            }, LinearLayout.LayoutParams(dp(32), dp(32)))
            addView(TextView(this@MainActivity).apply {
                text = "설정을 여는 중…"
                textSize = 15f
                gravity = Gravity.CENTER
                setTextColor(white)
                setPadding(dp(24), dp(12), dp(24), dp(16))
            })
        }
        setContentView(loadingRoot)
        // Let Android draw the immediate loading state before constructing the
        // large settings hierarchy on the UI thread. A plain post() can run in
        // the same traversal and make the tap appear to have been ignored.
        loadingRoot.postDelayed({
            if (!isFinishing && currentTab == "settings" && loadingRoot.isAttachedToWindow) {
                showTab("settings")
            }
        }, 96L)
    }

    private fun showTab(
        tab: String,
        focusLicenseActivation: Boolean = false,
        focusLicenseManagement: Boolean = false,
        focusAppExclusions: Boolean = false
    ) {
        currentTab = tab
        getSharedPreferences(UI_STATE_PREFS, MODE_PRIVATE).edit()
            .putString(PREF_LAST_SELECTED_TAB, tab)
            .apply()
        focusLicenseActivationOnBuild = focusLicenseActivation && tab == "premium"
        focusLicenseManagementOnBuild = focusLicenseManagement && tab == "premium"
        premiumLicenseManagementSection = null
        focusAppExclusionsOnBuild = focusAppExclusions && tab == "settings"
        licenseKeyInput = null
        startButton = null
        protectionStatusText = null
        protectionStatusDetail = null
        protectionFeedback = null
        securityFilterSwitch = null
        androidAdsFilterSwitch = null
        securityFilterCheckBox = null
        androidAdsFilterCheckBox = null
        statsText = null
        recentText = null
        diagnosticText = null
        selfTestText = null
        upstreamTestText = null
        upstreamTestButton = null
        rulesFeedback = null
        filterStatusText = null
        filterUpdateButton = null
        homeFilterUpdateButton = null
        homeFilterStatusText = null
        appFilterFeedback = null
        appExclusionsSearchInput = null
        appExclusionsAppliedStatus = null
        compatibilityStatusText = null
        compatibilityAppsButton = null
        compatibilityPauseSwitch = null
        blockRateValue = null
        blockedCountValue = null
        queryCountValue = null
        adBlockedValue = null
        trackerBlockedValue = null
        savedDataValue = null
        activityChart = null
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg)
        }
        root.setOnApplyWindowInsetsListener { view, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                val bars = insets.getInsets(WindowInsets.Type.systemBars())
                view.setPadding(0, bars.top, 0, bars.bottom)
            } else {
                @Suppress("DEPRECATION")
                view.setPadding(0, insets.systemWindowInsetTop, 0, insets.systemWindowInsetBottom)
            }
            insets
        }
        val scroll = ScrollView(this).apply { isFillViewport = true }
        contentScrollView = scroll
        val screenWidthDp = resources.configuration.screenWidthDp.coerceAtLeast(1)
        val horizontalPadding = dp(ResponsiveLayoutPolicy.horizontalPaddingDp(screenWidthDp))
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            // Premium contains a long feature list; reserve enough scroll tail so the final card's status and CTA can clear the bottom navigation on compact screens.
            setPadding(horizontalPadding, dp(20), horizontalPadding, dp(if (tab == "premium") 160 else 24))
        }
        body.addView(header())
        settingsBackTarget(tab)?.let { target ->
            body.addView(settingsBackButton(target))
        }
        when (tab) {
            "home" -> buildHome(body)
            "protection" -> buildProtection(body)
            "rules" -> buildRules(body)
            "activity" -> buildActivity(body)
            "premium" -> buildPremium(body)
            "updates" -> buildUpdates(body)
            "settings-general" -> buildSettingsGeneral(body)
            "settings-support" -> buildSettingsSupport(body)
            "settings-info" -> buildSettingsInfo(body)
            "app-exclusions" -> {
                body.addView(text("앱 제외", 25f, white, true))
                body.addView(text("선택한 앱의 네트워크를 Guardian DNS 필터링에서 제외합니다.", 13f, muted, false).withTop(5))
                buildAppExclusions(body)
            }
            else -> buildSettings(body)
        }
        val usesNavigationRail = ResponsiveLayoutPolicy.usesNavigationRail(screenWidthDp)
        val contentWidth = ResponsiveLayoutPolicy.contentWidthPx(
            ResponsiveLayoutPolicy.contentAreaWidthDp(screenWidthDp),
            resources.displayMetrics.density
        )
        scroll.addView(
            body,
            FrameLayout.LayoutParams(
                contentWidth,
                if (tab == "settings") ViewGroup.LayoutParams.MATCH_PARENT else ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.CENTER_HORIZONTAL
            )
        )
        if (focusAppExclusionsOnBuild && tab == "settings") {
            window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            scroll.post {
                appExclusionsSearchInput?.let { input ->
                    val bounds = android.graphics.Rect()
                    input.getDrawingRect(bounds)
                    scroll.offsetDescendantRectToMyCoords(input, bounds)
                    scroll.smoothScrollTo(0, (bounds.top - dp(18)).coerceAtLeast(0))
                    input.requestFocus()
                    input.post {
                        val keyboard = getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
                        keyboard.showSoftInput(input, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
                    }
                }
                focusAppExclusionsOnBuild = false
            }
        }
        if (usesNavigationRail) {
            val workspace = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setBackgroundColor(bg)
            }
            workspace.addView(bottomNav(tab, asRail = true), LinearLayout.LayoutParams(dp(ResponsiveLayoutPolicy.NAVIGATION_RAIL_WIDTH_DP), -1))
            workspace.addView(scroll, LinearLayout.LayoutParams(0, -1, 1f))
            root.addView(workspace, LinearLayout.LayoutParams(-1, 0, 1f))
        } else {
            root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
            root.addView(bottomNav(tab))
        }
        setContentView(root)
        root.requestApplyInsets()
        if (focusLicenseActivationOnBuild && tab == "premium") {
            window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            val input = licenseKeyInput
            if (input == null) {
                android.util.Log.e("GuardianUI", "Premium license focus aborted: input was not created")
            } else {
                // Post from the actual EditText after setContentView. Its own queue
                // runs only after attachment, unlike a root-level layout observer
                // that can miss the first completed traversal during screen rebuild.
                input.post {
                    fun focusWhenReady(attempt: Int) {
                        if (!input.isAttachedToWindow || !input.isShown ||
                            input.width <= 0 || input.height <= 0
                        ) {
                            if (attempt < 12 && input.isAttachedToWindow) {
                                input.postDelayed({ focusWhenReady(attempt + 1) }, 100L)
                            } else {
                                android.util.Log.e(
                                    "GuardianUI",
                                    "Premium license focus aborted: input never became visible and laid out; " +
                                        "width=${input.width} height=${input.height} shown=${input.isShown} attached=${input.isAttachedToWindow}"
                                )
                            }
                            return
                        }

                        var ancestor: android.view.ViewParent? = input.parent
                        while (ancestor != null && ancestor !is ScrollView) {
                            ancestor = ancestor.parent
                        }
                        val targetScroll = ancestor as? ScrollView ?: scroll
                        val bounds = android.graphics.Rect(0, 0, input.width, input.height)
                        targetScroll.offsetDescendantRectToMyCoords(input, bounds)
                        val targetY = (bounds.bottom - targetScroll.height + dp(48)).coerceAtLeast(0)
                        android.util.Log.i(
                            "GuardianUI",
                            "Premium license input attached; scrollHeight=${targetScroll.height} " +
                                "inputTop=${bounds.top} inputBottom=${bounds.bottom} targetY=$targetY"
                        )
                        targetScroll.scrollTo(0, targetY)
                        input.isFocusableInTouchMode = true
                        input.requestFocus()
                        input.requestRectangleOnScreen(
                            android.graphics.Rect(0, 0, input.width, input.height),
                            true
                        )
                        targetScroll.postDelayed({
                            if (input.isAttachedToWindow && input.isShown) {
                                input.requestFocus()
                                val keyboard = getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
                                val shown = keyboard.showSoftInput(
                                    input,
                                    android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT
                                )
                                android.util.Log.i(
                                    "GuardianUI",
                                    "Premium license focus completed; scroll=${targetScroll.scrollY} " +
                                        "target=$targetY focused=${input.hasFocus()} keyboardRequested=$shown"
                                )
                                focusLicenseActivationOnBuild = false
                            } else {
                                android.util.Log.w("GuardianUI", "Premium license input detached before keyboard display")
                            }
                        }, 300L)
                    }
                    focusWhenReady(0)
                }
            }
        }
        refreshStatus()
    }


    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            val prefs = getSharedPreferences(GuardianVpnService.PREFS, MODE_PRIVATE)
            if (!prefs.getBoolean("notification_permission_requested", false)) {
                prefs.edit().putBoolean("notification_permission_requested", true).apply()
                requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 7101)
            }
        }
    }

    private fun header(): View {
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(16))
        }
        val companyMark = ImageView(this).apply {
            contentDescription = "주식회사 유진컨설팅 로고"
            scaleType = ImageView.ScaleType.FIT_CENTER
            // Cache one recolored wordmark per theme: the company name must
            // remain legible when users switch between light and dark surfaces.
            val cachedLogo = companyLogoBitmaps[guardianTheme] ?: run {
                val encoded = assets.open("eugene_consulting_logo.b64").bufferedReader().use { it.readText() }
                val bytes = Base64.decode(encoded, Base64.DEFAULT)
                val source = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                // Recolor only the Korean wordmark. Keep the symbol and English subtitle untouched.
                val adjusted = source.copy(android.graphics.Bitmap.Config.ARGB_8888, true)
                val wordmarkColor = GuardianThemePalette.companyWordmarkColor(guardianTheme)
                for (y in 0 until adjusted.height.coerceAtMost(90)) {
                    for (x in 125 until adjusted.width) {
                        val pixel = adjusted.getPixel(x, y)
                        val alpha = android.graphics.Color.alpha(pixel)
                        val red = android.graphics.Color.red(pixel)
                        val green = android.graphics.Color.green(pixel)
                        val blue = android.graphics.Color.blue(pixel)
                        if (alpha > 0 && red < 90 && green < 90 && blue < 180) {
                            adjusted.setPixel(x, y, android.graphics.Color.argb(
                                alpha,
                                android.graphics.Color.red(wordmarkColor),
                                android.graphics.Color.green(wordmarkColor),
                                android.graphics.Color.blue(wordmarkColor)
                            ))
                        }
                    }
                }
                adjusted
            }.also { companyLogoBitmaps[guardianTheme] = it }
            setImageBitmap(cachedLogo)
        }
        val guardianMark = ImageView(this).apply {
            contentDescription = "GUARDIAN 보호 로고"
            scaleType = ImageView.ScaleType.FIT_CENTER
            setImageResource(R.drawable.guardian_launcher_art)
        }
        wrap.addView(guardianMark, LinearLayout.LayoutParams(dp(46), dp(48)))
        val labels = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(5), 0, 0, 0)
        }
        labels.addView(text("GUARDIAN", 17f, white, true))
        labels.addView(text("AD BLOCK", 8f, muted, true))
        wrap.addView(labels, LinearLayout.LayoutParams(0, -2, 1f))
        val headerSpacer = View(this)
        wrap.addView(headerSpacer, LinearLayout.LayoutParams(0, 1, 1f))
        wrap.addView(companyMark, LinearLayout.LayoutParams(dp(124), dp(42)))
        return wrap
    }

    private fun buildHome(body: LinearLayout) {
        val homeBg = panel
        val homePanel = panel2
        val homeGreen = if (guardianTheme == GuardianTheme.GUARDIAN) Color.rgb(105, 179, 132) else accent
        val homeOrange = if (guardianTheme == GuardianTheme.GUARDIAN) Color.rgb(244, 116, 74) else red
        val wideDashboard = ResponsiveLayoutPolicy.usesTwoColumnDashboard(resources.configuration.screenWidthDp)

        body.addView(text("보호 대시보드", 24f, white, true))
        body.addView(text("기기의 DNS 연결과 차단 활동을 한눈에 확인합니다.", 12f, muted, false).withTop(4))

        val hero = card(homeBg, 22).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(20))
            background = if (guardianTheme == GuardianTheme.GUARDIAN) {
                GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    intArrayOf(Color.rgb(22, 38, 56), Color.rgb(34, 48, 64))
                ).apply {
                    cornerRadius = dp(22).toFloat()
                    setStroke(dp(1), Color.rgb(65, 91, 116))
                }
            } else {
                shape(panel2, 22).apply { setStroke(dp(1), inputStroke) }
            }
        }
        val brandRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        brandRow.addView(text("GUARDIAN", 17f, white, true), LinearLayout.LayoutParams(0, -2, 1f))
        brandRow.addView(text("SYSTEM-WIDE DNS PROTECTION", 9f, homeGreen, true))
        hero.addView(brandRow)

        statusDot = text("●  보호 꺼짐", 11f, homeOrange, true).apply {
            gravity = Gravity.START
            setPadding(0, dp(16), 0, dp(5))
        }
        hero.addView(statusDot)
        statusTitle = text("보호 상태 확인 중", 23f, white, true).apply { gravity = Gravity.START }
        hero.addView(statusTitle)
        status = text("", 13f, muted, false).apply {
            gravity = Gravity.START
            setPadding(0, dp(8), 0, dp(18))
        }
        hero.addView(status)

        val power = Button(this).apply {
            text = "▶  보호 시작"
            isAllCaps = false
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.02f
            setTextColor(Color.rgb(8, 30, 25))
            setPadding(dp(18), dp(8), dp(18), dp(8))
            minHeight = dp(66)
            elevation = dp(7).toFloat()
            background = protectionActionBackground(active = false)
            contentDescription = "DNS 보호 시작 또는 중지"
            setOnClickListener { onHomeProtectionButtonTapped() }
        }
        startButton = power
        hero.addView(power, LinearLayout.LayoutParams(-1, dp(58)))
        body.addView(hero.withTop(18))

        val metrics = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        blockRateValue = text("0%", 22f, homeGreen, true)
        blockedCountValue = text("0", 22f, homeOrange, true)
        queryCountValue = text("0", 22f, white, true)
        metrics.addView(metricCard("차단률", blockRateValue!!, homeGreen), LinearLayout.LayoutParams(0, dp(104), 1f))
        metrics.addView(space(8), LinearLayout.LayoutParams(dp(8), 1))
        metrics.addView(metricCard("차단된 질의", blockedCountValue!!, homeOrange), LinearLayout.LayoutParams(0, dp(104), 1f))
        metrics.addView(space(8), LinearLayout.LayoutParams(dp(8), 1))
        metrics.addView(metricCard("전체 DNS", queryCountValue!!, white), LinearLayout.LayoutParams(0, dp(104), 1f))
        body.addView(metrics.withTop(16))

        val savedDataCard = card(homePanel, 14).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(15), dp(12), dp(15), dp(12))
            addView(text("예상 절약 데이터", 12f, muted, true))
            homeSavedDataValue = text(
                estimatedSavedDataLabel(getSharedPreferences(GuardianVpnService.PREFS, MODE_PRIVATE)
                    .getLong(GuardianVpnService.KEY_DNS_BLOCKED, 0L)),
                20f, homeGreen, true
            ).withTop(5) as TextView
            addView(homeSavedDataValue!!)
            addView(text(
                "차단된 DNS 질의당 24KB를 가정한 추정치이며, 실제 절약량을 측정한 값은 아닙니다.",
                10f, muted, false
            ).withTop(4))
        }
        body.addView(savedDataCard.withTop(10))

        val versionName = try {
            if (Build.VERSION.SDK_INT >= 33) {
                packageManager.getPackageInfo(packageName, android.content.pm.PackageManager.PackageInfoFlags.of(0)).versionName
            } else {
                @Suppress("DEPRECATION")
                packageManager.getPackageInfo(packageName, 0).versionName
            }
        } catch (_: Exception) { "확인 불가" }
        body.addView(card(homePanel, 16).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(15), dp(16), dp(15))
            addView(text("설치 버전", 15f, white, true))
            addView(text("설치된 앱 버전  $versionName", 12f, homeGreen, true).withTop(9))
        }.withTop(14))

        val columns = LinearLayout(this).apply {
            orientation = if (wideDashboard) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            gravity = Gravity.TOP
        }
        val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        left.addView(card(homePanel, 16).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(15), dp(14), dp(15), dp(14))
            addView(text("실시간 DNS 통계", 14f, white, true))
            statsText = text("질의 0 · 차단 0 · 전달 0 · 실패 0", 12f, homeGreen, true).withTop(9) as TextView
            addView(statsText)
            recentText = text("아직 기록된 DNS 활동이 없습니다.", 11f, muted, false).withTop(8) as TextView
            addView(recentText)
        })
        val right = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        right.addView(card(homePanel, 16).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(15), dp(14), dp(15), dp(14))
            addView(text("보호 범위", 14f, white, true))
            addView(text("IPv4 / IPv6 · UDP/53 + TCP/53 DNS", 12f, muted, false).withTop(8))
            addView(text("Guardian 자체 DNS는 DoT/DoH 암호화 전송을 지원합니다. 다른 앱이 자체 암호화 DNS(DoH·DoT)를 사용하면 요청한 도메인을 확인할 수 없습니다.", 11f, muted, false).withTop(6))
        })
        val privateDns = privateDnsCompatibilityStatus()
        right.addView(card(homePanel, 14).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            addView(text("ANDROID 비공개 DNS", 10f, muted, true))
            addView(text(privateDns.first, 11f, privateDns.second, false).withTop(6))
        }.withTop(10))
        left.addView(card(homePanel, 16).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(15), dp(14), dp(15), dp(14))
            addView(text("DNS 필터 엔진", 14f, white, true))
            addView(text("광고·추적 도메인 필터와 사용자 차단·허용 규칙을 관리합니다.", 11f, muted, false).withTop(7))
            homeFilterStatusText = text(filterStatusDescription(), 10f, muted, false).withTop(8) as TextView
            addView(homeFilterStatusText!!)
            homeFilterUpdateButton = Button(this@MainActivity).apply {
                text = if (filterUpdateRunning.get()) "필터 다운로드 및 검증 중…" else "필터 목록 업데이트"
                isAllCaps = false
                setTextColor(bg)
                background = shape(accent, 12)
                isEnabled = !filterUpdateRunning.get()
                contentDescription = "필터 목록 업데이트"
                setOnClickListener { startFilterUpdate() }
            }
            addView(homeFilterUpdateButton!!, LinearLayout.LayoutParams(-1, dp(42)).apply {
                topMargin = dp(10)
            })
        }.withTop(10))
        if (wideDashboard) {
            columns.addView(left, LinearLayout.LayoutParams(0, -2, 1f))
            columns.addView(space(12), LinearLayout.LayoutParams(dp(12), 1))
            columns.addView(right, LinearLayout.LayoutParams(0, -2, 1f))
        } else {
            columns.addView(left, LinearLayout.LayoutParams(-1, -2))
            columns.addView(right, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        }
        body.addView(columns.withTop(14))
    }

    private fun buildActivity(body: LinearLayout) {
        body.addView(text("활동 및 통계", 25f, white, true))
        body.addView(text("VPN DNS 엔진이 실제 처리한 요청만 기록합니다.", 13f, muted, false).withTop(5))
        val prefs = getSharedPreferences(GuardianVpnService.PREFS, MODE_PRIVATE)
        val summary = card(panel, 16).apply {
            setPadding(dp(15), dp(15), dp(15), dp(15))
            addView(text("실시간 DNS 통계", 14f, white, true))
            statsText = text(
                "질의 ${DnsStatsNumberFormatter.format(prefs.getLong(GuardianVpnService.KEY_DNS_QUERIES, 0L))} · 차단 ${DnsStatsNumberFormatter.format(prefs.getLong(GuardianVpnService.KEY_DNS_BLOCKED, 0L))} · 전달 ${DnsStatsNumberFormatter.format(prefs.getLong(GuardianVpnService.KEY_DNS_FORWARDED, 0L))} · 실패 ${DnsStatsNumberFormatter.format(prefs.getLong(GuardianVpnService.KEY_DNS_FAILED, 0L))} · 무시 ${DnsStatsNumberFormatter.format(prefs.getLong(GuardianVpnService.KEY_DNS_IGNORED, 0L))}",
                12f, accent, true
            ).withTop(10) as TextView
            addView(statsText!!)
        }
        body.addView(summary.withTop(18))

        val chartCard = card(panel, 16).apply {
            setPadding(dp(15), dp(15), dp(15), dp(15))
            addView(text("차단 활동 그래프", 14f, white, true))
            activityChart = ActivityStatsChart()
            addView(activityChart, LinearLayout.LayoutParams(-1, dp(178)).apply { topMargin = dp(12) })
            addView(text("예상 절약 데이터", 11f, muted, false).withTop(14))
            addView(text(
                "차단된 DNS 질의당 24KB를 가정한 추정치이며, 실제 절약량을 측정한 값은 아닙니다.",
                10f, muted, false
            ).withTop(3))
            savedDataValue = text(estimatedSavedDataLabel(prefs.getLong(GuardianVpnService.KEY_DNS_BLOCKED, 0L)), 18f, accent, true).withTop(4) as TextView
            addView(savedDataValue!!)
        }
        body.addView(chartCard.withTop(12))
        body.addView(Button(this).apply {
            text = "DNS 규칙 엔진 테스트"
            isAllCaps = false
            setTextColor(bg)
            background = shape(accent, 12)
            setOnClickListener { runDnsSelfTest() }
        }, LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(10) })
        selfTestText = text("VPN 내부 규칙 엔진을 검사합니다. 실기기 네트워크 경로 검증은 별도입니다.", 11f, muted, false).withTop(8) as TextView
        body.addView(selfTestText!!)
        upstreamTestButton = Button(this).apply {
            text = "업스트림 연결 테스트"
            isAllCaps = false
            setTextColor(bg)
            background = shape(accent, 12)
            setOnClickListener {
                isEnabled = false
                text = "연결 확인 중..."
                upstreamTestText?.text = "선택한 DNS 서버와 전송 방식으로 실제 질의를 보내 연결을 확인합니다."
                try {
                    startService(Intent(this@MainActivity, GuardianVpnService::class.java)
                        .setAction(GuardianVpnService.ACTION_TEST_UPSTREAM))
                } catch (e: Exception) {
                    isEnabled = true
                    text = "업스트림 연결 테스트"
                    upstreamTestText?.text = "테스트 시작 실패: " + e.javaClass.simpleName
                }
            }
        }
        body.addView(upstreamTestButton!!, LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(14) })
        upstreamTestText = text(upstreamTestDescription(), 11f, muted, false).withTop(8) as TextView
        body.addView(upstreamTestText!!)
        body.addView(Button(this).apply {
            text = "차단 기록 초기화"
            isAllCaps = false
            setTextColor(white)
            background = shape(panel2, 12)
            setOnClickListener {
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("차단 기록을 초기화할까요?")
                    .setMessage("DNS 질의·차단 통계와 최근 요청 기록이 이 기기에서 삭제됩니다. 이 작업은 되돌릴 수 없습니다.")
                    .setNegativeButton("취소", null)
                    .setPositiveButton("초기화") { _, _ ->
                        prefs.edit()
                            .putLong(GuardianVpnService.KEY_DNS_QUERIES, 0L)
                            .putLong(GuardianVpnService.KEY_DNS_BLOCKED, 0L)
                            .putLong(GuardianVpnService.KEY_DNS_FORWARDED, 0L)
                            .putLong(GuardianVpnService.KEY_DNS_FAILED, 0L)
                            .putLong(GuardianVpnService.KEY_DNS_IGNORED, 0L)
                            .putLong(GuardianVpnService.KEY_DNS_AD_BLOCKED, 0L)
                            .putLong(GuardianVpnService.KEY_DNS_TRACKER_BLOCKED, 0L)
                            .putLong(GuardianVpnService.KEY_DNS_OTHER_BLOCKED, 0L)
                            .putLong(GuardianVpnService.KEY_DNS_OTHER_MALWARE_PHISHING_BLOCKED, 0L)
                            .putLong(GuardianVpnService.KEY_DNS_OTHER_CRYPTOMINING_BLOCKED, 0L)
                            .putLong(GuardianVpnService.KEY_DNS_OTHER_TELEMETRY_BLOCKED, 0L)
                            .putLong(GuardianVpnService.KEY_DNS_OTHER_MISC_BLOCKED, 0L)
                            .putLong(GuardianVpnService.KEY_DNS_ANALYTICS_BLOCKED, 0L)
                            .putLong(GuardianVpnService.KEY_DNS_TELEMETRY_BLOCKED, 0L)
                            .putLong(GuardianVpnService.KEY_DNS_FINGERPRINTING_BLOCKED, 0L)
                            .putLong(GuardianVpnService.KEY_DNS_SOCIAL_BLOCKED, 0L)
                            .putString(GuardianVpnService.KEY_DNS_RECENT, "")
                            .putString(GuardianVpnService.KEY_DNS_DIAGNOSTIC, "")
                            .apply()
                        refreshStatus()
                        Toast.makeText(this@MainActivity, "차단 기록을 초기화했습니다.", Toast.LENGTH_SHORT).show()
                    }
                    .show()
            }
        }, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(10) })
        body.addView(text("최근 DNS 요청", 18f, white, true).withTop(24))
        recentText = text(
            DnsRecentEventLog.display(prefs.getString(GuardianVpnService.KEY_DNS_RECENT, null))
                .ifBlank { "아직 DNS 요청 기록이 없습니다. 보호를 시작한 뒤 앱이나 웹사이트를 이용해 주세요." },
            12f, muted, false
        ).withTop(10) as TextView
        body.addView(card(panel, 16).apply {
            setPadding(dp(15), dp(15), dp(15), dp(15))
            addView(recentText!!)
        }.withTop(10))
        diagnosticText = text(
            "마지막 패킷 진단: ${prefs.getString(GuardianVpnService.KEY_DNS_DIAGNOSTIC, "아직 기록 없음")}",
            11f, muted, false
        ).withTop(12) as TextView
        body.addView(diagnosticText!!)
        body.addView(Button(this).apply {
            text = "개인정보 제외 진단 정보 복사"
            isAllCaps = false
            setTextColor(white)
            background = shape(panel2, 12)
            setOnClickListener { copySupportDiagnostics(this) }
        }, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(14) })
        body.addView(text("진단 보고서에는 필터 파일/캐시 상태와 앱 환경만 포함됩니다. 최근 방문 도메인, 사용자 규칙, 라이선스 비밀값은 복사하지 않습니다.", 10f, muted, false).withTop(7))
        body.addView(text("이 화면은 DNS 암호화 또는 VPN 우회 트래픽을 집계하지 않습니다.", 11f, muted, false).withTop(14))
    }

    private fun copySupportDiagnostics(button: Button) {
        button.isEnabled = false
        button.text = "진단 정보 준비 중..."
        thread(name = "guardian-support-diagnostics") {
            val prefs = getSharedPreferences(GuardianVpnService.PREFS, MODE_PRIVATE)
            fun cacheBytes(name: String): Long = File(filesDir, name)
                .takeIf { it.isFile && it.length() > 0L }
                ?.length() ?: 0L
            var assetBytes = -1L
            val assetAvailable = try {
                assetBytes = assets.open("filter_rules.txt").use { input ->
                    var total = 0L
                    val buffer = ByteArray(4096)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                    }
                    total
                }
                assetBytes > 0L
            } catch (_: Exception) {
                false
            } catch (_: LinkageError) {
                false
            }
            val nativeLibraryDirectory = File(applicationInfo.nativeLibraryDir)
            val nativeLibraryFiles = try {
                nativeLibraryDirectory.listFiles()
                    ?.filter { it.isFile && it.name.matches(Regex("lib[A-Za-z0-9_+.-]+\\.so")) }
                    ?.map { it.name }
                    .orEmpty()
            } catch (_: SecurityException) {
                emptyList()
            }
            val nativeLibraryDirectoryReadable = nativeLibraryDirectory.isDirectory &&
                nativeLibraryDirectory.canRead()
            val selectedProfile = try {
                FilterListManager.selectedProfile(this).key
            } catch (_: Exception) {
                "unknown"
            }
            val cachedProfile = try {
                FilterListManager.cachedProfile(this).key
            } catch (_: Exception) {
                null
            }
            val baseCacheReady = runCatching { FilterListManager.hasCachedList(this) }.getOrNull()
            val securityEnabled = prefs.getBoolean(FilterListManager.KEY_SECURITY_ENABLED, false)
            val androidAdsEnabled = prefs.getBoolean(FilterListManager.KEY_ANDROID_ADS_ENABLED, false)
            val securityCacheReady = runCatching { FilterListManager.hasCachedSecurityList(this) }.getOrNull()
            val androidAdsCacheReady = runCatching { FilterListManager.hasCachedAndroidAdsList(this) }.getOrNull()
            val intervalMs = FilterUpdateScheduler.normalizeInterval(
                prefs.getLong(FilterListManager.KEY_UPDATE_INTERVAL_MS, FilterUpdateScheduler.DEFAULT_INTERVAL_MS)
            )
            val report = ProtectionDiagnostics.supportReport(
                appVersion = BuildConfig.VERSION_NAME,
                androidRelease = Build.VERSION.RELEASE ?: "unknown",
                apiLevel = Build.VERSION.SDK_INT,
                protectionActive = ProtectionState.isActive(
                    prefs.getBoolean(GuardianVpnService.KEY_ACTIVE, false),
                    GuardianVpnService.isTunnelActive()
                ),
                bundledRuleAssetAvailable = assetAvailable,
                selectedProfile = selectedProfile,
                baseCacheBytes = cacheBytes("adguard_dns_filter.txt"),
                securityFilterEnabled = securityEnabled,
                securityCacheBytes = cacheBytes("hagezi_threat_intelligence.txt"),
                androidAdsFilterEnabled = androidAdsEnabled,
                androidAdsCacheBytes = cacheBytes("awavenue_android_ads.txt"),
                autoUpdateEnabled = prefs.getBoolean(FilterListManager.KEY_AUTO_UPDATE, true),
                updateIntervalHours = intervalMs / 3_600_000L,
                hasBaseUpdateTimestamp = FilterListManager.lastUpdatedAt(this) > 0L,
                signedFilterDeliveryConfigured = FilterDistributionSettings.requiresSignedDelivery(
                    FilterDistributionSettings.configuredBaseUrl(this),
                    BuildConfig.FILTER_MANIFEST_PUBLIC_KEY
                ),
                licenseApiConfigured = BuildConfig.LICENSE_API_BASE_URL.isNotBlank() &&
                    BuildConfig.LICENSE_PUBLIC_KEY.isNotBlank(),
                filterUpdateErrorPresent = listOf(
                    FilterListManager.KEY_LAST_ERROR,
                    FilterListManager.KEY_SECURITY_LAST_ERROR,
                    FilterListManager.KEY_ANDROID_ADS_LAST_ERROR
                ).any { !prefs.getString(it, null).isNullOrBlank() },
                lastServiceStatus = prefs.getString(GuardianVpnService.KEY_STATUS, null),
                lastStartupTrace = prefs.getString(GuardianVpnService.KEY_STARTUP_TRACE, null),
                bundledRuleAssetBytes = assetBytes,
                nativeLibraryDirectoryReadable = nativeLibraryDirectoryReadable,
                nativeLibraryNames = nativeLibraryFiles,
                supportedAbis = Build.SUPPORTED_ABIS.toList(),
                baseCacheReady = baseCacheReady,
                cachedProfile = cachedProfile,
                cachedRuleCount = FilterListManager.cachedBlockCount(this),
                securityCacheReady = securityCacheReady,
                securityRuleCount = FilterListManager.cachedSecurityBlockCount(this),
                androidAdsCacheReady = androidAdsCacheReady,
                androidAdsRuleCount = FilterListManager.cachedAndroidAdsBlockCount(this),
                filterReadiness = prefs.getString(GuardianVpnService.KEY_FILTER_READINESS, null)
            )
            runOnUiThread {
                try {
                    val clipboard = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Guardian diagnostics", report))
                    android.widget.Toast.makeText(this, "개인정보를 제외한 진단 정보를 복사했습니다.", android.widget.Toast.LENGTH_SHORT).show()
                } catch (error: Exception) {
                    android.widget.Toast.makeText(this, "진단 정보 복사 실패: ${error.javaClass.simpleName}", android.widget.Toast.LENGTH_LONG).show()
                } finally {
                    button.isEnabled = true
                    button.text = "개인정보 제외 진단 정보 복사"
                }
            }
        }
    }

    private fun upstreamTestDescription(): String {
        val prefs = getSharedPreferences(GuardianVpnService.PREFS, MODE_PRIVATE)
        val testedAt = prefs.getLong(GuardianVpnService.KEY_UPSTREAM_TEST_AT, 0L)
        if (testedAt <= 0L) return "선택한 DNS 서버와 전송 방식으로 실제 질의를 보내 연결을 확인합니다."
        val success = prefs.getBoolean(GuardianVpnService.KEY_UPSTREAM_TEST_SUCCESS, false)
        val latency = prefs.getLong(GuardianVpnService.KEY_UPSTREAM_TEST_LATENCY_MS, 0L)
        val transport = when (prefs.getString(GuardianVpnService.KEY_UPSTREAM_TEST_TRANSPORT, "udp")) {
            "tcp" -> "TCP/53"
            "dot" -> "DNS-over-TLS/853"
            "doh" -> "DNS-over-HTTPS/443"
            else -> "UDP/53"
        }
        val time = SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault()).format(Date(testedAt))
        return if (success) "연결 성공 · $transport · " + latency + "ms · $time"
        else "연결 실패 · $transport · 서버 주소, 네트워크 또는 TLS 호스트 설정을 확인하세요 · $time"
    }

    private fun privateDnsMode(): String? {
        if (Build.VERSION.SDK_INT < 28) return null
        return android.provider.Settings.Global.getString(
            contentResolver, "private_dns_mode"
        )?.lowercase(Locale.ROOT)
    }

    private fun privateDnsCompatibilityStatus(): Pair<String, Int> {
        if (Build.VERSION.SDK_INT < 28) {
            return "Android 비공개 DNS 상태 확인은 Android 9 이상에서 지원됩니다." to muted
        }
        val mode = privateDnsMode()
        val provider = android.provider.Settings.Global.getString(
            contentResolver, "private_dns_specifier"
        )?.takeIf { it.isNotBlank() }
        return when (mode) {
            "off" -> "비공개 DNS 꺼짐 — Guardian 시스템 DNS 필터링에 적합한 상태입니다." to accent
            "opportunistic" -> "비공개 DNS 자동 모드입니다. 네트워크에 따라 암호화 DNS가 Guardian 필터를 우회할 수 있습니다. 차단이 누락되면 Android 설정에서 비공개 DNS를 '사용 안 함'으로 변경해 주세요." to Color.rgb(238, 176, 82)
            "hostname" -> ("비공개 DNS 공급자" + (provider?.let { " ($it)" } ?: "") + "가 지정되어 있습니다. DoT/853 요청이 Guardian 필터를 우회할 수 있습니다. 완전한 DNS 필터링을 원하시면 Android 설정에서 비공개 DNS를 '사용 안 함'으로 변경해 주세요.") to red
            else -> "비공개 DNS 상태를 확인할 수 없습니다. DNS 차단이 작동하지 않으면 Android 비공개 DNS 설정을 확인해 주세요." to muted
        }
    }

    private fun buildProtection(body: LinearLayout) {
        val prefs = getSharedPreferences(GuardianVpnService.PREFS, MODE_PRIVATE)
        val active = ProtectionState.isActive(
            prefs.getBoolean(GuardianVpnService.KEY_ACTIVE, false),
            GuardianVpnService.isTunnelActive()
        )
        body.addView(text("보호 설정", 25f, white, true))
        body.addView(text("실시간 DNS 보호와 주요 차단 기능을 한곳에서 관리합니다.", 13f, muted, false).withTop(5))

        val control = card(panel, 20).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(18))
            addView(text("GUARDIAN PROTECTION", 10f, accent, true))
            protectionStatusText = text(
                if (active) "보호가 실행 중입니다" else "보호가 꺼져 있습니다",
                21f, white, true
            ).withTop(12) as TextView
            addView(protectionStatusText!!)
            protectionStatusDetail = text(
                ProtectionDiagnostics.statusDetail(
                    active,
                    prefs.getLong(GuardianVpnService.KEY_DNS_QUERIES, 0L),
                    prefs.getLong(GuardianVpnService.KEY_DNS_BLOCKED, 0L),
                    prefs.getLong(GuardianVpnService.KEY_DNS_FORWARDED, 0L),
                    prefs.getLong(GuardianVpnService.KEY_DNS_FAILED, 0L),
                    privateDnsMode()
                ),
                12f, muted, false
            ).withTop(6) as TextView
            addView(protectionStatusDetail!!)
            val privateDns = privateDnsCompatibilityStatus()
            addView(text(privateDns.first, 11f, privateDns.second, false).withTop(10))
            addView(Button(this@MainActivity).apply {
                text = "최근 오류 내용 복사"
                isAllCaps = false
                setTextColor(white)
                background = shape(panel2, 11)
                setOnClickListener {
                    val currentStatus = prefs.getString(GuardianVpnService.KEY_STATUS, "최근 오류 기록 없음").orEmpty()
                    val startupTrace = prefs.getString(GuardianVpnService.KEY_STARTUP_TRACE, "기록 없음").orEmpty()
                    val filterError = prefs.getString(FilterListManager.KEY_LAST_ERROR, "최근 필터 오류 기록 없음").orEmpty()
                    val report = buildString {
                        appendLine("Guardian AdBlock 오류")
                        appendLine("앱 버전: ${BuildConfig.VERSION_NAME}")
                        appendLine("보호 상태/최근 오류: $currentStatus")
                        appendLine("보호 오류 호출 경로: $startupTrace")
                        appendLine("최근 필터 업데이트 오류 코드: $filterError")
                    }
                    try {
                        val clipboard = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Guardian protection error", report))
                        Toast.makeText(this@MainActivity, "최근 오류 내용과 호출 경로를 복사했습니다.", Toast.LENGTH_SHORT).show()
                    } catch (copyError: Exception) {
                        Toast.makeText(this@MainActivity, "오류 복사 실패: ${copyError.javaClass.simpleName}", Toast.LENGTH_LONG).show()
                    }
                }
            }, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(12) })
            addView(text(
                "보호 시작과 중지는 홈 화면의 단일 제어 버튼에서 실행합니다.",
                11f, muted, false
            ).withTop(14))
        }
        body.addView(control.withTop(18))

        body.addView(text("보호 기능", 18f, white, true).withTop(24))
        body.addView(text("필터 기능을 켜거나 끄고 업데이트 정책을 조정합니다.", 12f, muted, false).withTop(4))

        val feedback = text("변경한 필터 옵션은 현재 보호 상태에 맞춰 적용됩니다.", 11f, muted, false).withTop(8) as TextView
        protectionFeedback = feedback

        body.addView(buildFilterUpdatePreferenceCard(prefs, feedback).withTop(10))
        body.addView(buildFilterNotificationSettingsCard(prefs).withTop(10))

        val securitySwitch = protectionSwitchCard(
            "의심·추적 도메인 차단",
            "Steven Black의 개별 hosts 목록으로 의심 도메인과 추적 주소를 차단합니다. 악성 여부를 보증하는 위협 인텔리전스 목록은 아닙니다. 서명 배포 서버에 승인된 원본이 게시되어야 적용됩니다.",
            prefs.getBoolean(FilterListManager.KEY_SECURITY_ENABLED, false),
            onToggleCreated = {
                securityFilterSwitch = it
                it.isEnabled = true
            }
        ) { checked ->
            if (syncingFilterOptions) return@protectionSwitchCard
            prefs.edit().putBoolean(FilterListManager.KEY_SECURITY_ENABLED, checked)
                .putBoolean("security_filter_user_choice_v1", true).apply()
            if (checked && !FilterListManager.hasCachedSecurityList(this)) {
                feedback.text = "의심·추적 도메인 목록을 다운로드합니다."
                startFilterUpdate()
            } else {
                reloadProtectionRulesIfActive(prefs)
                feedback.text = if (checked) "의심·추적 도메인 필터를 활성화했습니다." else "의심·추적 도메인 필터를 비활성화했습니다."
            }
        }
        body.addView(securitySwitch.withTop(8))

        body.addView(protectionSwitchCard(
            "Android 앱 광고 SDK 필터",
            "AWAvenue 목록으로 알려진 앱 광고 SDK 도메인을 추가 차단합니다. 서명 배포 서버에 승인된 원본이 게시되어야 적용됩니다. 모든 앱 내부 광고를 제거하는 기능은 아닙니다.",
            prefs.getBoolean(FilterListManager.KEY_ANDROID_ADS_ENABLED, false),
            onToggleCreated = {
                androidAdsFilterSwitch = it
                it.isEnabled = true
            }
        ) { checked ->
            if (syncingFilterOptions) return@protectionSwitchCard
            prefs.edit().putBoolean(FilterListManager.KEY_ANDROID_ADS_ENABLED, checked).putBoolean("android_ads_filter_user_choice_v1", true).apply()
            if (checked && !FilterListManager.hasCachedAndroidAdsList(this)) {
                feedback.text = "Android 광고 SDK 목록을 다운로드합니다."
                startFilterUpdate()
            } else {
                reloadProtectionRulesIfActive(prefs)
                feedback.text = if (checked) "앱 광고 SDK 필터를 활성화했습니다." else "앱 광고 SDK 필터를 비활성화했습니다."
            }
        }.withTop(8))

        body.addView(protectionSwitchCard(
            "공용 DNS 직접 포착 · 고급",
            "Cloudflare·Google·Quad9 등 공개 DNS 서버 IP를 포착합니다. 같은 IP로 가는 비DNS 연결에도 영향을 줄 수 있어 기본값은 꺼져 있습니다.",
            prefs.getBoolean(GuardianVpnService.KEY_DIRECT_DNS_CAPTURE, GuardianVpnService.DEFAULT_DIRECT_DNS_CAPTURE)
        ) { checked ->
            prefs.edit().putBoolean(GuardianVpnService.KEY_DIRECT_DNS_CAPTURE, checked).apply()
            feedback.text = if (checked) {
                "고급 DNS 포착 설정을 저장했습니다. 보호를 중지한 뒤 다시 시작해야 적용됩니다."
            } else {
                "시스템 가상 DNS만 포착하도록 설정했습니다. 보호를 중지한 뒤 다시 시작해야 적용됩니다."
            }
        }.withTop(8))
        body.addView(feedback)

        val profile = FilterListManager.selectedProfile(this)
        body.addView(card(panel, 16).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(15), dp(15), dp(15), dp(15))
            addView(text("현재 필터 프로필", 11f, muted, true))
            addView(text(profile.label, 15f, white, true).withTop(6))
            addView(text(filterStatusDescription(), 11f, muted, false).withTop(6))
            addView(text(
                "필터 규칙과 앱별 보호 제외는 하단 메뉴에서 각각 관리합니다.",
                11f, muted, false
            ).withTop(12))
        }.withTop(18))

        body.addView(text("현재 보호 범위", 18f, white, true).withTop(24))
        body.addView(infoRow(
            DnsProtectionScopeUiPolicy.GUARDIAN_UPSTREAM_TITLE,
            DnsProtectionScopeUiPolicy.GUARDIAN_UPSTREAM_DESCRIPTION,
            DnsProtectionScopeUiPolicy.GUARDIAN_UPSTREAM_STATUS,
            accent
        ))
        body.addView(infoRow(
            DnsProtectionScopeUiPolicy.OTHER_APP_DIRECT_TITLE,
            DnsProtectionScopeUiPolicy.OTHER_APP_DIRECT_DESCRIPTION,
            DnsProtectionScopeUiPolicy.OTHER_APP_DIRECT_STATUS,
            red
        ))
        body.addView(text(
            "이유: 다른 앱이 DoH(HTTPS) 또는 DoT(TLS)를 사용하면 DNS 요청 내용이 암호화됩니다. Guardian은 다른 앱의 암호화 통신을 중간에서 복호화하거나 인증서를 가로채지 않으므로 해당 앱이 요청한 도메인을 확인할 수 없습니다. 이는 앱 보안과 개인정보 보호를 위한 설계입니다. Guardian 자체 DNS는 DoH/DoT로 암호화해 안전하게 전송할 수 있습니다.",
            11f, muted, false
        ).withTop(6))
        body.addView(text(
            "DNS 이외의 네트워크 트래픽은 중계하지 않습니다. IPv6 확장 헤더와 IP 조각화, HTTPS 내부 광고 요소, 앱에 직접 내장된 광고 콘텐츠는 필터링하지 못할 수 있습니다.",
            11f, muted, false
        ).withTop(8))
    }

    private fun buildFilterNotificationSettingsCard(
        prefs: android.content.SharedPreferences
    ): View {
        val card = card(panel, 20).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(16), dp(18), dp(16))
        }
        card.addView(text("필터 업데이트 알림", 16f, white, true))
        card.addView(text(
            "실제로 필터 갱신이 완료되거나 실패했을 때 알려드립니다.",
            12f, muted, false
        ).withTop(5))
        fun addOption(title: String, description: String, key: String, defaultValue: Boolean) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val copy = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            copy.addView(text(title, 14f, white, true))
            copy.addView(text(description, 11f, muted, false).withTop(3))
            row.addView(copy, LinearLayout.LayoutParams(0, -2, 1f))
            val toggle = Switch(this).apply {
                isChecked = prefs.getBoolean(key, defaultValue)
                contentDescription = title
                setOnCheckedChangeListener { _, checked ->
                    prefs.edit().putBoolean(key, checked).apply()
                }
            }
            row.addView(toggle, LinearLayout.LayoutParams(dp(64), dp(46)))
            card.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        }
        addOption("업데이트 실패 알림", "필터 갱신에 실패하면 알림을 표시합니다.", GuardianEventNotifications.KEY_FILTER_FAILURE, true)
        addOption("업데이트 완료 알림", "새 필터가 실제로 적용된 경우에만 알립니다.", GuardianEventNotifications.KEY_FILTER_SUCCESS, GuardianEventNotifications.DEFAULT_FILTER_SUCCESS_NOTIFICATION_ENABLED)
        return card
    }

    private fun buildFilterUpdatePreferenceCard(
        prefs: android.content.SharedPreferences,
        feedback: TextView
    ): View {
        val card = card(panel, 20).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(16), dp(18), dp(16))
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val copy = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        copy.addView(text("필터 자동 업데이트", 16f, white, true))
        copy.addView(text(
            "켜면 매일 지정한 시간대에 새 필터를 확인합니다. 끄면 필요할 때 직접 업데이트합니다.",
            12f, muted, false
        ).withTop(5))
        row.addView(copy, LinearLayout.LayoutParams(0, -2, 1f))
        val enabled = Switch(this).apply {
            isChecked = prefs.getBoolean(FilterListManager.KEY_AUTO_UPDATE, true)
            val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
            thumbTintList = ColorStateList(states, intArrayOf(accent, muted))
            trackTintList = ColorStateList(states, intArrayOf(Color.rgb(38, 112, 92), Color.rgb(78, 91, 112)))
            contentDescription = "필터 자동 업데이트"
        }
        row.addView(enabled, LinearLayout.LayoutParams(dp(64), dp(46)))
        card.addView(row)
        val scheduleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = shape(inputSurface, 14).apply { setStroke(dp(1), inputStroke) }
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        val scheduleCopy = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scheduleCopy.addView(text("자동 업데이트 시간", 13f, white, true))
        var selectedHour = prefs.getInt(FilterUpdateScheduler.KEY_UPDATE_HOUR, 5).coerceIn(0, 23)
        var selectedMinute = prefs.getInt(FilterUpdateScheduler.KEY_UPDATE_MINUTE, 0).coerceIn(0, 59)
        val timeLabel = text(String.format(Locale.getDefault(), "%02d:%02d", selectedHour, selectedMinute), 15f, accent, true)
        scheduleCopy.addView(timeLabel.withTop(3))
        scheduleRow.addView(scheduleCopy, LinearLayout.LayoutParams(0, -2, 1f))
        scheduleRow.addView(text("변경  ›", 12f, accent, true))
        scheduleRow.isClickable = true
        scheduleRow.isFocusable = true
        scheduleRow.contentDescription = "자동 업데이트 시간 변경"
        scheduleRow.setOnClickListener {
            android.app.TimePickerDialog(this, { _, chosenHour, chosenMinute ->
                selectedHour = chosenHour
                selectedMinute = chosenMinute
                prefs.edit()
                    .putInt(FilterUpdateScheduler.KEY_UPDATE_HOUR, chosenHour)
                    .putInt(FilterUpdateScheduler.KEY_UPDATE_MINUTE, chosenMinute)
                    .apply()
                timeLabel.text = String.format(Locale.getDefault(), "%02d:%02d", chosenHour, chosenMinute)
                FilterUpdateScheduler.sync(this)
                feedback.text = "필터 자동 업데이트 시간을 저장했습니다."
            }, selectedHour, selectedMinute, true).show()
        }
        card.addView(scheduleRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
        val note = text(
            "Android 절전 모드와 네트워크 연결 상태에 따라 실제 실행은 설정한 시각보다 늦어질 수 있습니다.",
            11f, muted, false
        ).withTop(9)
        card.addView(note)
        enabled.setOnCheckedChangeListener { _, checked ->
            prefs.edit()
                .putBoolean(FilterListManager.KEY_AUTO_UPDATE, checked)
                .putBoolean("filter_auto_update_user_choice_v1", true)
                .apply()
            scheduleRow.isEnabled = checked
            scheduleRow.alpha = if (checked) 1f else 0.45f
            FilterUpdateScheduler.sync(this)
            feedback.text = if (checked) "자동 업데이트를 켰습니다." else "수동 업데이트만 실행하도록 변경했습니다."
        }
        scheduleRow.isEnabled = enabled.isChecked
        scheduleRow.alpha = if (enabled.isChecked) 1f else 0.45f
        return card
    }

    private fun protectionSwitchCard(
        title: String,
        description: String,
        checked: Boolean,
        onToggleCreated: ((Switch) -> Unit)? = null,
        onChanged: (Boolean) -> Unit
    ): View {
        val card = card(panel, 20).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(16), dp(18), dp(16))
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        row.addView(text(title, 15f, white, true), LinearLayout.LayoutParams(0, -2, 1f))
        val toggle = Switch(this).apply {
            isChecked = checked
            val toggleStates = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
            thumbTintList = ColorStateList(toggleStates, intArrayOf(accent, muted))
            trackTintList = ColorStateList(toggleStates, intArrayOf(Color.rgb(38, 112, 92), Color.rgb(78, 91, 112)))
            contentDescription = title
            setOnCheckedChangeListener { _, enabled -> onChanged(enabled) }
        }
        onToggleCreated?.invoke(toggle)
        row.addView(toggle, LinearLayout.LayoutParams(dp(64), dp(46)))
        row.isClickable = true
        row.setOnClickListener { toggle.isChecked = !toggle.isChecked }
        card.addView(row)
        card.addView(text(description, 12f, muted, false).withTop(7))
        card.isClickable = true
        card.setOnClickListener { toggle.isChecked = !toggle.isChecked }
        return card
    }

    /** Keep visible filter controls aligned when a background worker disables an unavailable optional source. */
    private fun syncFilterOptionControls() {
        val prefs = getSharedPreferences(GuardianVpnService.PREFS, MODE_PRIVATE)
        syncingFilterOptions = true
        try {
            val securityEnabled = prefs.getBoolean(FilterListManager.KEY_SECURITY_ENABLED, false)
            val androidAdsEnabled = prefs.getBoolean(FilterListManager.KEY_ANDROID_ADS_ENABLED, false)
            securityFilterSwitch?.isChecked = securityEnabled
            securityFilterCheckBox?.isChecked = securityEnabled
            androidAdsFilterSwitch?.isChecked = androidAdsEnabled
            androidAdsFilterCheckBox?.isChecked = androidAdsEnabled
        } finally {
            syncingFilterOptions = false
        }
    }

    private fun reloadProtectionRulesIfActive(prefs: android.content.SharedPreferences) {
        if (ProtectionState.isActive(
                prefs.getBoolean(GuardianVpnService.KEY_ACTIVE, false),
                GuardianVpnService.isTunnelActive()
            )) {
            startService(Intent(this, GuardianVpnService::class.java)
                .setAction(GuardianVpnService.ACTION_RELOAD_RULES))
        }
    }

    private fun buildRules(body: LinearLayout) {
        body.addView(text("필터 규칙", 25f, white, true))
        body.addView(text("활성 필터 목록과 나만의 차단·허용 규칙을 관리합니다.", 13f, muted, false).withTop(5))
        val officialFilterCard = card(panel, 16).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(15), dp(15), dp(15), dp(15))
            addView(text("DNS FILTER PROFILE", 10f, accent, true))
            addView(text(FilterListManager.selectedProfile(this@MainActivity).label, 14f, white, true).withTop(7))
            filterStatusText = text(filterStatusDescription(), 11f, muted, false).withTop(7) as TextView
            addView(filterStatusText!!)
            addView(buildFilterProfileSelector().withTop(10))
            addView(buildFilterOptions().withTop(12))
            filterUpdateButton = Button(this@MainActivity).apply {
                text = if (filterUpdateRunning.get()) "필터 다운로드 및 검증 중…" else "필터 목록 업데이트"
                isAllCaps = false
                setTextColor(bg)
                background = shape(accent, 12)
                isEnabled = !filterUpdateRunning.get()
                contentDescription = "필터 목록 업데이트"
                setOnClickListener { startFilterUpdate() }
            }
            addView(filterUpdateButton!!, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(10) })
        }
        body.addView(officialFilterCard.withTop(18))
        val editorCard = card(panel, 16).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(15), dp(14), dp(15), dp(14))
            layoutTransition = android.animation.LayoutTransition().apply { setDuration(220) }
        }
        val editorHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val editorHeading = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        editorHeading.addView(text("전체 필터 규칙", 15f, white, true))
        editorHeading.addView(text("차단·허용 도메인을 한곳에서 관리합니다.", 11f, muted, false).withTop(4))
        editorHeader.addView(editorHeading, LinearLayout.LayoutParams(0, -2, 1f))
        val editorPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (ruleEditorExpandedOnBuild) View.VISIBLE else View.GONE
        }
        ruleEditorPanel = editorPanel
        val editorToggle = accordionArrow(ruleEditorExpandedOnBuild)
        editorHeader.addView(editorToggle, LinearLayout.LayoutParams(
            dp(PremiumLicenseManagementUiPolicy.TRIANGLE_SIZE_DP),
            dp(PremiumLicenseManagementUiPolicy.TRIANGLE_SIZE_DP)
        ).apply {
            marginStart = dp(10)
        })
        editorHeader.isClickable = true
        editorHeader.isFocusable = true
        editorHeader.contentDescription = if (ruleEditorExpandedOnBuild) "전체 필터 규칙 편집 접기" else "전체 필터 규칙 편집 펼치기"
        editorHeader.setOnClickListener {
            ruleEditorExpandedOnBuild = editorPanel.visibility != View.VISIBLE
            editorPanel.visibility = if (ruleEditorExpandedOnBuild) View.VISIBLE else View.GONE
            editorToggle.text = if (ruleEditorExpandedOnBuild) "▴" else "▾"
            editorToggle.contentDescription = if (ruleEditorExpandedOnBuild) "위로 접기" else "아래로 펼치기"
            editorHeader.contentDescription = if (ruleEditorExpandedOnBuild) "전체 필터 규칙 편집 접기" else "전체 필터 규칙 편집 펼치기"
        }
        editorCard.addView(editorHeader)
        editorPanel.addView(text("차단 도메인", 14f, white, true).withTop(16))
        editorPanel.addView(text("도메인 하나를 한 줄에 입력하세요. 하위 도메인도 함께 차단됩니다.", 12f, muted, false).withTop(5))
        blockRulesInput = domainEditor("ads.example.com\ntracker.example.net")
        editorPanel.addView(blockRulesInput, editorHeight().apply { topMargin = dp(10) })
        editorPanel.addView(text("허용 도메인", 14f, white, true).withTop(18))
        editorPanel.addView(text("차단 목록보다 허용 규칙이 우선 적용됩니다.", 12f, muted, false).withTop(5))
        allowRulesInput = domainEditor("trusted.example.com")
        editorPanel.addView(allowRulesInput, editorHeight().apply { topMargin = dp(10) })
        editorPanel.addView(Button(this).apply {
            text = "규칙 저장 및 적용"
            isAllCaps = false
            setTextColor(bg)
            background = shape(accent, 14)
            setOnClickListener { saveUserRules() }
        }, LinearLayout.LayoutParams(-1, dp(50)).apply { topMargin = dp(14) })
        val feedback = text("규칙은 기기 내부에 안전하게 저장됩니다.", 12f, muted, false).withTop(10) as TextView
        rulesFeedback = feedback
        editorPanel.addView(feedback)
        editorCard.addView(editorPanel)
        body.addView(editorCard.withTop(18))
        loadUserRulesIntoEditors()
    }

    private fun buildUpdates(body: LinearLayout) {
        body.addView(text("프로그램 업데이트", 25f, white, true))
        body.addView(text("Guardian 앱 자체 업데이트입니다. 광고·보안 필터 목록 갱신과 별개입니다.", 13f, muted, false).withTop(5))
        body.addView(text("업데이트 서버 조회는 ‘업데이트 확인’ 버튼을 눌렀을 때만 실행됩니다. 새 APK는 확인 시 다운로드·검증하며 설치는 직접 승인해야 합니다.", 12f, muted, false).withTop(5))
        val versionName = try {
            packageManager.getPackageInfo(packageName, 0).versionName ?: "확인 불가"
        } catch (_: Exception) { "확인 불가" }
        body.addView(infoRow("설치 버전", "Guardian AdBlock", versionName, accent).withTop(14))

        val developmentBuild = BuildConfig.DEBUG
        val stableUpdaterEnabled = BuildConfig.GUARDIAN_STABLE_UPDATER_ENABLED
        val adminSessionAvailable = if (developmentBuild) {
            try {
                AdminChannelAuthClient.hasStoredToken(this)
            } catch (error: Exception) {
                body.addView(text(
                    "기존 관리자 인증 정보를 읽지 못했습니다. 저장된 암호화 정보는 삭제하지 않았습니다. " +
                        SafeFailureSummary.describeForOperation(error, "관리자 인증 저장 정보를 확인할 수 없습니다"),
                    12f, white, false
                ).withTop(12))
                return
            }
        } else true
        if (developmentBuild && !adminSessionAvailable) {
            body.addView(text(
                "비공개 개발 업데이트는 관리자 인증 후 사용할 수 있습니다. 아래의 ‘비공개 업데이터 채널 인증’을 먼저 완료하세요.",
                12f, muted, false
            ).withTop(12))
            return
        }
        val feedback = text(
            GuardianUpdateScreenPolicy.initialFeedback(developmentBuild, stableUpdaterEnabled),
            12f, white, false
        ).withTop(12) as TextView
        body.addView(feedback)
        fun updateSpinnerAdapter(items: List<Any>): ArrayAdapter<Any> =
            object : ArrayAdapter<Any>(this, android.R.layout.simple_spinner_item, items) {
                override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                    return (super.getView(position, convertView, parent) as TextView).apply {
                        setTextColor(white)
                        textSize = 13f
                        setPadding(dp(12), dp(10), dp(42), dp(10))
                        background = shape(inputSurface, 10)
                    }
                }
                override fun getDropDownView(position: Int, convertView: View?, parent: ViewGroup): View {
                    return (super.getDropDownView(position, convertView, parent) as TextView).apply {
                        setTextColor(white)
                        textSize = 13f
                        setPadding(dp(14), dp(12), dp(14), dp(12))
                        background = shape(panel, 0)
                    }
                }
            }
        // Product access is derived from the verified device-bound license, never user-selected.
        val selectedUpdateTrack = if (LicenseEntitlementStore.current(this) != null) {
            GuardianUpdateTrack.PAID
        } else {
            GuardianUpdateTrack.FREE
        }
        val updateChannels = if (developmentBuild) listOf("DEV", "BETA", "STABLE") else listOf("BETA", "STABLE")
        val updatePreferences = getSharedPreferences(UI_STATE_PREFS, MODE_PRIVATE)
        val savedChannel = updatePreferences.getString("guardian_update_channel_v1", null)?.uppercase()
        val hasExplicitChannelSelection = updatePreferences.getBoolean(
            "guardian_update_channel_user_selected_v1", false
        )
        // STABLE is the safe customer-facing default, including on admin DEV builds.
        // Preserve DEV/BETA only after the user deliberately selects that channel.
        val selectedUpdateChannel = GuardianUpdateScreenPolicy.initialChannel(
            developmentBuild, savedChannel, hasExplicitChannelSelection
        )
        fun cachedUpdateForChannel(channel: String): GuardianUpdateScreenPolicy.CachedApk? =
            GuardianUpdateScreenPolicy.findLatestCachedApk(
                File(cacheDir, GuardianUpdateScreenPolicy.cacheDirectoryName(channel)),
                BuildConfig.VERSION_CODE
            )
        fun cachedUpdateVersionName(cached: GuardianUpdateScreenPolicy.CachedApk): String =
            runCatching { packageManager.getPackageArchiveInfo(cached.file.absolutePath, 0)?.versionName }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?: cached.file.name
        var downloaded: File? = null
        var downloadedVersionCode: Int? = null
        var downloadedVersionName: String? = null
        var selectedVersionCode: Int? = null
        var updateSelectionGeneration = 0
        val initialCachedUpdate = cachedUpdateForChannel(selectedUpdateChannel)
        val initialCachedUpdateName = initialCachedUpdate?.let { cachedUpdateVersionName(it) }
        if (initialCachedUpdate != null && initialCachedUpdateName != null) {
            downloaded = initialCachedUpdate.file
            downloadedVersionCode = initialCachedUpdate.versionCode
            downloadedVersionName = initialCachedUpdateName
            selectedVersionCode = initialCachedUpdate.versionCode
            feedback.text = GuardianUpdateScreenPolicy.downloadedFeedback(initialCachedUpdateName)
        }
        val initialVersionItems: List<Any> = if (initialCachedUpdate != null && initialCachedUpdateName != null) {
            listOf(GuardianUpdateScreenPolicy.versionItem(initialCachedUpdateName, initialCachedUpdate.versionCode))
        } else {
            listOf(GuardianUpdateScreenPolicy.IDLE_SELECTOR_LABEL)
        }
        val channelSelector = Spinner(this).apply {
            background = shape(inputSurface, 10)
            setPopupBackgroundDrawable(shape(panel, 10))
            adapter = updateSpinnerAdapter(updateChannels.map { it as Any })
            setSelection(updateChannels.indexOf(selectedUpdateChannel).coerceAtLeast(0))
        }
        val versionSelector = Spinner(this).apply {
            background = shape(inputSurface, 10)
            setPopupBackgroundDrawable(shape(panel, 10))
            adapter = updateSpinnerAdapter(initialVersionItems)
            isEnabled = false
        }
        val versionSelectorLabel = text("설치 버전 선택", 13f, white, true).withTop(10)
        if (developmentBuild || stableUpdaterEnabled) {
            body.addView(text("배포 채널 선택", 13f, white, true).withTop(14))
            body.addView(withDropdownChevron(channelSelector), LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(6) })
            body.addView(versionSelectorLabel)
            body.addView(withDropdownChevron(versionSelector), LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(6) })
            val showDevVersion = developmentBuild
            versionSelectorLabel.visibility = if (showDevVersion) View.VISIBLE else View.GONE
            versionSelector.visibility = if (showDevVersion) View.VISIBLE else View.GONE
        }
        fun setUpdaterSelectionEnabled(enabled: Boolean) {
            channelSelector.isEnabled = enabled
            val hasSelectableVersion = versionSelector.adapter?.let { adapter ->
                adapter.count > 0 && adapter.getItem(0) is GuardianDevUpdateVersion
            } == true
            versionSelector.isEnabled = enabled && hasSelectableVersion
        }
        fun setUpdateActionState(button: Button, enabled: Boolean) {
            button.isEnabled = enabled
            button.alpha = if (enabled) 1f else 0.88f
            button.setTextColor(if (enabled) bg else muted)
            button.background = shape(if (enabled) accent else panel2, 12).apply {
                if (!enabled) setStroke(dp(1), inputStroke)
            }
        }
        val installButton = Button(this).apply {
            text = "업데이트 설치"
            isAllCaps = false
            isEnabled = false
            setTextColor(muted)
            background = shape(panel2, 12).apply { setStroke(dp(1), inputStroke) }
            alpha = 0.88f
        }
        if (initialCachedUpdate != null) setUpdateActionState(installButton, true)
        val checkButton = Button(this).apply {
            text = "업데이트 확인"
            isAllCaps = false
            val actionButton = this
            setTextColor(bg)
            background = shape(accent, 12)
            setUpdateActionState(actionButton, developmentBuild || stableUpdaterEnabled)
            setOnClickListener {
                android.util.Log.i(
                    "GuardianDevUpdate",
                    "Update check started: channel=${if (developmentBuild) "dev" else "stable"} installedVersionCode=${BuildConfig.VERSION_CODE} adminAuthRequired=${developmentBuild}"
                )
                setUpdateActionState(actionButton, false)
                setUpdateActionState(installButton, false)
                setUpdaterSelectionEnabled(false)
                downloaded = null
                downloadedVersionCode = null
                downloadedVersionName = null
                val selectedChannel = channelSelector.selectedItem?.toString()?.uppercase()
                    ?: if (developmentBuild) "DEV" else "STABLE"
                val selectedTrack = selectedUpdateTrack
                val selectedVersionCodeAtRequest = if (developmentBuild && versionSelector.visibility == View.VISIBLE) (versionSelector.selectedItem as? GuardianDevUpdateVersion)?.versionCode else null
                val requestSelectionGeneration = updateSelectionGeneration
                versionSelector.adapter = updateSpinnerAdapter(listOf(
                    GuardianUpdateScreenPolicy.progressSelectorLabel(selectedChannel, selectedTrack.name)
                ))
                versionSelector.isEnabled = false
                feedback.text = when (selectedChannel) {
                    "DEV" -> if (selectedVersionCodeAtRequest == null) "${selectedTrack.name} DEV 최신 버전을 확인합니다…" else "${selectedTrack.name} DEV 선택 버전을 확인합니다…"
                    "BETA" -> "${selectedTrack.name} BETA 공개 업데이트를 확인합니다…"
                    else -> "${selectedTrack.name} STABLE 정식 업데이트를 확인합니다…"
                }
                thread(name = "guardian-app-update-menu") {
                    try {
                        if (selectedChannel == "DEV") {
                            check(developmentBuild) { "DEV 업데이트는 관리자 개발 빌드에서만 사용할 수 있습니다." }
                            android.util.Log.i("GuardianDevUpdate", "Development update lookup started")
                            val update = DevUpdateManager.checkForUpdate(this@MainActivity, selectedVersionCodeAtRequest, selectedTrack)
                            recordSettingsUpdateCheck("dev")
                            android.util.Log.i(
                                "GuardianDevUpdate",
                                "Manual dev update response: result=${if (update == null) "up_to_date" else "update_available"} versionCode=${update?.versionCode ?: BuildConfig.VERSION_CODE}"
                            )
                            if (update == null) {
                                runOnUiThread {
                                    if (requestSelectionGeneration != updateSelectionGeneration) {
                                        setUpdaterSelectionEnabled(true)
                                        setUpdateActionState(actionButton, true)
                                        return@runOnUiThread
                                    }
                                    selectedVersionCode = null
                                    versionSelector.adapter = updateSpinnerAdapter(listOf(
                                        GuardianUpdateScreenPolicy.upToDateSelectorLabel(versionName)
                                    ))
                                    feedback.text = "현재 설치된 개발 버전이 최신입니다."
                                    setUpdaterSelectionEnabled(true)
                                    setUpdateActionState(actionButton, true)
                                }
                            } else {
                                runOnUiThread {
                                    if (requestSelectionGeneration != updateSelectionGeneration) {
                                        setUpdaterSelectionEnabled(true)
                                        setUpdateActionState(actionButton, true)
                                        return@runOnUiThread
                                    }
                                    feedback.text = "새 개발 버전 ${update.versionName} 발견 · APK 다운로드 및 검증 중…"
                                }
                                val apk = DevUpdateManager.download(this@MainActivity, update)
                                runOnUiThread {
                                    if (requestSelectionGeneration != updateSelectionGeneration) {
                                        apk.delete()
                                        setUpdaterSelectionEnabled(true)
                                        setUpdateActionState(actionButton, true)
                                        return@runOnUiThread
                                    }
                                    downloaded = apk
                                    downloadedVersionCode = update.versionCode
                                    downloadedVersionName = update.versionName
                                    selectedVersionCode = update.versionCode
                                    versionSelector.adapter = updateSpinnerAdapter(listOf(
                                        GuardianUpdateScreenPolicy.versionItem(update.versionName, update.versionCode)
                                    ))
                                    setUpdaterSelectionEnabled(true)
                                    feedback.text = "${update.versionName} 다운로드 완료 · SHA-256, 패키지 및 개발 서명 인증서 검증 통과."
                                    setUpdateActionState(installButton, true)
                                    setUpdateActionState(actionButton, true)
                                }
                            }
                        } else {
                            val update = GuardianChannelUpdateManager.checkForUpdate(
                                this@MainActivity,
                                selectedChannel.lowercase(),
                                selectedTrack,
                                selectedVersionCodeAtRequest
                            )
                            recordSettingsUpdateCheck(selectedChannel.lowercase())
                            if (update == null) {
                                runOnUiThread {
                                    if (requestSelectionGeneration != updateSelectionGeneration) {
                                        setUpdaterSelectionEnabled(true)
                                        setUpdateActionState(actionButton, true)
                                        return@runOnUiThread
                                    }
                                    selectedVersionCode = null
                                    versionSelector.adapter = updateSpinnerAdapter(listOf(
                                        GuardianUpdateScreenPolicy.upToDateSelectorLabel(versionName)
                                    ))
                                    feedback.text = if (selectedChannel == "BETA") "현재 공개된 BETA 업데이트가 없거나 최신 버전입니다." else "현재 설치된 STABLE 버전이 최신입니다."
                                    setUpdaterSelectionEnabled(true)
                                    setUpdateActionState(actionButton, true)
                                }
                            } else {
                                runOnUiThread {
                                    if (requestSelectionGeneration != updateSelectionGeneration) {
                                        setUpdaterSelectionEnabled(true)
                                        setUpdateActionState(actionButton, true)
                                        return@runOnUiThread
                                    }
                                    feedback.text = "새 ${selectedChannel} 버전 ${update.versionName} 발견 · APK 다운로드 및 검증 중…"
                                }
                                val apk = GuardianStableUpdateManager.download(this@MainActivity, update)
                                runOnUiThread {
                                    if (requestSelectionGeneration != updateSelectionGeneration) {
                                        apk.delete()
                                        setUpdaterSelectionEnabled(true)
                                        setUpdateActionState(actionButton, true)
                                        return@runOnUiThread
                                    }
                                    downloaded = apk
                                    downloadedVersionCode = update.versionCode
                                    downloadedVersionName = update.versionName
                                    selectedVersionCode = update.versionCode
                                    versionSelector.adapter = updateSpinnerAdapter(listOf(
                                        GuardianUpdateScreenPolicy.versionItem(update.versionName, update.versionCode)
                                    ))
                                    setUpdaterSelectionEnabled(true)
                                    feedback.text = "${update.versionName} 다운로드 완료 · SHA-256, 패키지 및 APK 서명 인증서 검증 통과."
                                    setUpdateActionState(installButton, true)
                                    setUpdateActionState(actionButton, true)
                                }
                            }
                        }
                    } catch (error: Exception) {
                        android.util.Log.e(
                            "GuardianDevUpdate",
                            "Update check or download failed: failureCode=${SafeFailureSummary.codeFor(error)} causeTypes=${SafeFailureSummary.diagnosticTypeChain(error)}"
                        )
                        runOnUiThread {
                            if (requestSelectionGeneration != updateSelectionGeneration) {
                                        setUpdaterSelectionEnabled(true)
                                        setUpdateActionState(actionButton, true)
                                        return@runOnUiThread
                                    }
                            downloaded = null
                            downloadedVersionCode = null
                            downloadedVersionName = null
                            selectedVersionCode = null
                            versionSelector.adapter = updateSpinnerAdapter(listOf(
                                GuardianUpdateScreenPolicy.CHECK_FAILED_SELECTOR_LABEL
                            ))
                            setUpdaterSelectionEnabled(true)
                            setUpdateActionState(installButton, false)
                            feedback.text = "업데이트 확인 또는 다운로드 실패: " + SafeFailureSummary.describeForOperation(error, "개발 업데이트 처리 중 예기치 않은 오류가 발생했습니다")
                            setUpdateActionState(actionButton, true)
                        }
                    }
                }
            }
        }
        body.addView(checkButton, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(14) })
        if (developmentBuild) {
            setUpdateActionState(checkButton, true)
            versionSelector.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
                override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                    val selectedVersion = parent?.getItemAtPosition(position) as? GuardianDevUpdateVersion
                    val nextVersionCode = selectedVersion?.versionCode
                    if (nextVersionCode != null && GuardianUpdateVersionSelectionPolicy.shouldInvalidateDownloadedApk(
                            selectedVersionCode, nextVersionCode
                        )
                    ) {
                        updateSelectionGeneration++
                        downloaded = null
                        downloadedVersionCode = null
                        downloadedVersionName = null
                        setUpdateActionState(installButton, false)
                        setUpdateActionState(checkButton, true)
                    }
                    selectedVersionCode = nextVersionCode
                    if (selectedVersion != null) {
                        val alreadyDownloaded = downloaded != null &&
                            downloadedVersionCode == selectedVersion.versionCode
                        feedback.text = GuardianUpdateScreenPolicy.selectedFeedback(
                            selectedVersion.versionName, alreadyDownloaded
                        )
                    } else {
                        // Programmatic placeholder/progress adapters clear the selection and
                        // must never advance updateSelectionGeneration for an in-flight check.
                        selectedVersionCode = null
                    }
                }
            }
        }
        if (developmentBuild || stableUpdaterEnabled) {
            var initialChannelCallback = true
            channelSelector.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
                override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                    val isInitialCallback = initialChannelCallback
                    initialChannelCallback = false
                    val selected = updateChannels.getOrElse(position) { "STABLE" }
                    // A downloaded APK belongs to the channel selected when its request began.
                    // Invalidate it whenever the user switches channels, so Install can never
                    // dispatch a DEV APK through the public updater (or vice versa).
                    updateSelectionGeneration++
                    selectedVersionCode = null
                    downloaded = null
                    downloadedVersionCode = null
                    downloadedVersionName = null
                    if (!isInitialCallback) {
                        getSharedPreferences(UI_STATE_PREFS, MODE_PRIVATE).edit()
                            .putString("guardian_update_channel_v1", selected)
                            .putBoolean("guardian_update_channel_user_selected_v1", true)
                            .apply()
                    }
                    versionSelectorLabel.visibility = if (developmentBuild) View.VISIBLE else View.GONE
                    versionSelector.visibility = if (developmentBuild) View.VISIBLE else View.GONE
                    val cachedForSelected = cachedUpdateForChannel(selected)
                    val cachedForSelectedName = cachedForSelected?.let { cachedUpdateVersionName(it) }
                    if (cachedForSelected != null && cachedForSelectedName != null) {
                        downloaded = cachedForSelected.file
                        downloadedVersionCode = cachedForSelected.versionCode
                        downloadedVersionName = cachedForSelectedName
                        selectedVersionCode = cachedForSelected.versionCode
                        versionSelector.adapter = updateSpinnerAdapter(listOf(
                            GuardianUpdateScreenPolicy.versionItem(cachedForSelectedName, cachedForSelected.versionCode)
                        ))
                        feedback.text = GuardianUpdateScreenPolicy.downloadedFeedback(cachedForSelectedName)
                    } else {
                        versionSelector.adapter = updateSpinnerAdapter(listOf(
                            GuardianUpdateScreenPolicy.IDLE_SELECTOR_LABEL
                        ))
                    }
                    if (developmentBuild) {
                        setUpdateActionState(checkButton, true)
                        if (cachedForSelected == null) {
                            setUpdateActionState(installButton, false)
                            versionSelector.isEnabled = false
                            feedback.text = when (selected) {
                                "DEV" -> "비공개 DEV 최신 업데이트를 확인할 수 있습니다."
                                "BETA" -> "공개 BETA 업데이트를 확인할 수 있습니다."
                                else -> "정식 STABLE 업데이트를 확인할 수 있습니다."
                            }
                        } else {
                            setUpdaterSelectionEnabled(true)
                            setUpdateActionState(installButton, true)
                        }
                    } else {
                        setUpdateActionState(checkButton, stableUpdaterEnabled)
                        if (cachedForSelected == null) {
                            setUpdateActionState(installButton, false)
                            versionSelector.isEnabled = false
                            feedback.text = if (selected == "BETA") "관리자가 공개 승인한 BETA 업데이트를 확인합니다." else "정식 STABLE 업데이트를 확인합니다."
                        } else {
                            setUpdaterSelectionEnabled(true)
                            setUpdateActionState(installButton, true)
                        }
                    }
                }
            }
        }
        installButton.setOnClickListener {
            val apk = downloaded ?: return@setOnClickListener
            try {
                val launched = if (channelSelector.selectedItem?.toString() == "DEV") {
                    DevUpdateManager.install(this@MainActivity, apk)
                } else {
                    GuardianStableUpdateManager.install(this@MainActivity, apk)
                }
                feedback.text = if (launched) {
                    "Android 시스템 설치 확인 화면을 열었습니다."
                } else {
                    "알 수 없는 앱 설치 권한을 허용한 뒤 다시 설치를 누르세요."
                }
            } catch (error: Exception) {
                feedback.text = "설치 화면을 열지 못했습니다: " + SafeFailureSummary.describeForOperation(error, "업데이트 설치 화면을 여는 중 예기치 않은 오류가 발생했습니다")
            }
        }
        body.addView(installButton, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(8) })
        body.addView(
            text("업데이트 설치는 새 APK 다운로드와 서명 검증이 완료된 경우에만 활성화됩니다.", 11f, muted, false)
                .withTop(5)
        )
        // Update discovery is strictly user-initiated: opening this screen never queries
        // the server. A locally cached verified APK is prepared above; otherwise the user
        // presses 업데이트 확인 to look up and download the latest build.

    }
    private fun buildPrivateChannelAuthSection(
        sectionTitle: String = "비공개 업데이터 채널 인증",
        isPrivateUpdater: Boolean = true
    ): View {
        val developmentBuild = BuildConfig.DEBUG
        val privateChannelAuth = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        var hasStoredToken = false
        var sessionReadError: String? = null
        try {
            hasStoredToken = AdminChannelAuthClient.hasStoredToken(this)
        } catch (error: Exception) {
            sessionReadError = SafeFailureSummary.describeForOperation(
                error,
                "기존 관리자 인증 저장 정보를 읽을 수 없습니다"
            )
        }
        privateChannelAuth.addView(text("관리자 이메일 인증", 16f, white, true))
        privateChannelAuth.addView(text(
            "아래 순서대로 진행하세요. 이메일로 일회용 코드를 받은 다음, 코드를 입력해 관리자 권한을 확인합니다.",
            12f, white, false
        ).withTop(5))
        val adminEmailInput = EditText(this).apply {
            hint = "1단계 · 관리자 이메일을 입력하세요"
            setHintTextColor(Color.rgb(105, 119, 132))
            setTextColor(if (guardianTheme == GuardianTheme.BLACK) white else Color.rgb(25, 39, 52))
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
            isSingleLine = true
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = shape(if (guardianTheme == GuardianTheme.BLACK) inputSurface else Color.rgb(242, 247, 251), 10)
            contentDescription = "관리자 이메일 입력란"
        }
        privateChannelAuth.addView(adminEmailInput, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(10) })
        val adminOtpInput = EditText(this).apply {
            hint = "2단계 · 이메일로 받은 로그인 코드 4~8자리"
            setHintTextColor(Color.rgb(105, 119, 132))
            setTextColor(Color.rgb(25, 39, 52))
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            isSingleLine = true
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = shape(Color.rgb(242, 247, 251), 10)
            contentDescription = "이메일 인증 코드 입력란"
        }
        privateChannelAuth.addView(adminOtpInput, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(8) })
        val adminAuthStatus = text(
            when {
                sessionReadError != null ->
                    "기존 관리자 인증 저장 정보를 읽지 못했습니다. 저장된 데이터는 삭제하지 않았습니다. $sessionReadError"
                hasStoredToken -> "관리자 인증 완료 · 이 기기에 보안 세션이 저장되어 있습니다."
                isPrivateUpdater -> "관리자 인증 전 · 로그인 후 비공개 개발 채널에 접근할 수 있습니다."
                else -> "관리자 인증 전 · 로그인 후 라이선스 발급 및 관리자 기능을 사용할 수 있습니다."
            },
            12f, Color.WHITE, false
        ).withTop(8) as TextView
        privateChannelAuth.addView(adminAuthStatus)
        val sendAdminOtpButton = Button(this).apply {
            text = "1. 이메일로 관리자 로그인 코드 받기"
            isAllCaps = false
            setTextColor(white)
            background = shape(panel, 12)
            setOnClickListener {
                val email = adminEmailInput.text?.toString()?.trim().orEmpty()
                if (email.isBlank()) {
                    adminAuthStatus.text = "관리자 이메일을 먼저 입력하세요."
                    return@setOnClickListener
                }
                isEnabled = false
                adminAuthStatus.text = "이메일로 로그인 코드를 요청하고 있습니다."
                Thread({
                    try {
                        AdminChannelAuthClient.sendAdminSignInOtp(this@MainActivity, email)
                        runOnUiThread {
                            adminAuthStatus.text = "코드를 이메일로 보냈습니다. 받은 코드를 2단계 입력란에 입력하세요."
                            isEnabled = true
                            adminOtpInput.requestFocus()
                        }
                    } catch (error: Exception) {
                        runOnUiThread {
                            adminAuthStatus.text = "코드 발송 실패: " + SafeFailureSummary.describeForOperation(error, "관리자 인증 코드 발송 중 예기치 않은 오류가 발생했습니다")
                            isEnabled = true
                        }
                    }
                }, "guardian-admin-channel-otp-send").start()
            }
        }
        privateChannelAuth.addView(sendAdminOtpButton, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(8) })
        var adminLogoutButton: Button? = null
        val adminAuthButton = Button(this).apply {
            text = "2. 인증 코드로 관리자 로그인"
            isAllCaps = false
            setTextColor(bg)
            background = shape(accent, 12)
            setOnClickListener { clickedView ->
                val loginButton = clickedView as Button
                val email = adminEmailInput.text?.toString()?.trim().orEmpty()
                val otp = adminOtpInput.text?.toString()?.trim().orEmpty()
                if (email.isBlank() || otp.isBlank()) {
                    adminAuthStatus.text = "관리자 이메일과 이메일 인증 코드를 입력하세요."
                    return@setOnClickListener
                }
                isEnabled = false
                adminAuthStatus.text = "인증 코드를 확인하고 관리자 권한을 검증하고 있습니다."
                Thread({
                    try {
                        AdminChannelAuthClient.verifyAdminSignInOtp(this@MainActivity, email, otp)
                        runOnUiThread {
                            adminEmailInput.text?.clear()
                            adminOtpInput.text?.clear()
                            adminAuthStatus.text = "관리자 인증 완료 · 이 기기에 보안 세션을 저장했습니다."
                            isEnabled = true
                            adminEmailInput.visibility = View.GONE
                            adminOtpInput.visibility = View.GONE
                            sendAdminOtpButton.visibility = View.GONE
                            loginButton.visibility = View.GONE
                            adminLogoutButton?.visibility = View.VISIBLE
                            Toast.makeText(this@MainActivity, "관리자 인증 완료 · 프로그램 업데이트에서 설치 버전을 선택하세요.", Toast.LENGTH_LONG).show()
                            showTab("settings")
                        }
                    } catch (error: Exception) {
                        runOnUiThread {
                            adminAuthStatus.text = "관리자 로그인 실패: " + SafeFailureSummary.describeForOperation(error, "관리자 로그인 처리 중 예기치 않은 오류가 발생했습니다")
                            isEnabled = true
                        }
                    }
                }, "guardian-admin-channel-otp-verify").start()
            }
        }
        privateChannelAuth.addView(adminAuthButton, LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(8) })
        adminLogoutButton = Button(this).apply {
            text = "관리자 인증 해제"
            isAllCaps = false
            setTextColor(white)
            background = shape(panel, 12)
            visibility = if (hasStoredToken && sessionReadError == null) View.VISIBLE else View.GONE
            setOnClickListener {
                AdminChannelAuthClient.clear(this@MainActivity)
                Toast.makeText(this@MainActivity, "관리자 인증을 해제했습니다.", Toast.LENGTH_SHORT).show()
                // Rebuild the settings workspace so administrator-only actions return to the locked state.
                showTab("settings")
            }
        }
        if (sessionReadError != null) {
            // A failed decrypt is not proof that the user signed out. Preserve the
            // encrypted values and do not offer a fresh-login path automatically.
            adminEmailInput.visibility = View.GONE
            adminOtpInput.visibility = View.GONE
            sendAdminOtpButton.visibility = View.GONE
            adminAuthButton.visibility = View.GONE
            adminLogoutButton?.visibility = View.GONE
        } else if (hasStoredToken) {
            // Do not treat encrypted local storage as proof of server authorization.
            // Keep admin-only actions locked until the live API confirms the role.
            adminEmailInput.visibility = View.GONE
            adminOtpInput.visibility = View.GONE
            sendAdminOtpButton.visibility = View.GONE
            adminAuthButton.visibility = View.GONE
            adminLogoutButton?.visibility = View.GONE
            adminAuthStatus.text = "저장된 관리자 세션의 서버 권한을 확인하고 있습니다."
            Thread({
                try {
                    val verified = AdminChannelAuthClient.verifyStoredSession(this@MainActivity)
                    runOnUiThread {
                        if (verified) {
                            adminAuthStatus.text = "관리자 인증 완료 · 서버에서 관리자 권한을 확인했습니다."
                            adminLogoutButton?.visibility = View.VISIBLE
                        } else {
                            adminAuthStatus.text = "저장된 관리자 세션이 만료되었거나 관리자 권한이 없습니다. 다시 인증해 주세요."
                            adminEmailInput.visibility = View.VISIBLE
                            adminOtpInput.visibility = View.VISIBLE
                            sendAdminOtpButton.visibility = View.VISIBLE
                            adminAuthButton.visibility = View.VISIBLE
                            adminLogoutButton?.visibility = View.GONE
                        }
                    }
                } catch (error: Exception) {
                    runOnUiThread {
                        adminAuthStatus.text = "서버에서 관리자 인증 상태를 확인하지 못했습니다. 연결을 확인한 뒤 다시 로그인할 수 있습니다. " +
                            SafeFailureSummary.describeForOperation(error, "관리자 인증 상태 확인 실패")
                        adminEmailInput.visibility = View.VISIBLE
                        adminOtpInput.visibility = View.VISIBLE
                        sendAdminOtpButton.visibility = View.VISIBLE
                        adminAuthButton.visibility = View.VISIBLE
                        adminLogoutButton?.visibility = View.GONE
                    }
                }
            }, "guardian-admin-session-verify").start()
        }
        privateChannelAuth.addView(adminLogoutButton, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(6) })

        if (isPrivateUpdater) {
            privateChannelAuth.addView(text(
                if (developmentBuild) {
                    "개발판은 관리자 인증 후 설치할 버전을 선택하고, 업데이트 확인을 누르면 APK를 검증·다운로드합니다. 설치는 업데이트 설치 버튼과 Android 시스템 확인 후 진행됩니다."
                } else {
                    "정식판은 공식 HTTPS Release manifest, APK SHA-256, 패키지 ID, 버전 및 운영 서명 인증서를 검증한 뒤 Android 설치 화면을 엽니다."
                },
                11f, muted, false
            ).withTop(14))
        } else {
            privateChannelAuth.addView(text(
                "서버가 관리자 권한을 확인한 뒤 라이선스 발급·조회·정지 기능을 사용할 수 있습니다.",
                11f, muted, false
            ).withTop(14))
        }
        return settingsAccordion(sectionTitle, privateChannelAuth, plainHeader = true)
    }

    private fun buildPremium(body: LinearLayout) {
        val entitlement = LicenseEntitlementStore.current(this)
        val retainedLicense = LicenseEntitlementStore.currentForRefresh(this)
        val proActive = entitlement != null
        // DEBUG builds may preview Premium only while no verified entitlement is active.
        // Preview never grants or mutates a signed license entitlement.
        val developmentPreview = PremiumFeatureAccessPolicy.isDevelopmentPreview(proActive, BuildConfig.DEBUG)
        val apiReady = BuildConfig.LICENSE_API_BASE_URL.isNotBlank() &&
            BuildConfig.LICENSE_PUBLIC_KEY.isNotBlank()

        // Older app versions stored only the 24-hour refresh-token expiry.
        // Refresh once in the background so existing annual licenses immediately
        // receive the new signed licenseExpiresAt claim after the API is deployed.
        if (apiReady && entitlement != null &&
            !entitlement.hasExplicitLicenseExpiry
        ) {
            val displayPrefs = getSharedPreferences("guardian_license_display_v1", MODE_PRIVATE)
            val nowMillis = System.currentTimeMillis()
            val lastAttempt = displayPrefs.getLong("expiry_claim_refresh_attempt_at", 0L)
            if (nowMillis - lastAttempt >= 15 * 60 * 1000L) {
                displayPrefs.edit().putLong("expiry_claim_refresh_attempt_at", nowMillis).apply()
                thread(name = "guardian-license-expiry-claim-refresh") {
                    try {
                        LicenseApiClient.refresh(applicationContext)
                        runOnUiThread {
                            if (!isFinishing && !isDestroyed && currentTab == "premium") {
                                showTab("premium")
                            }
                        }
                    } catch (error: Exception) {
                        android.util.Log.w(
                            "GuardianLicense",
                            "Legacy license expiry refresh failed: ${SafeFailureSummary.codeFor(error)}"
                        )
                    }
                }
            }
        }

        body.addView(text("Guardian Premium", 26f, white, true))
        body.addView(text(
            "프리미엄 보안 기능과 PRO 라이선스를 한곳에서 관리합니다.",
            13f, muted, false
        ).withTop(5))

        body.addView(card(panel, 20).apply {
            setPadding(dp(18), dp(18), dp(18), dp(18))
            addView(text("GUARDIAN  /  PRO MEMBERSHIP", 10f, accent, true))
            addView(text(
                when {
                    proActive -> "PRO 프리미엄 라이선스가 활성화되어 있습니다"
                    developmentPreview -> "개발 미리보기 · 프리미엄 전체 화면 열림"
                    else -> "Guardian PRO로 보안 경험을 확장하세요"
                },
                19f, white, true
            ).withTop(12))
            addView(text(
                when {
                    proActive -> "서버 서명과 이 기기의 등록 정보를 확인했습니다."
                    retainedLicense != null -> "이전에 등록한 라이선스가 만료되었습니다. 상태를 갱신하거나 새 라이선스를 활성화하세요."
                    developmentPreview -> "개발 빌드에서는 라이선스 등록 없이 프리미엄 화면과 기능 구성을 미리 볼 수 있습니다. 실제 라이선스 권한은 별도로 검증됩니다."
                    else -> "현재 FREE 플랜을 사용 중입니다. 발급받은 PRO 라이선스 코드로 이 기기를 등록할 수 있습니다."
                },
                11f, muted, false
            ).withTop(7))
            addView(text(
                when {
                    proActive -> "PRO ACTIVE"
                    retainedLicense != null -> "LICENSE EXPIRED"
                    developmentPreview -> "PRO PREVIEW · 개발 전용"
                    else -> "FREE PLAN"
                },
                11f, if (proActive) accent else if (retainedLicense != null) Color.rgb(238, 176, 82) else muted, true
            ).withTop(14))
            if (proActive && entitlement != null) {
                val expiry = when {
                    entitlement.licenseExpiresAt >= 253402300799L -> "영구"
                    LicenseExpiryDisplay.requiresServerConfirmation(entitlement.hasExplicitLicenseExpiry) -> "실제 만료일 확인 중"
                    else -> SimpleDateFormat("yyyy.MM.dd HH:mm", Locale.getDefault())
                        .format(Date(entitlement.licenseExpiresAt * 1000L)) + " 까지"
                }
                addView(text("라이선스 유효 기간 · $expiry", 11f, white, false).withTop(6))
                if (LicenseExpiryDisplay.requiresServerConfirmation(entitlement.hasExplicitLicenseExpiry)) {
                    addView(text(
                        "기존 인증 토큰의 만료 시각만 확인된 상태입니다. 서버에서 실제 라이선스 기간을 다시 확인하면 정확한 만료일이 표시됩니다.",
                        10f, muted, false
                    ).withTop(5))
                }
            }
            addView(Button(this@MainActivity).apply {
                text = when {
                    proActive -> "PRO 라이선스 관리"
                    retainedLicense != null -> "PRO 라이선스 갱신"
                    else -> "PRO 라이선스 활성화"
                }
                isAllCaps = false
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(bg)
                background = shape(accent, 12)
                setOnClickListener {
                    if (proActive) {
                        showTab("premium", focusLicenseManagement = true)
                        premiumLicenseManagementSection?.let { section ->
                            // Post from the actual accordion so scrolling waits until
                            // the rebuilt premium screen has attached and laid it out.
                            section.post {
                                contentScrollView?.smoothScrollTo(0, section.top)
                            }
                        }
                    } else {
                        showTab("premium", focusLicenseActivation = true)
                    }
                }
            }, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(16) })
        }.withTop(16))

        buildLicenseActivationSection(body)

        body.addView(text("멤버십 상태", 18f, white, true).withTop(22))
        body.addView(infoRow(
            "현재 이용 플랜",
            if (proActive) "기기 바인딩 및 서버 서명 검증 완료" else "PRO 라이선스 미활성화",
            if (proActive) "PRO" else "FREE",
            if (proActive) accent else muted
        ))
        body.addView(infoRow(
            "라이선스 서버",
            if (apiReady) "앱에 검증용 공개키와 API 주소가 설정되어 있습니다." else "운영 서버 또는 서명 공개키 설정이 필요합니다.",
            if (apiReady) "연결 설정됨" else "미설정",
            if (apiReady) accent else Color.rgb(238, 176, 82)
        ))
        body.addView(infoRow(
            "기기 등록",
            if (proActive) "이 기기에 발급된 서명 토큰을 확인했습니다." else "활성화 시 이 기기에 연결된 라이선스를 발급합니다.",
            if (proActive) "확인됨" else "대기",
            if (proActive) accent else muted
        ))

        body.addView(text(
            PremiumFeatureAccessPolicy.featureSectionTitle(proActive),
            18f, white, true
        ).withTop(24))
        body.addView(text(
            when {
                proActive -> "유효한 PRO 라이선스가 등록되어 실제 PRO 기능을 사용할 수 있습니다."
                developmentPreview -> "개발 미리보기 모드 · 라이선스 권한을 부여하지 않으며, 실제 엔진 연결 상태를 각 항목에 표시합니다."
                else -> "라이선스 활성화 후 이용할 수 있는 프리미엄 기능입니다."
            },
            11f, muted, false
        ).withTop(5))
        body.addView(card(panel, 16).apply {
            setPadding(dp(15), dp(15), dp(15), dp(15))
            addView(text("피싱 링크 · APK 위험 신호 검사", 15f, white, true))
            addView(text(
                "URL 휴리스틱과 APK Manifest·서명·DEX 민감 API 문자열을 기기 안에서 검사합니다. DEX 검사는 API 참조 단서만 찾으며 메서드 디컴파일·실행 행위 분석·온라인 평판 조회는 수행하지 않습니다.",
                11f, muted, false
            ).withTop(6))
            addView(text("URL 휴리스틱 + APK 파일·설치 앱 정적 분석 연결", 10f, Color.rgb(238, 176, 82), true).withTop(9))
        }.withTop(10))
        body.addView(card(panel, 16).apply {
            setPadding(dp(15), dp(15), dp(15), dp(15))
            addView(text("서명 기반 PRO 라이선스", 15f, white, true))
            addView(text(
                "서버가 발급한 기기 바인딩 토큰을 앱에 고정된 RSA 공개키로 검증합니다. 만료된 라이선스는 PRO 권한을 부여하지 않습니다.",
                11f, muted, false
            ).withTop(6))
            addView(text(
                if (proActive) "현재 이 기기에서 검증 완료" else "라이선스 활성화 후 검증",
                10f, if (proActive) accent else muted, true
            ).withTop(9))
        }.withTop(8))

        var profilePreviewTarget: View? = null
        var riskPreviewTarget: View? = null
        var reportPreviewTarget: View? = null
        fun scrollToPreviewTarget(target: View?) {
            if (target == null) return
            val scroll = contentScrollView ?: return
            var node: View = target
            var offsetY = 0
            while (node !== scroll) {
                offsetY += node.top
                node = node.parent as? View ?: return
            }
            scroll.post { scroll.smoothScrollTo(0, offsetY) }
        }
        val previewFeatures = listOf(
            Triple("고급 광고·추적 차단", "필터 엔진 기반 차단 정책과 사용자 규칙을 확장하는 기능", "필터 엔진 기반 · 적용 범위 검증 필요"),
            Triple("앱별 세밀한 보호 제어", "앱 단위 보호 제외와 예외 정책을 관리하는 기능", "앱별 제외·자동 일시중지 구현 · 실기기 호환성 검증 필요"),
            Triple("DNS 활동 요약·분석", "차단 이벤트 요약, 누적·일별 통계 및 최근 차단 도메인 확인", "로컬 분석 엔진 연결 완료 · 실기기 정확도 검증 필요"),
            Triple("보안 프로필 및 자동화", "DNS 보호 정책을 프리셋으로 묶어 빠르게 적용하는 기능", "수동·전원 상태 기반 자동 전환 구현 · 실기기 전환/필터 갱신 검증 대기"),
            Triple("피싱 링크·APK 위험 신호 검사", "오프라인 URL 휴리스틱과 APK Manifest·서명·DEX API 문자열 분석", "URL 휴리스틱 및 APK Manifest/DEX 문자열 정적 검사 구현 · 실기기 검증 대기"),
            Triple("프리미엄 리포트 및 통계", "기기 누적 DNS 통계와 최근 7일 DNS 추이를 요약하는 기능", "누적 리포트 · 일별 통계 연결 완료")
        )
        if (!proActive) {
            previewFeatures.forEach { (name, description, status) ->
                body.addView(card(panel, 14).apply {
                    setPadding(dp(15), dp(14), dp(15), dp(14))
                    addView(text(name, 14f, white, true))
                    addView(text(description, 11f, muted, false).withTop(5))
                    addView(text(status, 10f, Color.rgb(238, 176, 82), true).withTop(8))
                    addView(Button(this@MainActivity).apply {
                        text = if (developmentPreview) "기능 열기" else "라이선스 활성화"
                        contentDescription = if (developmentPreview) "$name 기능 열기" else "$name 라이선스 활성화"
                        isAllCaps = false
                        textSize = 12f
                        setTextColor(bg)
                        background = shape(accent, 9)
                        setOnClickListener {
                            if (PremiumPreviewNavigationPolicy.requiresLicenseActivation(proActive, developmentPreview)) {
                                showTab("premium", focusLicenseActivation = true)
                            } else {
                                when (PremiumPreviewNavigationPolicy.destinationForPreview(name)) {
                                    "rules" -> showTab("rules")
                                    "app-exclusions" -> showTab("app-exclusions")
                                    "activity" -> showTab("activity")
                                    "profile" -> scrollToPreviewTarget(profilePreviewTarget)
                                    "risk" -> scrollToPreviewTarget(riskPreviewTarget)
                                    "report" -> scrollToPreviewTarget(reportPreviewTarget)
                                    else -> Unit
                                }
                            }
                        }
                    }, LinearLayout.LayoutParams(-1, dp(38)).apply { topMargin = dp(10) })
                }.withTop(8))
            }
        }

        // Production access is granted only by a currently verified signed
        // entitlement. DEBUG builds may preview the UI and local engines.
        if (proActive || developmentPreview) {
            val threatEvents = PremiumDnsThreatEventStore.recent(this, 5)
            body.addView(text("실시간 DNS 위협 신호", 18f, white, true).withTop(22))
            body.addView(card(panel, 14).apply {
                setPadding(dp(15), dp(14), dp(15), dp(14))
                addView(text(
                    "최근 로컬 기록 ${DnsStatsNumberFormatter.format(PremiumDnsThreatEventStore.total(this@MainActivity).toLong())}개 · 최대 50개 보관",
                    10f, muted, false
                ))
                if (threatEvents.isEmpty()) {
                    addView(text(
                        "현재 저장된 의심 DNS 신호가 없습니다. 신호가 탐지되면 이 기기에만 기록됩니다.",
                        11f, muted, false
                    ).withTop(8))
                } else {
                    threatEvents.forEach { event ->
                        val level = if (event.level == PremiumDnsThreatLevel.HIGH) "높은 주의" else "검토 필요"
                        val outcome = if (event.blocked) "필터 차단" else "DNS 전달 후 신호 기록"
                        val at = SimpleDateFormat("MM.dd HH:mm", Locale.getDefault())
                            .format(Date(event.timestampMillis))
                        addView(text(
                            "$level · ${event.domain}",
                            12f, if (event.level == PremiumDnsThreatLevel.HIGH) Color.rgb(238, 126, 105) else Color.rgb(238, 176, 82), true
                        ).withTop(10))
                        addView(text(
                            "$outcome · ${at} · ${event.occurrences}회",
                            10f, muted, false
                        ).withTop(3))
                        addView(text(event.indicators.joinToString(" · "), 10f, muted, false).withTop(3))
                    }
                }
                addView(text(
                    "기기 내부 DNS 질의의 도메인 형태와 차단 규칙을 분석하는 휴리스틱입니다. 자동 차단 결정을 변경하지 않으며, 악성 도메인 확정 판정이 아닙니다.",
                    10f, muted, false
                ).withTop(10))
            }.withTop(8))
        }


        if (!PremiumFeatureAccessPolicy.canAccess(proActive, developmentPreview)) {
            body.addView(card(panel, 16).apply {
                setPadding(dp(16), dp(16), dp(16), dp(16))
                addView(text("PRO 라이선스 활성화 필요", 15f, white, true))
                addView(text(
                    "프리미엄 URL 분석과 DNS 리포트는 유효한 PRO 라이선스가 확인된 기기에서 사용할 수 있습니다. 개발 미리보기는 정식 배포 빌드에서 제공되지 않습니다.",
                    11f, muted, false
                ).withTop(7))
                addView(Button(this@MainActivity).apply {
                    text = "PRO 라이선스 활성화"
                    isAllCaps = false
                    setTextColor(bg)
                    typeface = Typeface.DEFAULT_BOLD
                    background = shape(accent, 12)
                    setOnClickListener { showTab("premium", focusLicenseActivation = true) }
                }, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(12) })
            }.withTop(14))
            return
        }

        // Apply a tested preset to the existing DNS filter controls. Optional
        // power-context automation is handled by GuardianVpnService and remains opt-in.
        val profilePrefs = getSharedPreferences(GuardianVpnService.PREFS, MODE_PRIVATE)
        val currentSecurityProfile = PremiumSecurityProfilePolicy.profileForFilterSettings(
            FilterListManager.selectedProfile(this).key,
            profilePrefs.getBoolean(FilterListManager.KEY_SECURITY_ENABLED, false),
            profilePrefs.getBoolean(FilterListManager.KEY_ANDROID_ADS_ENABLED, false)
        )
        body.addView(card(panel, 16).apply {
            setPadding(dp(15), dp(15), dp(15), dp(15))
            addView(text("보안 프로필 간편 적용", 15f, white, true))
            addView(text(
                "프로필을 선택하면 DNS 필터 소스와 보안·앱 광고 필터 설정을 함께 변경하고 필터 갱신을 시작합니다. 적용은 사용자가 직접 선택합니다.",
                11f, muted, false
            ).withTop(6))
            premiumProfileStatusValue = text(
                "현재 설정: ${currentSecurityProfile?.label ?: "직접 설정"}",
                11f, accent, true
            ).withTop(9) as TextView
            addView(premiumProfileStatusValue!!)
            val autoContextEnabled = profilePrefs.getBoolean(
                GuardianVpnService.KEY_AUTO_CONTEXT_PROFILE, false
            )
            val canAutoContext = proActive && entitlement != null
            val networkAutomationEnabled = profilePrefs.getBoolean(
                PremiumProfileAutomationManager.KEY_ENABLED, false
            )
            val canNetworkAutomation = (proActive && entitlement != null) || developmentPreview
            lateinit var autoContextButton: Button
            lateinit var networkAutomationButton: Button
            lateinit var profileRow: LinearLayout

            fun refreshAutomationControls() {
                val contextOn = profilePrefs.getBoolean(GuardianVpnService.KEY_AUTO_CONTEXT_PROFILE, false)
                val networkOn = profilePrefs.getBoolean(PremiumProfileAutomationManager.KEY_ENABLED, false)
                autoContextButton.text = when {
                    !canAutoContext -> "PRO 라이선스 필요"
                    contextOn -> "켬"
                    else -> "끔"
                }
                autoContextButton.setTextColor(if (canAutoContext && contextOn) bg else white)
                autoContextButton.background = shape(if (canAutoContext && contextOn) accent else panel, 10)
                autoContextButton.isEnabled = canAutoContext
                autoContextButton.alpha = if (canAutoContext) 1f else 0.55f
                networkAutomationButton.text = when {
                    !canNetworkAutomation -> "PRO 라이선스 필요"
                    networkOn -> "켬"
                    else -> "끔"
                }
                networkAutomationButton.setTextColor(if (canNetworkAutomation && networkOn) bg else white)
                networkAutomationButton.background = shape(if (canNetworkAutomation && networkOn) accent else panel, 10)
                networkAutomationButton.isEnabled = canNetworkAutomation
                networkAutomationButton.alpha = if (canNetworkAutomation) 1f else 0.55f
                for (index in 0 until profileRow.childCount) {
                    profileRow.getChildAt(index).isEnabled =
                        PremiumProfileAutomationPolicy.canManuallySelectProfile(networkOn)
                    profileRow.getChildAt(index).alpha =
                        if (PremiumProfileAutomationPolicy.canManuallySelectProfile(networkOn)) 1f else 0.55f
                }
            }

            val contextCard = card(panel2, 12).apply {
                setPadding(dp(12), dp(12), dp(12), dp(12))
                addView(text("전원·배터리 상태별 자동 전환", 13f, white, true))
                addView(text(
                    "충전 중에는 강력, 일반 사용 중에는 균형, 절전 모드 또는 배터리 20% 이하에서는 가벼움 프로필을 적용합니다. VPN 보호가 실행 중일 때 동작합니다.",
                    10f, muted, false
                ).withTop(5))
                autoContextButton = Button(this@MainActivity).apply {
                    isAllCaps = false
                    textSize = 12f
                    setOnClickListener {
                        val enabled = !profilePrefs.getBoolean(GuardianVpnService.KEY_AUTO_CONTEXT_PROFILE, false)
                        val saved = profilePrefs.edit()
                            .putBoolean(GuardianVpnService.KEY_AUTO_CONTEXT_PROFILE, enabled)
                            .remove("premium_auto_context_profile_applied")
                            .commit()
                        if (!saved) {
                            Toast.makeText(this@MainActivity, "상황별 자동 전환 설정을 저장하지 못했습니다.", Toast.LENGTH_LONG).show()
                            return@setOnClickListener
                        }
                        if (GuardianVpnService.isTunnelActive()) {
                            startService(Intent(this@MainActivity, GuardianVpnService::class.java).apply {
                                action = GuardianVpnService.ACTION_CONTEXT_PROFILE_REFRESH
                            })
                        }
                        refreshAutomationControls()
                    }
                }
                addView(autoContextButton, LinearLayout.LayoutParams(-1, dp(42)).apply { topMargin = dp(8) })
            }
            addView(contextCard, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })

            val networkCard = card(panel2, 12).apply {
                setPadding(dp(12), dp(12), dp(12), dp(12))
                addView(text("네트워크 요금제별 자동 전환", 13f, white, true))
                addView(text(
                    "종량제 연결에서는 가벼움, 비종량제 연결에서는 균형 프로필을 적용합니다. 상태가 불명확하면 변경하지 않으며 보안 필터는 계속 유지됩니다.",
                    10f, muted, false
                ).withTop(5))
                networkAutomationButton = Button(this@MainActivity).apply {
                    contentDescription = "네트워크 상태별 보안 프로필 자동 전환"
                    isAllCaps = false
                    textSize = 12f
                    setOnClickListener {
                        val enabled = !profilePrefs.getBoolean(PremiumProfileAutomationManager.KEY_ENABLED, false)
                        val editor = profilePrefs.edit().putBoolean(PremiumProfileAutomationManager.KEY_ENABLED, enabled)
                        if (!enabled) {
                            editor.remove(PremiumProfileAutomationManager.KEY_LAST_NETWORK_CLASS)
                        }
                        if (!editor.commit()) {
                            Toast.makeText(this@MainActivity, "네트워크 자동 전환 설정을 저장하지 못했습니다.", Toast.LENGTH_LONG).show()
                            return@setOnClickListener
                        }
                        if (GuardianVpnService.isTunnelActive()) {
                            startService(Intent(this@MainActivity, GuardianVpnService::class.java).apply {
                                action = GuardianVpnService.ACTION_RELOAD_RULES
                            })
                        }
                        refreshAutomationControls()
                    }
                }
                addView(networkAutomationButton, LinearLayout.LayoutParams(-1, dp(42)).apply { topMargin = dp(8) })
            }
            addView(networkCard, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
            addView(text(
                "두 자동 전환은 독립적으로 켜고 끌 수 있습니다. 동시에 켜면 배터리 절전·20% 이하는 가벼움, 충전 중은 강력, 그 외에는 네트워크 요금제에 따라 가벼움 또는 균형을 적용합니다.",
                10f, muted, false
            ).withTop(7))

            profileRow = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            premiumProfileButtons = profileRow
            addView(text("수동 보안 프로필 선택", 13f, white, true).withTop(12))
            addView(text(
                "네트워크 요금제 자동 전환이 꺼져 있으면 직접 선택할 수 있습니다. 전원·배터리 자동 전환이 켜져 있으면 해당 조건에서 프로필이 다시 바뀔 수 있습니다.",
                10f, muted, false
            ).withTop(3))
            PremiumSecurityProfilePolicy.profiles.forEach { profile ->
                profileRow.addView(Button(this@MainActivity).apply {
                    text = profile.label
                    isAllCaps = false
                    textSize = 12f
                    maxLines = 1
                    isEnabled = !networkAutomationEnabled
                    alpha = if (networkAutomationEnabled) 0.55f else 1f
                    setTextColor(if (currentSecurityProfile?.key == profile.key) bg else white)
                    background = shape(
                        if (currentSecurityProfile?.key == profile.key) accent else panel,
                        10
                    )
                    setOnClickListener {
                        val profileEditor = profilePrefs.edit()
                            .putString(FilterListManager.KEY_FILTER_PROFILE, profile.filterProfileKey)
                            .putString("premium_security_profile", profile.key)
                        profileEditor.putBoolean(
                            FilterListManager.KEY_SECURITY_ENABLED,
                            OptionalFilterProfilePolicy.resolve(
                                profile.securityFilterEnabled,
                                profilePrefs.getBoolean(FilterListManager.KEY_SECURITY_ENABLED, false),
                                profilePrefs.getBoolean("security_filter_user_choice_v1", false)
                            )
                        )
                        profileEditor.putBoolean(
                            FilterListManager.KEY_ANDROID_ADS_ENABLED,
                            OptionalFilterProfilePolicy.resolve(
                                profile.androidAdsFilterEnabled,
                                profilePrefs.getBoolean(FilterListManager.KEY_ANDROID_ADS_ENABLED, false),
                                profilePrefs.getBoolean("android_ads_filter_user_choice_v1", false)
                            )
                        )
                        profileEditor.apply()
                        // Update the selected state in place. Rebuilding the Premium
                        // tab here via showTab() resets the ScrollView to the top and
                        // steals focus from the quick-apply profile row.
                        for (index in 0 until profileRow.childCount) {
                            val profileButton = profileRow.getChildAt(index) as? Button ?: continue
                            val selected = PremiumSecurityProfilePolicy.profiles
                                .getOrNull(index)?.key == profile.key
                            profileButton.setTextColor(if (selected) bg else white)
                            profileButton.background = shape(if (selected) accent else panel, 10)
                            profileButton.isSelected = selected
                        }
                        setFilterUpdateStatus("${profile.label} 프로필을 적용했습니다. 필터 목록을 갱신합니다.")
                        startFilterUpdate()
                    }
                }, LinearLayout.LayoutParams(0, dp(46), 1f).apply {
                    marginStart = dp(3)
                    marginEnd = dp(3)
                })
            }
            addView(profileRow, LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(8) })
            profilePreviewTarget = profileRow
            addView(text(
                "프로필은 DNS 필터 목록과 보안·앱 광고 보호 설정을 함께 적용합니다. 자동 전환은 기기의 DNS 필터 정책만 바꾸며 앱별 트래픽 전체를 검사하지 않습니다.",
                10f, muted, false
            ).withTop(8))
            refreshAutomationControls()

        }.withTop(14))

        body.addView(card(panel, 16).apply {
            riskPreviewTarget = this
            setPadding(dp(15), dp(15), dp(15), dp(15))
            addView(text("피싱 의심 URL 검사", 15f, white, true))
            addView(text(
                "인터넷 조회 없이 주소 형식, 비표준 IP 표기, 국제화 도메인, URL 단축기, 브랜드 사칭 단서 등을 기기 안에서 분석합니다. 평판 조회나 악성코드 확정 판정은 아닙니다.",
                11f, muted, false
            ).withTop(6))
            addView(Button(this@MainActivity).apply {
                text = "URL 안전 신호 검사"
                contentDescription = "URL 안전 신호 검사 열기"
                isAllCaps = false
                setTextColor(bg)
                typeface = Typeface.DEFAULT_BOLD
                background = shape(accent, 12)
                setOnClickListener {
                    if (LicenseEntitlementStore.current(this@MainActivity) == null && !BuildConfig.DEBUG) {
                        Toast.makeText(this@MainActivity, "URL 위험 신호 검사는 PRO 라이선스 활성화 후 이용할 수 있습니다.", Toast.LENGTH_LONG).show()
                        showTab("premium", focusLicenseActivation = true)
                        return@setOnClickListener
                    }
                    val urlInput = EditText(this@MainActivity).apply {
                        hint = "https://example.com"
                        contentDescription = "URL 위험 신호 검사 입력란"
                        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
                        setSingleLine(true)
                        setTextColor(white)
                        setHintTextColor(muted)
                        setPadding(dp(12), dp(10), dp(12), dp(10))
                        background = shape(inputSurface, 10).apply { setStroke(dp(1), inputStroke) }
                    }
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("검사할 URL 입력")
                        .setView(urlInput)
                        .setNegativeButton("취소", null)
                        .setPositiveButton("검사") { _, _ ->
                            val result = PremiumUrlRiskScanner.scan(urlInput.text.toString())
                            val levelText = when (result.level) {
                                UrlRiskLevel.LOW -> "낮음 · 뚜렷한 위험 신호 없음"
                                UrlRiskLevel.REVIEW -> "주의 · 추가 확인 권장"
                                UrlRiskLevel.HIGH -> "높음 · 열기 전 주소 확인 필요"
                            }
                            val details = buildString {
                                appendLine("분석 결과: $levelText")
                                appendLine("호스트: ${result.host ?: "확인할 수 없음"}")
                                appendLine("입력 형식: ${if (result.valid) "해석 가능" else "잘못된 주소"}")
                                appendLine()
                                if (result.indicators.isEmpty()) append("탐지된 휴리스틱 신호가 없습니다.")
                                else result.indicators.forEach { appendLine("• $it") }
                                appendLine()
                                append("주의: 이 결과는 오프라인 휴리스틱 참고 정보이며 안전을 보증하거나 악성 여부를 확정하지 않습니다.")
                            }
                            AlertDialog.Builder(this@MainActivity)
                                .setTitle("Guardian URL 분석")
                                .setMessage(details)
                                .setPositiveButton("확인", null)
                                .show()
                        }
                        .show()
                        .apply {
                            getButton(AlertDialog.BUTTON_POSITIVE)?.apply {
                                setTextColor(accent)
                                contentDescription = "URL 검사 실행"
                            }
                            getButton(AlertDialog.BUTTON_NEGATIVE)?.setTextColor(muted)
                        }
                }
            }, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(12) })
            addView(text(
                "APK 권한·서명·Manifest 노출 정보와 DEX 내부의 민감 API 문자열 참조를 기기 안에서 제한적으로 검사합니다. 앱을 실행하지 않으며 API 참조는 악성 행위의 증거가 아닙니다.",
                11f, muted, false
            ).withTop(12))
            addView(Button(this@MainActivity).apply {
                text = "APK 파일 정적 검사"
                isAllCaps = false
                setTextColor(bg)
                typeface = Typeface.DEFAULT_BOLD
                background = shape(accent, 12)
                setOnClickListener {
                    if (LicenseEntitlementStore.current(this@MainActivity) == null && !BuildConfig.DEBUG) {
                        Toast.makeText(this@MainActivity, "APK 정적 검사는 PRO 라이선스 활성화 후 이용할 수 있습니다.", Toast.LENGTH_LONG).show()
                        showTab("premium", focusLicenseActivation = true)
                        return@setOnClickListener
                    }
                    val picker = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "application/vnd.android.package-archive"
                    }
                    startActivityForResult(picker, REQUEST_PREMIUM_APK)
                }
            }, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(8) })
            addView(Button(this@MainActivity).apply {
                text = "설치 앱 권한·서명·코드 점검"
                contentDescription = "설치 앱 권한 서명 코드 점검 열기"
                isAllCaps = false
                setTextColor(bg)
                typeface = Typeface.DEFAULT_BOLD
                background = shape(accent, 12)
                setOnClickListener { showPremiumAppSecurityScan() }
            }, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(8) })
        }.withTop(14))

        body.addView(card(panel, 16).apply {
            reportPreviewTarget = this
            setPadding(dp(15), dp(15), dp(15), dp(15))
            addView(text("DNS 보호 리포트", 15f, white, true))
            addView(text(
                "기기 내 누적·일별 DNS 카운터로 보호 현황을 요약합니다. 날짜별 통계에는 도메인이나 앱 식별자를 저장하지 않습니다.",
                11f, muted, false
            ).withTop(6))
            val dnsPrefs = getSharedPreferences(GuardianVpnService.PREFS, MODE_PRIVATE)
            val recentSummary = DnsActivitySummary.recentBlockedDomains(
                dnsPrefs.getString(GuardianVpnService.KEY_DNS_RECENT, null)
            )
            val dailyStats = dnsPrefs.all.entries.mapNotNull { (key, value) ->
                if (!key.startsWith(PremiumDailyStatsStore.KEY_PREFIX)) return@mapNotNull null
                val date = key.removePrefix(PremiumDailyStatsStore.KEY_PREFIX)
                val raw = value as? String ?: return@mapNotNull null
                date to PremiumDailyStatsStore.parse(raw)
            }.toMap()
            val dailyTrend = PremiumDailyStatsStore.recentTrend(dailyStats, 7)
            addView(text("최근 차단 도메인", 12f, accent, true).withTop(12))
            addView(text(recentSummary, 11f, white, false).withTop(5))
            addView(text("최근 7일 DNS 추이", 12f, accent, true).withTop(12))
            addView(text(dailyTrend, 11f, white, false).withTop(5))
            addView(Button(this@MainActivity).apply {
                text = "상세 리포트 보기"
                isAllCaps = false
                setTextColor(bg)
                typeface = Typeface.DEFAULT_BOLD
                background = shape(accent, 12)
                setOnClickListener {
                    val report = PremiumReportBuilder.build(
                        PremiumReportSnapshot(
                            totalQueries = dnsPrefs.getLong(GuardianVpnService.KEY_DNS_QUERIES, 0L),
                            blockedQueries = dnsPrefs.getLong(GuardianVpnService.KEY_DNS_BLOCKED, 0L),
                            forwardedQueries = dnsPrefs.getLong(GuardianVpnService.KEY_DNS_FORWARDED, 0L),
                            failedQueries = dnsPrefs.getLong(GuardianVpnService.KEY_DNS_FAILED, 0L),
                            adBlocked = dnsPrefs.getLong(GuardianVpnService.KEY_DNS_AD_BLOCKED, 0L),
                            trackerBlocked = dnsPrefs.getLong(GuardianVpnService.KEY_DNS_TRACKER_BLOCKED, 0L),
                            otherBlocked = dnsPrefs.getLong(GuardianVpnService.KEY_DNS_OTHER_BLOCKED, 0L),
                            protectionActive = dnsPrefs.getBoolean(GuardianVpnService.KEY_ACTIVE, false)
                        ),
                        System.currentTimeMillis(),
                        dailyTrend
                    )
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("Guardian Premium · DNS 리포트")
                        .setMessage(report)
                        .setNegativeButton("닫기", null)
                        .setPositiveButton("리포트 복사") { _, _ ->
                            val clipboard = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                            clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Guardian DNS report", report))
                            Toast.makeText(this@MainActivity, "리포트를 클립보드에 복사했습니다.", Toast.LENGTH_SHORT).show()
                        }
                        .show()
                        .apply {
                            getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(accent)
                            getButton(AlertDialog.BUTTON_NEGATIVE)?.setTextColor(muted)
                        }
                }
            }, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(12) })
        }.withTop(14))

        body.addView(text(
            "리포트는 기기 내부 DNS 누적·일별 카운터만 사용합니다. 일별 통계는 최근 30일만 보관하며 도메인·앱 식별자를 포함하지 않습니다. 최근 차단 도메인 요약은 활동 화면의 제한된 최근 기록 범위에 한정됩니다.",
            10f, muted, false
        ).withTop(14))
    }

    private fun showPremiumAppSecurityScan() {
        // Installed-app inspection is PRO-gated in release builds; DEBUG is a non-entitling preview.
        if (LicenseEntitlementStore.current(this) == null && !BuildConfig.DEBUG) {
            Toast.makeText(this, "설치 앱 보안 점검은 PRO 라이선스 활성화 후 이용할 수 있습니다.", Toast.LENGTH_LONG).show()
            showTab("premium", focusLicenseActivation = true)
            return
        }
        val progress = AlertDialog.Builder(this)
            .setTitle("설치 앱 보안 점검")
            .setMessage("설치된 사용자 앱의 권한·서명 메타데이터와 APK DEX 위험 API 참조를 기기 안에서 확인하고 있습니다.")
            .create()
        progress.setCancelable(false)
        progress.show()
        Thread({
            val result = runCatching { PremiumAppSecurityScanner.scan(this) }
            runOnUiThread {
                progress.dismiss()
                if (isFinishing || isDestroyed) return@runOnUiThread
                val summary = result.getOrElse {
                    Toast.makeText(this, "설치 앱 점검을 완료하지 못했습니다. 앱 목록 권한과 Android 상태를 확인해 주세요.", Toast.LENGTH_LONG).show()
                    return@runOnUiThread
                }
                val details = PremiumAppSecurityReportBuilder.build(summary)
                AlertDialog.Builder(this)
                    .setTitle("설치 앱 보안 점검 결과")
                    .setMessage(details)
                    .setNeutralButton("결과 복사") { _, _ ->
                        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Guardian App Security Scan", details))
                        Toast.makeText(this, "점검 결과를 복사했습니다.", Toast.LENGTH_SHORT).show()
                    }
                    .setNegativeButton("공유") { _, _ ->
                        val shareIntent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_SUBJECT, "Guardian 설치 앱 보안 점검")
                            putExtra(Intent.EXTRA_TEXT, details)
                        }
                        startActivity(Intent.createChooser(shareIntent, "점검 결과 공유"))
                    }
                    .setPositiveButton("확인", null)
                    .show()
            }
        }, "guardian-premium-app-scan").start()
    }

    private fun buildSettings(body: LinearLayout) {
        val sections = listOf(
            Triple("general", "⚙", "일반"),
            Triple("filtering", "⛨", "필터링"),
            Triple("filter-sources", "⌫", "보호 및 필터 소스 삭제"),
            Triple("premium", "◇", GuardianNavigation.LICENSE_PREMIUM_LABEL),
            Triple("support", "?", "고객 지원"),
            Triple("admin", "♙", "관리자"),
            Triple("info", "ⓘ", "정보"),
            Triple("exit", "⏻", "앱 종료")
        )
        val prefs = getSharedPreferences(UI_STATE_PREFS, MODE_PRIVATE)
        val selected = prefs.getString("settings_selected_section_v1", "general")
            ?.takeIf { value -> sections.any { it.first == value } } ?: "general"
        val compactRail = resources.configuration.screenWidthDp < 600

        body.addView(text("설정", 25f, white, true))
        body.addView(text("왼쪽 항목을 선택하면 오른쪽에 세부 설정이 표시됩니다.", 12f, muted, false).withTop(4))

        val workspace = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
        }
        val rail = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(4), dp(6), dp(4), dp(6))
            background = shape(panel, 14)
        }
        sections.forEach { (key, glyph, label) ->
            val active = key == selected
            rail.addView(card(
                if (active) palette.selectionSurface else panel, 11
            ).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(4), dp(7), dp(4), dp(7))
                minimumHeight = dp(64)
                addView(text(glyph, 20f, if (active) Color.WHITE else white, true).apply {
                    gravity = Gravity.CENTER
                    contentDescription = label
                })
                if (!compactRail) {
                    addView(text(label, 9f, if (active) Color.WHITE else muted, active).apply {
                        gravity = Gravity.CENTER
                        maxLines = 2
                    }.withTop(3))
                }
                isClickable = true
                isFocusable = true
                contentDescription = "${label.replace("\\n", " ")} 설정"
                setOnClickListener {
                    prefs.edit().putString("settings_selected_section_v1", key).apply()
                    showTab("settings")
                }
            }.withTop(5), LinearLayout.LayoutParams(-1, dp(66)))
        }
        workspace.addView(rail, LinearLayout.LayoutParams(dp(if (compactRail) 58 else 104), -1))

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(18))
            background = shape(panel, 14)
        }
        when (selected) {
            "filtering" -> buildRules(content)
            "filter-sources" -> buildFilterSourceMaintenance(content)
            "premium" -> buildPremium(content)
            "support" -> buildSettingsSupport(content)
            "admin" -> buildAdmin(content)
            "info" -> buildSettingsInfo(content)
            "exit" -> buildExitSettings(content)
            else -> buildSettingsGeneral(content)
        }
        // Keep the category rail fixed while only the selected detail pane scrolls.
        // The previous single outer ScrollView scrolled the rail off-screen and
        // left an empty strip, making the remaining categories unreachable.
        val detailScroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            addView(content, FrameLayout.LayoutParams(-1, -2))
        }
        workspace.addView(detailScroll, LinearLayout.LayoutParams(0, -1, 1f).apply {
            leftMargin = dp(8)
        })
        body.addView(workspace, LinearLayout.LayoutParams(-1, 0, 1f).apply {
            topMargin = dp(12)
        })
    }

    private fun refreshPremiumProfileStatus() {
        val prefs = getSharedPreferences(GuardianVpnService.PREFS, MODE_PRIVATE)
        val selected = PremiumSecurityProfilePolicy.profileForFilterSettings(
            FilterListManager.selectedProfile(this).key,
            prefs.getBoolean(FilterListManager.KEY_SECURITY_ENABLED, false),
            prefs.getBoolean(FilterListManager.KEY_ANDROID_ADS_ENABLED, false)
        )
        premiumProfileStatusValue?.text = "현재 설정: ${selected?.label ?: "직접 설정"}"
        val row = premiumProfileButtons ?: return
        PremiumSecurityProfilePolicy.profiles.forEachIndexed { index, profile ->
            val button = row.getChildAt(index) as? Button ?: return@forEachIndexed
            val active = selected?.key == profile.key
            button.setTextColor(if (active) bg else white)
            button.background = shape(if (active) accent else panel, 10)
            button.isSelected = active
        }
    }

    private fun buildFilterSourceMaintenance(body: LinearLayout) {
        body.addView(text("보호 및 필터 소스 삭제", 25f, white, true))
        body.addView(text(
            "다운로드된 광고·추적, 의심·추적 도메인, Android 앱 광고 필터 캐시를 별도로 삭제합니다. 사용자 차단·허용 규칙과 필터 선택 설정은 유지됩니다.",
            12f, muted, false
        ).withTop(5))

        val vpnPrefs = getSharedPreferences(GuardianVpnService.PREFS, MODE_PRIVATE)
        val protectionActive = ProtectionState.isActive(
            vpnPrefs.getBoolean(GuardianVpnService.KEY_ACTIVE, false),
            GuardianVpnService.isTunnelActive()
        )
        val hasBaseCache = FilterListManager.hasCachedList(this)
        val hasSecurityCache = FilterListManager.hasCachedSecurityList(this)
        val hasAndroidAdsCache = FilterListManager.hasCachedAndroidAdsList(this)
        body.addView(infoRow(
            "광고·추적 필터",
            "선택 프로필의 다운로드 캐시",
            if (hasBaseCache) "캐시 있음" else "캐시 없음",
            if (hasBaseCache) accent else muted
        ).withTop(14))
        body.addView(infoRow(
            "의심·추적 도메인 필터",
            "Steven Black 개별 hosts 목록 캐시",
            if (hasSecurityCache) "캐시 있음" else "캐시 없음",
            if (hasSecurityCache) accent else muted
        ))
        body.addView(infoRow(
            "Android 앱 광고 필터",
            "AWAvenue 앱 광고 SDK 캐시",
            if (hasAndroidAdsCache) "캐시 있음" else "캐시 없음",
            if (hasAndroidAdsCache) accent else muted
        ))

        val feedback = text(
            if (protectionActive) "안전한 삭제를 위해 먼저 홈 화면에서 DNS 보호를 중지하세요."
            else "삭제 시 보호를 중지한 상태여야 합니다. 다음 필터 업데이트에서 다시 다운로드할 수 있습니다.",
            11f, if (protectionActive) Color.rgb(238, 176, 82) else muted, false
        ).withTop(14) as TextView
        body.addView(feedback)
        body.addView(Button(this).apply {
            text = "보호 및 필터 소스 삭제"
            isAllCaps = false
            setTextColor(white)
            background = shape(panel2, 12)
            isEnabled = !protectionActive
            alpha = if (isEnabled) 1f else 0.48f
            setOnClickListener {
                val stillActive = ProtectionState.isActive(
                    vpnPrefs.getBoolean(GuardianVpnService.KEY_ACTIVE, false),
                    GuardianVpnService.isTunnelActive()
                )
                if (stillActive) {
                    feedback.text = "DNS 보호가 실행 중입니다. 먼저 홈 화면에서 보호를 중지하세요."
                    return@setOnClickListener
                }
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("보호 및 필터 소스를 삭제할까요?")
                    .setMessage(
                        "다운로드된 필터 캐시와 임시 파일만 삭제합니다. 사용자 규칙, 선택한 필터 프로필, 자동 업데이트 설정과 서명 필터의 롤백 방지 기록은 유지됩니다."
                    )
                    .setNegativeButton("취소", null)
                    .setPositiveButton("삭제") { _, _ ->
                        isEnabled = false
                        try {
                            val deleted = FilterListManager.clearCachedSources(this@MainActivity)
                            feedback.text = "필터 소스 캐시 삭제 완료 · 파일 ${deleted}개 삭제 · 필요하면 필터 목록 업데이트를 실행하세요."
                            Toast.makeText(this@MainActivity, "보호 및 필터 소스를 삭제했습니다.", Toast.LENGTH_SHORT).show()
                            showTab("settings")
                        } catch (error: Exception) {
                            feedback.text = "필터 소스 삭제 실패: " + SafeFailureSummary.describeForOperation(
                                error,
                                "보호 및 필터 소스를 삭제하는 중 예기치 않은 오류가 발생했습니다"
                            )
                            isEnabled = true
                        }
                    }
                    .show()
            }
        }, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(10) })
    }

    private fun buildExitSettings(body: LinearLayout) {
        body.addView(text("앱 종료", 25f, white, true))
        body.addView(text(
            "Guardian 화면을 종료합니다. 실행 중인 DNS 보호 VPN 서비스는 별도로 중지하지 않는 한 계속 작동합니다.",
            12f, muted, false
        ).withTop(5))
        body.addView(Button(this).apply {
            text = "앱 종료"
            isAllCaps = false
            setTextColor(bg)
            background = shape(accent, 12)
            setOnClickListener {
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("Guardian을 종료할까요?")
                    .setMessage("앱 화면만 종료합니다. 현재 실행 중인 DNS 보호는 유지됩니다.")
                    .setNegativeButton("취소", null)
                    .setPositiveButton("종료") { _, _ -> finish() }
                    .show()
            }
        }, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(16) })
    }

    private fun buildAdmin(body: LinearLayout) {
        body.addView(text("라이선스 관리자", 25f, white, true))
        body.addView(text(
            "관리자 이메일 OTP 인증 후 서버 권한을 확인하여 라이선스를 발급·조회·정지합니다. 발급 키는 생성 직후 한 번만 표시됩니다.",
            12f, muted, false
        ).withTop(5))

        val adminSessionAvailable = try {
            AdminChannelAuthClient.hasStoredToken(this)
        } catch (error: Exception) {
            body.addView(card(panel, 14).apply {
                setPadding(dp(14), dp(14), dp(14), dp(14))
                addView(text("기존 관리자 인증 저장 정보를 읽지 못했습니다.", 15f, white, true))
                addView(text(
                    "저장된 암호화 데이터는 삭제하지 않았습니다. 재인증이나 앱 데이터 삭제를 진행하지 말고 저장 정보를 보존한 상태로 점검해야 합니다. " +
                        SafeFailureSummary.describeForOperation(error, "관리자 인증 저장 정보를 확인할 수 없습니다"),
                    11f, muted, false
                ).withTop(7))
            }.withTop(14))
            return
        }
        if (!adminSessionAvailable) {
            body.addView(text("관리자 인증이 필요합니다.", 14f, white, true).withTop(14))
            body.addView(buildPrivateChannelAuthSection(
                sectionTitle = "관리자 인증",
                isPrivateUpdater = false
            ).withTop(10))
            return
        }

        val feedback = text("관리자 세션을 확인하고 있습니다.", 11f, muted, false).withTop(10) as TextView
        val licenseList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val form = card(panel, 14).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(14))
            addView(text("새 라이선스 발급", 17f, white, true))
            addView(text("고객 정보는 선택 사항입니다. 이름 또는 이메일을 입력하면 두 항목을 모두 입력해야 합니다.", 11f, muted, false).withTop(4))

            fun field(hintText: String, inputTypeValue: Int = InputType.TYPE_CLASS_TEXT): EditText =
                EditText(this@MainActivity).apply {
                    hint = hintText
                    setHintTextColor(muted)
                    setTextColor(white)
                    textSize = 13f
                    isSingleLine = true
                    inputType = inputTypeValue
                    setPadding(dp(11), dp(10), dp(11), dp(10))
                    background = shape(inputSurface, 10).apply { setStroke(dp(1), inputStroke) }
                }

            val customerName = field("고객 이름")
            val customerEmail = field("고객 이메일", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS)
            val orderRef = field("주문 번호 (선택)")
            addView(customerName, LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(10) })
            addView(customerEmail, LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(7) })
            addView(orderRef, LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(7) })

            val planSpinner = Spinner(this@MainActivity).apply {
                adapter = object : ArrayAdapter<String>(
                    this@MainActivity,
                    android.R.layout.simple_spinner_item,
                    listOf("7일", "30일", "90일", "365일", "영구", "직접 입력")
                ) {
                    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
                        (super.getView(position, convertView, parent) as TextView).apply {
                            setTextColor(white)
                            textSize = 13f
                            setPadding(dp(12), 0, dp(42), 0)
                        }

                    override fun getDropDownView(position: Int, convertView: View?, parent: ViewGroup): View =
                        (super.getDropDownView(position, convertView, parent) as TextView).apply {
                            setTextColor(white)
                            textSize = 13f
                            setPadding(dp(14), dp(12), dp(14), dp(12))
                            background = shape(panel, 0)
                        }
                }.apply { setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
                setPopupBackgroundDrawable(shape(panel, 10))
                background = shape(inputSurface, 10).apply { setStroke(dp(1), inputStroke) }
                setSelection(3)
            }
            val daysInput = field("유효 기간 (일 · 영구 선택 시 자동 설정)", InputType.TYPE_CLASS_NUMBER).apply {
                setText("365")
                isEnabled = false
                alpha = 0.65f
            }
            val devicesInput = field("최대 등록 기기 수 (1~20대)", InputType.TYPE_CLASS_NUMBER).apply { setText("3") }
            addView(text("라이선스 기간", 12f, white, true).withTop(12))
            addView(withDropdownChevron(planSpinner), LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(5) })
            addView(daysInput, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(7) })
            addView(text("기기 수 제한", 11f, muted, false).withTop(8))
            addView(devicesInput, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(5) })
            planSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
                override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                    val fixed = listOf(7, 30, 90, 365, 0).getOrNull(position)
                    if (fixed != null) daysInput.setText(fixed.toString())
                    daysInput.isEnabled = position == 5
                    daysInput.alpha = if (position == 5) 1f else 0.65f
                }
            }

            val issuedCard = card(panel2, 12).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(12), dp(12), dp(12))
                visibility = View.GONE
            }
            val issuedKey = text("", 14f, accent, true)
            issuedCard.addView(text("발급된 라이선스 키 · 이 화면에서만 표시", 11f, muted, false))
            issuedCard.addView(issuedKey.withTop(7))
            issuedCard.addView(Button(this@MainActivity).apply {
                text = "발급 키 복사"
                isAllCaps = false
                setTextColor(white)
                background = shape(panel, 10)
                setOnClickListener {
                    val key = issuedKey.text.toString()
                    if (key.isNotBlank()) {
                        val clipboard = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Guardian license key", key))
                        Toast.makeText(this@MainActivity, "라이선스 키를 복사했습니다.", Toast.LENGTH_SHORT).show()
                    }
                }
            }, LinearLayout.LayoutParams(-1, dp(42)).apply { topMargin = dp(8) })
            addView(issuedCard, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })

            addView(Button(this@MainActivity).apply {
                text = "PRO 라이선스 발급"
                isAllCaps = false
                setTextColor(bg)
                background = shape(accent, 12)
                setOnClickListener {
                    val lifetime = planSpinner.selectedItemPosition == 4
                    val days = if (lifetime) 0 else daysInput.text.toString().toIntOrNull()
                    val devices = devicesInput.text.toString().toIntOrNull()
                    if (days == null || (!lifetime && days !in 1..36_500) ||
                        (lifetime && days != 0) || devices == null || devices !in 1..20) {
                        feedback.text = "기간은 7·30·90·365일, 영구 또는 직접 입력으로 선택하고 기기 수는 1~20대로 지정하세요."
                        return@setOnClickListener
                    }
                    val name = customerName.text.toString().trim()
                    val email = customerEmail.text.toString().trim()
                    val order = orderRef.text.toString().trim()
                    if ((name.isNotEmpty() || email.isNotEmpty() || order.isNotEmpty()) &&
                        (name.isEmpty() || email.isEmpty() || !android.util.Patterns.EMAIL_ADDRESS.matcher(email).matches())) {
                        feedback.text = "고객 정보를 입력할 때는 이름과 올바른 이메일을 함께 입력하세요."
                        return@setOnClickListener
                    }
                    val planCode = when (planSpinner.selectedItemPosition) {
                        0 -> "short_7d"
                        1 -> "monthly_30d"
                        2 -> "quarterly_90d"
                        3 -> "annual_365d"
                        4 -> "lifetime"
                        else -> "custom"
                    }
                    isEnabled = false
                    feedback.text = "서버에서 라이선스를 발급하고 있습니다."
                    Thread({
                        try {
                            val result = GuardianAdminApiClient.issueLicense(
                                this@MainActivity, name, email, order, days, devices, planCode
                            )
                            val key = result.optString("licenseKey")
                            if (key.isBlank()) throw IllegalStateException("서버가 발급 키를 반환하지 않았습니다.")
                            runOnUiThread {
                                issuedKey.text = key
                                issuedCard.visibility = View.VISIBLE
                                feedback.text = "발급 완료 · 키는 한 번만 표시됩니다."
                                isEnabled = true
                                loadAdminLicenses(licenseList, feedback)
                            }
                        } catch (error: Exception) {
                            runOnUiThread {
                                feedback.text = "라이선스 발급 실패: " + SafeFailureSummary.describeForOperation(error, "관리자 라이선스 발급 중 예기치 않은 오류가 발생했습니다")
                                isEnabled = true
                            }
                        }
                    }, "guardian-license-issue").start()
                }
            }, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(12) })
            addView(feedback.withTop(9))
        }
        body.addView(form.withTop(14))

        val listHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(text("발급 내역", 17f, white, true), LinearLayout.LayoutParams(0, -2, 1f))
            addView(Button(this@MainActivity).apply {
                text = "새로고침"
                isAllCaps = false
                setTextColor(white)
                background = shape(panel2, 10)
                setOnClickListener { loadAdminLicenses(licenseList, feedback) }
            }, LinearLayout.LayoutParams(dp(88), dp(38)))
        }
        body.addView(listHeader.withTop(18))
        body.addView(licenseList.withTop(8))
        body.addView(Button(this).apply {
            text = "관리자 인증 해제"
            isAllCaps = false
            setTextColor(white)
            background = shape(panel, 10)
            setOnClickListener {
                AdminChannelAuthClient.clear(this@MainActivity)
                Toast.makeText(this@MainActivity, "관리자 인증을 해제했습니다.", Toast.LENGTH_SHORT).show()
                showTab("settings")
            }
        }, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(14) })
        loadAdminLicenses(licenseList, feedback)
    }

    private fun loadAdminLicenses(container: LinearLayout, feedback: TextView?) {
        Thread({
            try {
                val items = GuardianAdminApiClient.listLicenses(this)
                runOnUiThread {
                    container.removeAllViews()
                    if (items.length() == 0) {
                        container.addView(text("발급된 라이선스가 없습니다.", 11f, muted, false))
                    }
                    for (index in 0 until items.length()) {
                        val item = items.optJSONObject(index) ?: continue
                        val id = item.optString("id")
                        val ref = item.optString("license_ref")
                        val state = item.optString("status")
                        val devices = item.optInt("active_devices", 0)
                        val maxDevices = item.optInt("max_devices", 0)
                        val rawExpires = item.optString("expires_at")
                        val customerEmail = item.optString("customer_email")
                        val emailStatus = item.optString("email_delivery_status", "not_sent")
                        val keyAvailable = item.optBoolean("key_available", false)
                        val expires = if (item.isNull("expires_at") || rawExpires.startsWith("9999-")) "영구" else rawExpires.ifBlank { "만료 정보 없음" }
                        val deliveryLabel = when (emailStatus) {
                            "sent" -> "발송 완료"
                            "failed" -> "발송 실패"
                            else -> "미발송"
                        }
                        container.addView(card(panel, 11).apply {
                            orientation = LinearLayout.VERTICAL
                            setPadding(dp(12), dp(11), dp(12), dp(11))
                            addView(text(ref + " · " + state, 12f, white, true))
                            addView(text("등록 기기 " + devices + "/" + maxDevices + " · 만료 " + expires, 10f, muted, false).withTop(5))
                            val deliveryInfo = text("수신 이메일 " + customerEmail.ifBlank { "미등록" } + " · " + deliveryLabel, 10f, muted, false) as TextView
                            addView(deliveryInfo.withTop(5))
                            val cardFeedback = text("", 10f, muted, false) as TextView
                            cardFeedback.visibility = View.GONE
                            addView(cardFeedback.withTop(7))
                            if (keyAvailable && customerEmail.isNotBlank() && id.isNotBlank()) {
                                addView(Button(this@MainActivity).apply {
                                    text = if (emailStatus == "sent") "라이선스 이메일 재발송" else "라이선스 이메일 발송"
                                    isAllCaps = false
                                    setTextColor(white)
                                    background = shape(panel2, 9)
                                    setOnClickListener {
                                        val emailButton = this
                                        emailButton.isEnabled = false
                                        cardFeedback.visibility = View.VISIBLE
                                        cardFeedback.setTextColor(muted)
                                        cardFeedback.text = AdminLicenseActionFeedback.EMAIL_SENDING
                                        Thread({
                                            try {
                                                val result = GuardianAdminApiClient.sendLicenseEmail(this@MainActivity, id)
                                                runOnUiThread {
                                                    val sent = result.optBoolean("emailSent", false)
                                                    val recipient = result.optString("recipient", customerEmail)
                                                    if (sent) {
                                                        cardFeedback.setTextColor(accent)
                                                        cardFeedback.text = AdminLicenseActionFeedback.emailSent(recipient)
                                                        deliveryInfo.text = "수신 이메일 $customerEmail · 발송 완료"
                                                    } else {
                                                        cardFeedback.setTextColor(red)
                                                        cardFeedback.text = AdminLicenseActionFeedback.emailFailed(result.optString("emailDeliveryError"))
                                                        deliveryInfo.text = "수신 이메일 $customerEmail · 발송 실패"
                                                    }
                                                    emailButton.isEnabled = true
                                                }
                                            } catch (error: Exception) {
                                                runOnUiThread {
                                                    cardFeedback.setTextColor(red)
                                                    cardFeedback.text = "발송 실패: " + SafeFailureSummary.describeForOperation(error, "이메일 발송 중 예기치 않은 오류가 발생했습니다")
                                                    emailButton.isEnabled = true
                                                }
                                            }
                                        }, "guardian-license-email").start()
                                    }
                                }, LinearLayout.LayoutParams(-1, dp(40)).apply { topMargin = dp(8) })
                            } else if (customerEmail.isBlank()) {
                                addView(text("이메일 주소가 등록되지 않아 재발송할 수 없습니다.", 10f, muted, false).withTop(5))
                            } else if (!keyAvailable) {
                                addView(text("보안상 저장된 발급 키가 없어 재발송할 수 없습니다.", 10f, muted, false).withTop(5))
                            }
                            if (state == "active" && id.isNotBlank() && customerEmail.isNotBlank()) {
                                addView(Button(this@MainActivity).apply {
                                    text = "라이선스 키 재발급"
                                    isAllCaps = false
                                    setTextColor(white)
                                    background = shape(panel2, 9)
                                    setOnClickListener {
                                        AlertDialog.Builder(this@MainActivity)
                                            .setTitle("라이선스 키 재발급")
                                            .setMessage("새 키를 발급하고 기존 키를 즉시 정지합니다. 새 키는 등록된 고객 이메일로 발송됩니다. 계속하시겠습니까?")
                                            .setNegativeButton("취소", null)
                                            .setPositiveButton("재발급") { _, _ ->
                                                val reissueButton = this
                                                reissueButton.isEnabled = false
                                                cardFeedback.visibility = View.VISIBLE
                                                cardFeedback.setTextColor(muted)
                                                cardFeedback.text = AdminLicenseActionFeedback.REISSUE_SENDING
                                                Thread({
                                                    try {
                                                        val result = GuardianAdminApiClient.reissueLicense(this@MainActivity, id)
                                                        runOnUiThread {
                                                            val key = result.optString("licenseKey")
                                                            val sent = result.optBoolean("emailSent", false)
                                                            cardFeedback.setTextColor(if (sent) accent else red)
                                                            cardFeedback.text = AdminLicenseActionFeedback.reissueResult(sent, result.optString("recipient", customerEmail), result.optString("emailDeliveryError"))
                                                            reissueButton.isEnabled = true
                                                            if (key.isNotBlank()) {
                                                                AlertDialog.Builder(this@MainActivity)
                                                                    .setTitle("새 라이선스 키")
                                                                    .setMessage(key + "\n\n" + if (sent) "고객 이메일로 발송했습니다." else "이메일 발송에 실패했습니다. 아래 키를 복사해 안전하게 전달해 주세요.")
                                                                    .setPositiveButton("키 복사") { _, _ ->
                                                                        val clipboard = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                                                        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Guardian license key", key))
                                                                        Toast.makeText(this@MainActivity, "새 라이선스 키를 복사했습니다.", Toast.LENGTH_SHORT).show()
                                                                    }
                                                                    .setNegativeButton("닫기", null)
                                                                    .show()
                                                            }
                                                            loadAdminLicenses(container, feedback)
                                                        }
                                                    } catch (error: Exception) {
                                                        runOnUiThread {
                                                            cardFeedback.visibility = View.VISIBLE
                                                            cardFeedback.setTextColor(red)
                                                            cardFeedback.text = "라이선스 재발급 실패: " + SafeFailureSummary.describeForOperation(error, "관리자 라이선스 재발급 중 예기치 않은 오류가 발생했습니다")
                                                            reissueButton.isEnabled = true
                                                        }
                                                    }
                                                }, "guardian-license-reissue").start()
                                            }
                                            .show()
                                    }
                                }, LinearLayout.LayoutParams(-1, dp(40)).apply { topMargin = dp(8) })
                            }
                            if (state != "revoked" && id.isNotBlank()) {
                                addView(Button(this@MainActivity).apply {
                                    text = "라이선스 정지"
                                    isAllCaps = false
                                    setTextColor(white)
                                    background = shape(panel2, 9)
                                    setOnClickListener {
                                        AlertDialog.Builder(this@MainActivity)
                                            .setTitle("라이선스 정지")
                                            .setMessage("이 라이선스를 정지하고 등록된 기기를 모두 비활성화하시겠습니까?")
                                            .setNegativeButton("취소", null)
                                            .setPositiveButton("정지") { _, _ ->
                                                val revokeButton = this
                                                revokeButton.isEnabled = false
                                                cardFeedback.visibility = View.VISIBLE
                                                cardFeedback.setTextColor(muted)
                                                cardFeedback.text = AdminLicenseActionFeedback.REVOKE_SENDING
                                                Thread({
                                                    try {
                                                        GuardianAdminApiClient.revokeLicense(this@MainActivity, id)
                                                        runOnUiThread {
                                                            cardFeedback.setTextColor(accent)
                                                            cardFeedback.text = "라이선스가 정지되었습니다."
                                                            Toast.makeText(this@MainActivity, "라이선스가 정지되었습니다.", Toast.LENGTH_SHORT).show()
                                                            revokeButton.isEnabled = true
                                                            loadAdminLicenses(container, feedback)
                                                        }
                                                    } catch (error: Exception) {
                                                        runOnUiThread {
                                                            cardFeedback.setTextColor(red)
                                                            cardFeedback.text = AdminLicenseActionFeedback.revokeFailed(SafeFailureSummary.describeForOperation(error, "관리자 라이선스 정지 중 예기치 않은 오류가 발생했습니다"))
                                                            revokeButton.isEnabled = true
                                                        }
                                                    }
                                                }, "guardian-license-revoke").start()
                                            }
                                            .show()
                                    }
                                }, LinearLayout.LayoutParams(-1, dp(40)).apply { topMargin = dp(8) })
                            }
                        }.withTop(7))
                    }
                    feedback?.text = "서버에서 관리자 권한을 확인했습니다. 최근 발급 내역 " + items.length() + "건"
                }
            } catch (error: Exception) {
                runOnUiThread {
                    feedback?.text = "라이선스 목록 조회 실패: " + SafeFailureSummary.describeForOperation(error, "관리자 라이선스 목록 조회 중 예기치 않은 오류가 발생했습니다")
                }
            }
        }, "guardian-license-list").start()
    }

    private fun buildSettingsSupport(body: LinearLayout) {
        body.addView(text("고객 지원", 25f, white, true))
        body.addView(text("오류·결제·라이선스 문의와 자주 묻는 질문을 확인합니다.", 13f, muted, false).withTop(5))
        body.addView(buildSupportCenterCard().withTop(14))
    }

    private fun buildSettingsInfo(body: LinearLayout) {
        body.addView(text("정보", 25f, white, true))
        body.addView(infoRow("앱 버전", "Guardian AdBlock", BuildConfig.VERSION_NAME, accent).withTop(14))
        body.addView(infoRow("버전 코드", "Android 업데이트 식별 번호", BuildConfig.VERSION_CODE.toString(), accent))
        body.addView(infoRow("데이터 저장", "사용자 규칙은 기기 내부에 저장", "로컬", accent))
        body.addView(infoRow("개인정보", "외부 계정 및 분석 SDK 미사용", "로컬 우선", accent))

        body.addView(card(panel, 14).apply {
            setPadding(dp(15), dp(13), dp(15), dp(13))
            addView(text("제작자 및 개발사", 13f, white, true))
            addView(text("(주)유진컨설팅", 13f, accent, true).withTop(8))
            addView(text("제작자: 이학범", 12f, white, false).withTop(4))
            addView(text("연락처: 010-5201-3121", 12f, muted, false).withTop(3))
            addView(TextView(this@MainActivity).apply {
                text = "GitHub: github.com/justinhblee-prog/guardian"
                textSize = 12f
                setTextColor(accent)
                isClickable = true
                isFocusable = true
                contentDescription = "Guardian GitHub 프로젝트 열기"
                setOnClickListener {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/justinhblee-prog/guardian")))
                }
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(7) })
            addView(TextView(this@MainActivity).apply {
                text = "제3자 필터 출처 및 라이선스 보기"
                textSize = 12f
                setTextColor(accent)
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(
                        "https://github.com/justinhblee-prog/guardian/blob/main/docs/THIRD_PARTY_FILTER_LICENSES_KO.md"
                    )))
                }
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(9) })
            addView(TextView(this@MainActivity).apply {
                text = "Steven Black MIT 라이선스 전문 보기"
                textSize = 12f
                setTextColor(accent)
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(
                        "https://raw.githubusercontent.com/justinhblee-prog/guardian/guardian-filter-data/licenses/stevenblack-hosts-MIT.txt"
                    )))
                }
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        }.withTop(12))
    }

    private fun accordionArrow(expanded: Boolean): TextView = TextView(this).apply {
        text = if (expanded) "▴" else "▾"
        textSize = PremiumLicenseManagementUiPolicy.TRIANGLE_TEXT_SP
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        setTextColor(accent)
        contentDescription = if (expanded) "위로 접기" else "아래로 펼치기"
        // A bare, uniform triangle keeps Settings rows compact and avoids
        // drawing a decorative button box around a non-interactive indicator.
        background = null
        elevation = 0f
        isClickable = false
        isFocusable = false
    }

    private fun settingsAccordion(title: String, content: View, initiallyExpanded: Boolean = false, plainHeader: Boolean = false): LinearLayout {
        val section = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = if (plainHeader) null else shape(panel, 14)
            setPadding(
                if (plainHeader) 0 else dp(14),
                if (plainHeader) 0 else dp(8),
                if (plainHeader) 0 else dp(14),
                if (plainHeader) 0 else dp(8)
            )
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            contentDescription = if (initiallyExpanded) "$title 접기" else "$title 펼치기"
        }
        header.addView(
            text(title, if (plainHeader) PremiumLicenseManagementUiPolicy.GENERAL_ROW_TEXT_SP else 14f, white, true),
            LinearLayout.LayoutParams(0, dp(if (plainHeader) PremiumLicenseManagementUiPolicy.GENERAL_ROW_HEIGHT_DP else 44), 1f)
        )
        val arrow = accordionArrow(initiallyExpanded)
        header.addView(
            arrow,
            LinearLayout.LayoutParams(
                dp(PremiumLicenseManagementUiPolicy.TRIANGLE_SIZE_DP),
                dp(PremiumLicenseManagementUiPolicy.TRIANGLE_SIZE_DP)
            )
        )
        val details = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (initiallyExpanded) View.VISIBLE else View.GONE
            alpha = if (initiallyExpanded) 1f else 0f
            setPadding(0, dp(if (plainHeader) 6 else 8), 0, dp(if (plainHeader) 2 else 4))
            addView(content, LinearLayout.LayoutParams(-1, -2))
        }
        section.addView(header)
        section.addView(details)
        if (plainHeader) {
            section.addView(View(this).apply { setBackgroundColor(panel2) },
                LinearLayout.LayoutParams(-1, dp(1)))
        }
        header.setOnClickListener {
            val expand = details.visibility != View.VISIBLE
            android.transition.TransitionManager.beginDelayedTransition(section, android.transition.AutoTransition())
            details.visibility = if (expand) View.VISIBLE else View.GONE
            details.animate().alpha(if (expand) 1f else 0f).setDuration(180).start()
            arrow.text = if (expand) "▴" else "▾"
            arrow.contentDescription = if (expand) "위로 접기" else "아래로 펼치기"
            header.contentDescription = if (expand) "$title 접기" else "$title 펼치기"
        }
        return section
    }

    private fun buildLicenseActivationSection(body: LinearLayout) {
        val licenseContent = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val verifiedLicense = LicenseEntitlementStore.current(this)
        // Keep an expired-but-valid signed token available for device-slot release.
        // It must never be presented as an active Pro entitlement.
        val releasableLicense = LicenseEntitlementStore.currentForRefresh(this)
        if (verifiedLicense != null) {
            val expiry = if (verifiedLicense.licenseExpiresAt >= 253402300799L) {
                "영구"
            } else {
                SimpleDateFormat("yyyy.MM.dd HH:mm", Locale.getDefault())
                    .format(Date(verifiedLicense.licenseExpiresAt * 1000L))
            }
            licenseContent.addView(infoRow(
                "PRO 라이선스",
                "서버 서명 및 이 기기 등록을 확인했습니다",
                "활성화됨",
                accent
            ))
            val managementFeedback = text(
                if (expiry == "영구") "영구 라이선스가 이 기기에 등록되어 있습니다."
                else "라이선스 유효 기간 · $expiry 까지",
                11f, muted, false
            ).withTop(8) as TextView
            licenseContent.addView(card(panel, 14).apply {
                setPadding(dp(15), dp(14), dp(15), dp(14))
                addView(text("라이선스 관리", 14f, white, true))
                addView(managementFeedback)
                addView(Button(this@MainActivity).apply {
                    text = "라이선스 상태 갱신"
                    isAllCaps = false
                    setTextColor(bg)
                    background = shape(accent, 11)
                    setOnClickListener {
                        isEnabled = false
                        managementFeedback.text = "서버에서 라이선스 상태를 확인하고 있습니다."
                        thread(name = "guardian-license-active-refresh") {
                            try {
                                LicenseApiClient.refresh(this@MainActivity)
                                runOnUiThread { showTab("premium") }
                            } catch (error: Exception) {
                                runOnUiThread {
                                    if (error is LicenseApiException && error.invalidatesEntitlement) {
                                        showTab("premium")
                                    } else {
                                        managementFeedback.text = "라이선스 갱신 실패: ${SafeFailureSummary.describeForOperation(error, "라이선스 갱신 중 예기치 않은 오류가 발생했습니다")}"
                                        isEnabled = true
                                    }
                                }
                            }
                        }
                    }
                }, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(10) })
                addView(Button(this@MainActivity).apply {
                    text = "이 기기 라이선스 해제"
                    isAllCaps = false
                    setTextColor(white)
                    background = shape(panel2, 11)
                    setOnClickListener {
                        AlertDialog.Builder(this@MainActivity)
                            .setTitle("이 기기 라이선스 해제")
                            .setMessage("이 기기의 PRO 등록을 해제하시겠습니까? 해제 후에는 FREE 상태로 전환됩니다.")
                            .setNegativeButton("취소", null)
                            .setPositiveButton("해제") { _, _ ->
                                isEnabled = false
                                thread(name = "guardian-license-active-deactivate") {
                                    try {
                                        LicenseApiClient.deactivate(this@MainActivity)
                                        runOnUiThread { showTab("premium") }
                                    } catch (error: Exception) {
                                        runOnUiThread {
                                            managementFeedback.text = "기기 등록 해제 실패: ${SafeFailureSummary.describeForOperation(error, "기기 등록 해제 중 예기치 않은 오류가 발생했습니다")}"
                                            isEnabled = true
                                        }
                                    }
                                }
                            }
                            .show()
                    }
                }, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(8) })
            }.withTop(12))
            val managementSection = settingsAccordion(
                "PRO 라이선스 관리",
                licenseContent,
                initiallyExpanded = PremiumLicenseManagementUiPolicy.shouldExpandManagement(
                    isProActive = verifiedLicense != null,
                    requestedByUser = focusLicenseManagementOnBuild
                )
            )
            premiumLicenseManagementSection = managementSection
            body.addView(managementSection.withTop(10))
            return
        }

        licenseContent.addView(infoRow(
            "라이선스",
            when {
                verifiedLicense != null -> "서버 서명 및 이 기기 등록을 확인했습니다"
                releasableLicense != null -> "라이선스가 만료되었습니다 · 이 기기 등록 해제 가능"
                else -> "서명 라이선스 미등록 · 무료 보호 기능 사용 중"
            },
            if (verifiedLicense != null) "PRO" else "FREE",
            if (verifiedLicense != null) accent else muted
        ))

        licenseContent.addView(card(panel, 14).apply {
            setPadding(dp(15), dp(15), dp(15), dp(15))
            addView(text(
                "발급받은 라이선스 키를 입력하면 서버에서 기기 등록 후 서명 토큰을 발급합니다.",
                11f, muted, false
            ).withTop(5))
            val licenseKeyInput = EditText(this@MainActivity).apply {
                hint = "GDN-XXXX-XXXX-..."
                contentDescription = "PRO 라이선스 활성화 코드 입력"
                setHintTextColor(muted)
                setTextColor(white)
                textSize = 13f
                setSingleLine(true)
                isSaveEnabled = false
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                setPadding(dp(12), dp(12), dp(12), dp(12))
                background = shape(inputSurface, 11).apply { setStroke(dp(1), inputStroke) }
            }
            this@MainActivity.licenseKeyInput = licenseKeyInput
            addView(licenseKeyInput, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(12) })
            val licenseFeedback = text(
                if (LicenseApiClient.configuredBaseUrl(this@MainActivity).isBlank()) "운영 라이선스 서버 주소가 아직 설정되지 않았습니다."
                else "라이선스 키는 서버에서 확인하며 앱에는 원문을 저장하지 않습니다.",
                10f, muted, false
            ).withTop(8) as TextView
            addView(licenseFeedback)
            val activateButton = Button(this@MainActivity).apply {
                text = "라이선스 활성화"
                isAllCaps = false
                setTextColor(bg)
                background = shape(accent, 12)
                setOnClickListener {
                    val key = licenseKeyInput.text.toString().trim()
                    if (key.isBlank()) {
                        licenseFeedback.text = "라이선스 키를 입력하세요."
                        return@setOnClickListener
                    }
                    isEnabled = false
                    licenseFeedback.text = "서버에 라이선스 활성화를 요청하고 있습니다."
                    thread {
                        try {
                            LicenseApiClient.activate(this@MainActivity, key, BuildConfig.VERSION_NAME)
                            runOnUiThread { showTab("premium") }
                        } catch (error: Exception) {
                            runOnUiThread {
                                licenseFeedback.text = "라이선스 활성화 실패: ${SafeFailureSummary.describeForOperation(error, "라이선스 활성화 중 예기치 않은 오류가 발생했습니다")}"
                                isEnabled = true
                            }
                        }
                    }
                }
            }
            addView(activateButton, LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(10) })
            if (releasableLicense != null) {
                val refreshButton = Button(this@MainActivity).apply {
                    text = "라이선스 상태 갱신"
                    isAllCaps = false
                    setTextColor(white)
                    background = shape(panel2, 12)
                    setOnClickListener {
                        isEnabled = false
                        licenseFeedback.text = "서버에서 라이선스 상태를 확인하고 있습니다."
                        thread {
                            try {
                                LicenseApiClient.refresh(this@MainActivity)
                                runOnUiThread { showTab("premium") }
                            } catch (error: Exception) {
                                runOnUiThread {
                                    if (error is LicenseApiException && error.invalidatesEntitlement) {
                                        // Rebuild settings after the local signed token was cleared.
                                        showTab("premium")
                                    } else {
                                        licenseFeedback.text = "라이선스 갱신 실패: ${SafeFailureSummary.describeForOperation(error, "라이선스 갱신 중 예기치 않은 오류가 발생했습니다")}"
                                        isEnabled = true
                                    }
                                }
                            }
                        }
                    }
                }
                addView(refreshButton, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(8) })
                val deactivateButton = Button(this@MainActivity).apply {
                    text = "이 기기 라이선스 해제"
                    isAllCaps = false
                    setTextColor(white)
                    background = shape(panel2, 12)
                    setOnClickListener {
                        isEnabled = false
                        thread {
                            try {
                                LicenseApiClient.deactivate(this@MainActivity)
                                runOnUiThread { showTab("premium") }
                            } catch (error: Exception) {
                                runOnUiThread {
                                    licenseFeedback.text = "기기 등록 해제 실패: ${SafeFailureSummary.describeForOperation(error, "기기 등록 해제 중 예기치 않은 오류가 발생했습니다")}"
                                    isEnabled = true
                                }
                            }
                        }
                    }
                }
                addView(deactivateButton, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(8) })
            }
        }.withTop(12))

        licenseContent.addView(card(panel, 14).apply {
            setPadding(dp(15), dp(15), dp(15), dp(15))
            addView(text("PRO 라이선스 신청", 15f, white, true))
            addView(text(
                "라이선스가 없다면 신청서를 제출하세요. 관리자가 확인 후 승인하면 라이선스 키를 발급합니다.",
                11f, muted, false
            ).withTop(6))
            fun applicationInput(hintText: String, description: String, type: Int = InputType.TYPE_CLASS_TEXT): EditText =
                EditText(this@MainActivity).apply {
                    hint = hintText
                    contentDescription = description
                    setHintTextColor(muted)
                    setTextColor(white)
                    textSize = 13f
                    inputType = type
                    setPadding(dp(12), dp(12), dp(12), dp(12))
                    background = shape(inputSurface, 11).apply { setStroke(dp(1), inputStroke) }
                }
            val applicantName = applicationInput("이름", "PRO 라이선스 신청자 이름")
            val applicantEmail = applicationInput(
                "이메일 주소", "PRO 라이선스 신청자 이메일",
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
            )
            val applicantOrder = applicationInput("주문번호 (선택)", "PRO 라이선스 주문번호")
            val applicantNote = applicationInput("신청 내용 또는 확인 사항 (선택)", "PRO 라이선스 신청 내용").apply {
                minLines = 2
                maxLines = 4
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            }
            listOf(applicantName, applicantEmail, applicantOrder, applicantNote).forEach { field ->
                addView(field, LinearLayout.LayoutParams(-1, if (field === applicantNote) dp(82) else dp(46)).apply {
                    topMargin = dp(8)
                })
            }
            val applicationFeedback = text(
                if (runCatching { LicenseApplicationStore.read(this@MainActivity) }.getOrNull() != null)
                    "저장된 PRO 라이선스 신청이 있습니다. 신청 상태를 확인할 수 있습니다."
                else "신청 정보는 서버에 전달되며 조회용 비밀 토큰은 이 기기의 Android Keystore로 암호화해 보관합니다.",
                10f, muted, false
            ).withTop(8) as TextView
            addView(applicationFeedback)
            val submitApplication = Button(this@MainActivity).apply {
                text = "PRO 라이선스 신청 제출"
                isAllCaps = false
                setTextColor(bg)
                background = shape(accent, 12)
                setOnClickListener {
                    val name = applicantName.text.toString().trim()
                    val email = applicantEmail.text.toString().trim()
                    if (name.isBlank() || email.isBlank()) {
                        applicationFeedback.text = "이름과 이메일 주소를 입력하세요."
                        return@setOnClickListener
                    }
                    isEnabled = false
                    applicationFeedback.text = "PRO 라이선스 신청을 서버에 제출하고 있습니다."
                    thread {
                        try {
                            val result = LicenseApiClient.submitApplication(
                                this@MainActivity, name, email,
                                applicantOrder.text.toString(), applicantNote.text.toString()
                            )
                            val requestRef = result.optJSONObject("application")?.optString("request_ref").orEmpty()
                            val accessToken = result.optString("accessToken")
                            LicenseApplicationStore.save(this@MainActivity, requestRef, accessToken)
                            runOnUiThread {
                                applicationFeedback.text = "신청이 접수되었습니다. 신청 번호: ${requestRef}\n관리자 승인 후 발급 키 전달 안내를 확인하세요."
                                isEnabled = true
                            }
                        } catch (error: Exception) {
                            runOnUiThread {
                                applicationFeedback.text = "신청 제출 실패: ${SafeFailureSummary.describeForOperation(error, "PRO 라이선스 신청 중 오류가 발생했습니다")}"
                                isEnabled = true
                            }
                        }
                    }
                }
            }
            addView(submitApplication, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(10) })
            val checkApplication = Button(this@MainActivity).apply {
                text = "신청 상태 확인"
                isAllCaps = false
                setTextColor(white)
                background = shape(panel2, 12)
                setOnClickListener {
                    isEnabled = false
                    applicationFeedback.text = "신청 상태를 확인하고 있습니다."
                    thread {
                        try {
                            val receipt = LicenseApplicationStore.read(this@MainActivity)
                                ?: throw IllegalStateException("저장된 신청 정보가 없습니다. 먼저 신청을 제출하세요.")
                            val response = LicenseApiClient.applicationStatus(this@MainActivity, receipt.first, receipt.second)
                            val status = response.optJSONObject("application")
                                ?: throw IllegalStateException("신청 상태 응답 형식이 올바르지 않습니다.")
                            val issuedKey = response.optString("licenseKey")
                            val label = when (status.optString("status")) {
                                "pending" -> "관리자 검토 대기 중입니다."
                                "approved" -> if (issuedKey.isNotBlank())
                                    "신청이 승인되었습니다. 발급 키를 활성화 입력란에 채웠습니다. 라이선스 활성화 버튼을 눌러주세요."
                                else
                                    "신청이 승인되었습니다. 이미 키를 받아 활성화한 상태라면 PRO 상태를 확인하세요."
                                "rejected" -> "신청이 거절되었습니다. 자세한 내용은 관리자에게 확인해 주세요."
                                else -> "신청 상태를 확인할 수 없습니다."
                            }
                            runOnUiThread {
                                if (issuedKey.isNotBlank()) this@MainActivity.licenseKeyInput?.setText(issuedKey)
                                applicationFeedback.text = label
                                isEnabled = true
                            }
                        } catch (error: Exception) {
                            runOnUiThread {
                                applicationFeedback.text = "상태 확인 실패: ${SafeFailureSummary.describeForOperation(error, "신청 상태를 확인하지 못했습니다")}"
                                isEnabled = true
                            }
                        }
                    }
                }
            }
            addView(checkApplication, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(8) })
        }.withTop(10))

        body.addView(settingsAccordion("PRO 라이선스 활성화", licenseContent, focusLicenseActivationOnBuild).withTop(10))
    }

    private fun buildThemeSelector(): View {
        val options = GuardianTheme.values()
        val section = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, 0)
        }
        section.addView(text("앱 테마", 15f, white, true))
        section.addView(text(
            "입력창처럼 둥근 선택 영역에서 원하는 테마를 고르세요.",
            11f, muted, false
        ).withTop(4))

        // A single ChatGPT-composer-style field: one rounded outline with inline theme chips.
        val composer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = shape(inputSurface, 26).apply { setStroke(dp(1), inputStroke) }
            setPadding(dp(9), dp(7), dp(9), dp(7))
            isFocusable = true
            contentDescription = "앱 테마 선택 입력 영역"
        }
        val choices = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val choiceViews = mutableListOf<TextView>()
        var applying = false

        fun renderSelection(selected: GuardianTheme) {
            options.forEachIndexed { index, option ->
                val view = choiceViews[index]
                val isSelected = option == selected
                view.setTextColor(if (option == GuardianTheme.WHITE || isSelected) Color.WHITE else muted)
                view.background = if (isSelected) {
                    shape(selectionSurface, 18)
                } else {
                    shape(Color.TRANSPARENT, 18)
                }
                view.contentDescription = "${option.label} 테마${if (isSelected) ", 선택됨" else ""}"
                view.isSelected = isSelected
            }
        }

        options.forEach { option ->
            val choice = text(option.label, 12f, muted, true).apply {
                gravity = Gravity.CENTER
                isClickable = true
                isFocusable = true
                setPadding(dp(11), dp(9), dp(11), dp(9))
                setOnClickListener {
                    if (guardianTheme == option || applying) return@setOnClickListener
                    applying = true
                    val previousScroll = contentScrollView?.scrollY ?: 0
                    getSharedPreferences(GuardianTheme.PREFERENCES, MODE_PRIVATE).edit()
                        .putString(GuardianTheme.KEY_SELECTED, option.storageName)
                        .apply()
                    applyWindowTheme()
                    showTab(currentTab)
                    contentScrollView?.post {
                        contentScrollView?.scrollTo(0, previousScroll)
                        applying = false
                    } ?: run { applying = false }
                }
            }
            choiceViews.add(choice)
            choices.addView(choice, LinearLayout.LayoutParams(0, dp(38), 1f))
        }
        composer.addView(choices, LinearLayout.LayoutParams(0, -2, 1f))
        section.addView(composer, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(10)
        })
        renderSelection(guardianTheme)
        return section
    }

    private fun buildSettingsGeneral(body: LinearLayout) {
        body.addView(text("일반", 25f, white, true))
        body.addView(text("Guardian 앱 업데이트와 운영 서버 연결을 관리합니다.", 13f, muted, false).withTop(5))
        body.addView(buildThemeSelector().withTop(14))
        val browserCard = card(panel, 14).apply {
            setPadding(dp(15), dp(14), dp(15), dp(14))
            addView(text("Guardian 내부 브라우저", 15f, white, true))
            addView(text(
                "광고 요소 숨김은 Guardian 내부 브라우저에서 적용됩니다. Chrome·삼성 인터넷 등 다른 브라우저 화면에는 적용되지 않습니다.",
                11f, muted, false
            ).withTop(5))
            val browserAddress = EditText(this@MainActivity).apply {
                hint = "https://www.hankyung.com/"
                setHintTextColor(muted)
                setTextColor(white)
                textSize = 14f
                setSingleLine(true)
                inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
                setText("https://www.google.com")
                setPadding(dp(10), dp(8), dp(10), dp(8))
                background = shape(panel2, 10)
            }
            addView(browserAddress, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(9) })
            addView(Button(this@MainActivity).apply {
                text = "Guardian 내부 브라우저로 열기"
                setOnClickListener {
                    val normalizedUrl = GuardianBrowserUrlPolicy.normalize(browserAddress.text.toString())
                    if (normalizedUrl == null) {
                        android.widget.Toast.makeText(this@MainActivity, "올바른 HTTP 또는 HTTPS 주소를 입력하세요.", android.widget.Toast.LENGTH_SHORT).show()
                    } else {
                        startActivity(Intent(this@MainActivity, GuardianBrowserActivity::class.java)
                            .putExtra(GuardianBrowserActivity.EXTRA_URL, normalizedUrl))
                    }
                }
            }, LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(9) })
        }
        body.addView(browserCard, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        val updateSection = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, 0)
        }
        val updateHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            contentDescription = "프로그램 업데이트 확인 펼치기"
        }
        updateHeader.addView(text("프로그램 업데이트 확인", PremiumLicenseManagementUiPolicy.GENERAL_ROW_TEXT_SP, white, true), LinearLayout.LayoutParams(0, dp(PremiumLicenseManagementUiPolicy.GENERAL_ROW_HEIGHT_DP), 1f))
        val updateArrow = accordionArrow(false)
        updateHeader.addView(updateArrow, LinearLayout.LayoutParams(dp(PremiumLicenseManagementUiPolicy.TRIANGLE_SIZE_DP), dp(PremiumLicenseManagementUiPolicy.TRIANGLE_SIZE_DP)).apply {
            marginStart = dp(8)
        })
        updateSection.addView(updateHeader)
        val updateDetails = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            alpha = 0f
            setPadding(0, dp(6), 0, dp(2))
        }
        updateSection.addView(updateDetails)
        updateSection.addView(View(this).apply { setBackgroundColor(panel2) },
            LinearLayout.LayoutParams(-1, dp(1)))
        updateHeader.setOnClickListener {
            val expand = updateDetails.visibility != View.VISIBLE
            android.transition.TransitionManager.beginDelayedTransition(updateSection, android.transition.AutoTransition())
            updateDetails.visibility = if (expand) View.VISIBLE else View.GONE
            updateDetails.animate().alpha(if (expand) 1f else 0f).setDuration(180).start()
            updateArrow.text = if (expand) "▴" else "▾"
            updateArrow.contentDescription = if (expand) "위로 접기" else "아래로 펼치기"
            updateHeader.contentDescription = if (expand) "프로그램 업데이트 확인 접기" else "프로그램 업데이트 확인 펼치기"
            if (expand && updateDetails.childCount == 0) {
                buildUpdates(updateDetails)
            }
        }
        body.addView(updateSection, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
        if (BuildConfig.DEBUG) {
            body.addView(buildPrivateChannelAuthSection(), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        }
        body.addView(settingsAccordion("운영 서버 주소", card(panel, 14).apply {
            setPadding(dp(15), dp(15), dp(15), dp(15))
            addView(text("운영 서버 주소 (노트북)", 15f, white, true))
            addView(text(
                "노트북에서 Guardian 운영서버를 실행한 뒤 HTTPS 주소를 입력하세요. 주소가 바뀌면 여기서 변경할 수 있습니다.",
                11f, muted, false
            ).withTop(5))
            val serverUrlInput = EditText(this@MainActivity).apply {
                hint = "https://guardian.example.com"
                setHintTextColor(muted)
                setTextColor(white)
                textSize = 13f
                setSingleLine(true)
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
                setPadding(dp(12), dp(12), dp(12), dp(12))
                background = shape(inputSurface, 11).apply { setStroke(dp(1), inputStroke) }
                setText(LicenseApiClient.configuredBaseUrl(this@MainActivity))
            }
            addView(serverUrlInput, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(10) })
            val serverFeedback = text(
                "현재 주소: " + LicenseApiClient.configuredBaseUrl(this@MainActivity).ifBlank { "미설정 (운영서버 미연결)" },
                10f, muted, false
            ).withTop(7) as TextView
            addView(serverFeedback)
            addView(Button(this@MainActivity).apply {
                text = "운영 서버 주소 저장"
                isAllCaps = false
                setTextColor(bg)
                background = shape(accent, 12)
                setOnClickListener {
                    try {
                        LicenseApiClient.saveBaseUrl(this@MainActivity, serverUrlInput.text.toString())
                        LicenseRefreshScheduler.sync(this@MainActivity)
                        serverFeedback.text = "저장 완료 · 라이선스 자동 갱신 일정에 새 서버 주소를 반영했습니다."
                    } catch (error: Exception) {
                        serverFeedback.text = "운영 서버 설정 실패: ${SafeFailureSummary.describe(error)}"
                    }
                }
            }, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(8) })
            addView(Button(this@MainActivity).apply {
                text = "빌드 기본 주소로 되돌리기"
                isAllCaps = false
                setTextColor(white)
                background = shape(panel2, 12)
                setOnClickListener {
                    LicenseApiClient.resetBaseUrl(this@MainActivity)
                    LicenseRefreshScheduler.sync(this@MainActivity)
                    serverUrlInput.setText(BuildConfig.LICENSE_API_BASE_URL)
                    serverFeedback.text = "빌드 기본 주소로 되돌렸습니다."
                }
            }, LinearLayout.LayoutParams(-1, dp(42)).apply { topMargin = dp(6) })
        }, plainHeader = true).withTop(12))
        body.addView(settingsAccordion("Guardian 자체 서명 필터 배포 서버", card(panel, 14).apply {
            setPadding(dp(15), dp(15), dp(15), dp(15))
            addView(text("Guardian 자체 서명 필터 배포 서버", 15f, white, true))
            addView(text(
                "필터 파일은 앱에 포함된 공개키로 서명을 검증합니다. 노트북 서버의 HTTPS 주소를 바꾸면 다음 업데이트부터 새 주소를 사용합니다.",
                11f, muted, false
            ).withTop(5))
            val filterServerInput = EditText(this@MainActivity).apply {
                hint = "https://filters.example.com"
                setHintTextColor(muted)
                setTextColor(white)
                textSize = 13f
                setSingleLine(true)
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
                setPadding(dp(12), dp(12), dp(12), dp(12))
                background = shape(inputSurface, 11).apply { setStroke(dp(1), inputStroke) }
                setText(FilterDistributionSettings.configuredGuardianOwnedBaseUrl(this@MainActivity))
            }
            addView(filterServerInput, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(10) })
            val filterServerFeedback = text(
                if (BuildConfig.FIRST_PARTY_FILTER_PUBLIC_KEY.isBlank()) {
                    "현재 앱 빌드에는 Guardian 자체 필터 서명 공개키가 없습니다. 서버 주소만 입력해도 서명 검증을 할 수 없으므로 공개키가 포함된 APK가 필요합니다."
                } else {
                    "현재 주소: " + FilterDistributionSettings.configuredGuardianOwnedBaseUrl(this@MainActivity)
                        .ifBlank { "미설정 · 검증된 Guardian 자체 서명 필터 서버를 연결해야 합니다." }
                },
                10f, if (BuildConfig.FIRST_PARTY_FILTER_PUBLIC_KEY.isBlank()) red else muted, false
            ).withTop(7) as TextView
            addView(filterServerFeedback)
            val verifyFilterServerButton = Button(this@MainActivity).apply {
                text = if (BuildConfig.FIRST_PARTY_FILTER_PUBLIC_KEY.isBlank()) "서명 공개키 미포함 · 설정 불가" else "연결·서명 검증 후 저장"
                isAllCaps = false
                isEnabled = BuildConfig.FIRST_PARTY_FILTER_PUBLIC_KEY.isNotBlank()
                setTextColor(bg)
                background = shape(accent, 12)
                setOnClickListener {
                    val candidate = filterServerInput.text.toString()
                    isEnabled = false
                    text = "서명 검증 중…"
                    filterServerFeedback.setTextColor(muted)
                    filterServerFeedback.text = "서버 응답, RSA 서명, 필터 SHA-256 및 규칙 수를 확인하고 있습니다."
                    thread(name = "guardian-filter-server-verify") {
                        val result = runCatching {
                            val verified = FilterListManager.verifyGuardianOwnedSignedDistribution(
                                candidate, BuildConfig.FIRST_PARTY_FILTER_PUBLIC_KEY
                            )
                            FilterDistributionSettings.saveGuardianOwnedBaseUrl(this@MainActivity, candidate)
                            verified
                        }
                        runOnUiThread {
                            isEnabled = true
                            text = "연결·서명 검증 후 저장"
                            result.onSuccess { message ->
                                filterServerFeedback.text = "$message · 서버 주소 저장 완료"
                                filterServerFeedback.setTextColor(accent)
                            }.onFailure { error ->
                                filterServerFeedback.text = "Guardian 필터 서버 검증 실패: ${error.message ?: SafeFailureSummary.describe(error)}"
                                filterServerFeedback.setTextColor(red)
                            }
                        }
                    }
                }
            }
            addView(verifyFilterServerButton, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(8) })
            addView(Button(this@MainActivity).apply {
                text = "빌드 기본 주소로 되돌리기"
                isAllCaps = false
                setTextColor(white)
                background = shape(panel2, 12)
                setOnClickListener {
                    FilterDistributionSettings.resetGuardianOwnedBaseUrl(this@MainActivity)
                    filterServerInput.setText(BuildConfig.FIRST_PARTY_FILTER_BASE_URL)
                    filterServerFeedback.text = "빌드 기본 주소로 되돌렸습니다."
                }
            }, LinearLayout.LayoutParams(-1, dp(42)).apply { topMargin = dp(6) })
        }, plainHeader = true).withTop(12))
        val dnsSection = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        dnsSection.addView(text("차단되지 않은 DNS 질의를 전달할 서버를 선택합니다.", 12f, muted, false).withTop(5))
        val dnsPrefs = getSharedPreferences(GuardianVpnService.PREFS, MODE_PRIVATE)
        val knownDnsOptions = listOf(
            "Cloudflare · IPv4 · 1.1.1.1" to "1.1.1.1",
            "Cloudflare · IPv6 · 2606:4700:4700::1111" to "2606:4700:4700::1111",
            "Google · IPv4 · 8.8.8.8" to "8.8.8.8",
            "Google · IPv6 · 2001:4860:4860::8888" to "2001:4860:4860::8888",
            "Quad9 · IPv4 · 9.9.9.9" to "9.9.9.9",
            "Quad9 · IPv6 · 2620:fe::fe" to "2620:fe::fe",
            "광고·추적 차단 DNS · IPv4" to "94.140.14.14",
            "광고·추적 차단 DNS · IPv6" to "2a10:50c0::ad1:ff",
            "가족 보호 DNS · IPv4 · 성인 콘텐츠 차단" to "94.140.14.15",
            "가족 보호 DNS · IPv6 · 성인 콘텐츠 차단" to "2a10:50c0::bad1:ff"
        )
        val currentDns = dnsPrefs.getString(GuardianVpnService.KEY_UPSTREAM_DNS, GuardianVpnService.DEFAULT_UPSTREAM_DNS)
            ?: GuardianVpnService.DEFAULT_UPSTREAM_DNS
        var tlsHostInput: EditText? = null
        val dnsOptions = knownDnsOptions.toMutableList()
        if (knownDnsOptions.none { it.second == currentDns }) {
            dnsOptions.add(0, "사용자 지정 · $currentDns" to currentDns)
        }
        val dnsSpinner = Spinner(this)
        val dnsAdapter = darkSpinnerAdapter(dnsOptions.map { it.first }, selectedItemOutline = false)
        dnsSpinner.background = shape(inputSurface, 12).apply { setStroke(dp(1), inputStroke) }
        dnsSpinner.setPadding(dp(8), dp(3), dp(8), dp(3))
        dnsSpinner.setPopupBackgroundDrawable(shape(panel, 12))
        dnsSpinner.adapter = dnsAdapter
        val selectedDns = dnsOptions.indexOfFirst { it.second == currentDns }.coerceAtLeast(0)
        dnsSpinner.setSelection(selectedDns)
        dnsSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                val selectedAddress = dnsOptions[position].second
                val previousAddress = dnsPrefs.getString(
                    GuardianVpnService.KEY_UPSTREAM_DNS,
                    GuardianVpnService.DEFAULT_UPSTREAM_DNS
                )
                // Spinner emits an initial selection when Settings is rendered.
                // Do not overwrite a user's custom TLS hostname or reload filter
                // rules unless the resolver address actually changed.
                if (previousAddress != selectedAddress) {
                    dnsPrefs.edit().putString(GuardianVpnService.KEY_UPSTREAM_DNS, selectedAddress).apply()
                    defaultTlsHostForDns(selectedAddress)?.let { host ->
                        dnsPrefs.edit().putString(GuardianVpnService.KEY_UPSTREAM_TLS_HOST, host).apply()
                        tlsHostInput?.setText(host)
                    }
                }
            }
        }
        dnsSection.addView(withDropdownChevron(dnsSpinner), LinearLayout.LayoutParams(-1, dp(48)).apply {
            topMargin = dp(10)
        })
        val transportOptions = listOf(
            "UDP · 일반 DNS/53" to "udp",
            "TCP · DNS/53" to "tcp",
            "DNS-over-TLS · 암호화/853" to "dot",
            "DNS-over-HTTPS · 암호화/443" to "doh"
        )
        val currentTransport = dnsPrefs.getString(
            GuardianVpnService.KEY_UPSTREAM_TRANSPORT,
            GuardianVpnService.DEFAULT_UPSTREAM_TRANSPORT
        ) ?: GuardianVpnService.DEFAULT_UPSTREAM_TRANSPORT
        val transportSpinner = Spinner(this).apply {
            background = shape(inputSurface, 12).apply { setStroke(dp(1), inputStroke) }
            setPadding(dp(8), dp(3), dp(8), dp(3))
            setPopupBackgroundDrawable(shape(panel, 12))
            adapter = darkSpinnerAdapter(transportOptions.map { it.first }, selectedItemOutline = false)
            setSelection(transportOptions.indexOfFirst { it.second == currentTransport }.coerceAtLeast(0))
        }
        dnsSection.addView(text("암호화 DNS · 업스트림 전송 방식", 15f, white, true).withTop(16))
        dnsSection.addView(withDropdownChevron(transportSpinner), LinearLayout.LayoutParams(-1, dp(48)).apply {
            topMargin = dp(8)
        })

        val currentTlsHost = dnsPrefs.getString(
            GuardianVpnService.KEY_UPSTREAM_TLS_HOST,
            defaultTlsHostForDns(currentDns) ?: GuardianVpnService.DEFAULT_UPSTREAM_TLS_HOST
        ) ?: GuardianVpnService.DEFAULT_UPSTREAM_TLS_HOST
        tlsHostInput = EditText(this).apply {
            hint = "TLS 인증서 호스트 이름 (예: cloudflare-dns.com)"
            setHintTextColor(muted)
            setTextColor(white)
            textSize = 13f
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setPadding(dp(13), dp(12), dp(13), dp(12))
            background = shape(inputSurface, 12).apply { setStroke(dp(1), inputStroke) }
            setText(currentTlsHost)
            visibility = if (currentTransport == "dot" || currentTransport == "doh") View.VISIBLE else View.GONE
        }
        dnsSection.addView(tlsHostInput!!, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(10) })
        val tlsHostFeedback = text(
            "DoT/DoH는 TLS 인증서와 호스트 이름을 검증합니다. 사용자 지정 DNS IP를 선택했다면 해당 IP에 맞는 인증서 호스트를 입력하세요.",
            10f, muted, false
        ).withTop(6) as TextView
        tlsHostFeedback.visibility = if (currentTransport == "dot" || currentTransport == "doh") View.VISIBLE else View.GONE
        dnsSection.addView(tlsHostFeedback)
        val tlsHostSaveButton = Button(this).apply {
            text = "TLS 호스트 저장"
            isAllCaps = false
            setTextColor(white)
            background = shape(panel2, 12)
            visibility = if (currentTransport == "dot" || currentTransport == "doh") View.VISIBLE else View.GONE
            setOnClickListener {
                val normalized = DnsTlsHostValidator.normalize(tlsHostInput?.text?.toString().orEmpty())
                if (normalized == null) {
                    tlsHostFeedback.text = "올바른 DNS 호스트 이름을 입력하세요. IP 주소나 밑줄은 사용할 수 없습니다."
                    tlsHostFeedback.setTextColor(red)
                } else {
                    dnsPrefs.edit().putString(GuardianVpnService.KEY_UPSTREAM_TLS_HOST, normalized).apply()
                    tlsHostInput?.setText(normalized)
                    tlsHostFeedback.text = "TLS 인증서 호스트 저장 완료: $normalized"
                    tlsHostFeedback.setTextColor(accent)
                    if (ProtectionState.isActive(
                            dnsPrefs.getBoolean(GuardianVpnService.KEY_ACTIVE, false),
                            GuardianVpnService.isTunnelActive()
                        )) {
                        startService(Intent(this@MainActivity, GuardianVpnService::class.java)
                            .setAction(GuardianVpnService.ACTION_RELOAD_RULES))
                    }
                }
            }
        }
        dnsSection.addView(tlsHostSaveButton, LinearLayout.LayoutParams(-1, dp(42)).apply { topMargin = dp(8) })
        transportSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                val mode = transportOptions[position].second
                val previous = dnsPrefs.getString(
                    GuardianVpnService.KEY_UPSTREAM_TRANSPORT,
                    GuardianVpnService.DEFAULT_UPSTREAM_TRANSPORT
                )
                if (previous != mode) {
                    dnsPrefs.edit().putString(GuardianVpnService.KEY_UPSTREAM_TRANSPORT, mode).apply()
                    val showTls = mode == "dot" || mode == "doh"
                    tlsHostInput?.visibility = if (showTls) View.VISIBLE else View.GONE
                    tlsHostFeedback.visibility = if (showTls) View.VISIBLE else View.GONE
                    tlsHostSaveButton.visibility = if (showTls) View.VISIBLE else View.GONE
                    if (ProtectionState.isActive(
                            dnsPrefs.getBoolean(GuardianVpnService.KEY_ACTIVE, false),
                            GuardianVpnService.isTunnelActive()
                        )) {
                        startService(Intent(this@MainActivity, GuardianVpnService::class.java)
                            .setAction(GuardianVpnService.ACTION_RELOAD_RULES))
                    }
                }
            }
        }

        dnsSection.addView(text(
            "시스템 가상 DNS의 업스트림은 즉시 변경됩니다. 공용 DNS 직접 포착을 사용하는 경우 새 서버 경로는 보호를 중지하고 다시 시작해야 적용됩니다.",
            10f, muted, false
        ).withTop(7))
        val customDnsInput = EditText(this).apply {
            hint = "사용자 지정 IPv4/IPv6 주소"
            setHintTextColor(muted)
            setTextColor(white)
            textSize = 13f
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setPadding(dp(13), dp(12), dp(13), dp(12))
            background = shape(inputSurface, 12).apply { setStroke(dp(1), inputStroke) }
            if (knownDnsOptions.none { it.second == currentDns }) setText(currentDns)
        }
        dnsSection.addView(customDnsInput, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(10) })
        val customDnsFeedback = text("IP 주소만 입력할 수 있습니다. 호스트 이름은 허용하지 않습니다.", 11f, muted, false).withTop(6) as TextView
        dnsSection.addView(customDnsFeedback)
        dnsSection.addView(Button(this).apply {
            text = "사용자 지정 DNS 저장"
            isAllCaps = false
            setTextColor(white)
            background = shape(panel2, 12)
            setOnClickListener {
                val normalized = DnsAddressValidator.normalize(customDnsInput.text.toString())
                if (normalized == null) {
                    customDnsFeedback.text = "올바른 IPv4 또는 IPv6 주소를 입력하세요."
                    customDnsFeedback.setTextColor(red)
                } else {
                    dnsPrefs.edit().putString(GuardianVpnService.KEY_UPSTREAM_DNS, normalized).apply()
                    defaultTlsHostForDns(normalized)?.let { host ->
                        dnsPrefs.edit().putString(GuardianVpnService.KEY_UPSTREAM_TLS_HOST, host).apply()
                        tlsHostInput?.setText(host)
                    }
                    var index = dnsOptions.indexOfFirst { it.second == normalized }
                    if (index < 0) {
                        dnsOptions.add(0, "사용자 지정 · $normalized" to normalized)
                        dnsAdapter.clear()
                        dnsAdapter.addAll(dnsOptions.map { it.first })
                        index = 0
                    }
                    dnsSpinner.setSelection(index)
                    customDnsInput.setText(normalized)
                    customDnsFeedback.text = "DNS 서버 저장 완료: $normalized"
                    customDnsFeedback.setTextColor(accent)
                }
            }
        }, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(8) })
        // Keep the device-wide compatibility option ahead of the large installed-app
        // inventory so it remains discoverable without scrolling through every app.
        dnsSection.addView(text("Guardian 자체 업스트림은 UDP/TCP, DNS-over-TLS(DoT), DNS-over-HTTPS(DoH)를 지원합니다. 다른 앱이 직접 전송하는 DoH/DoT 우회 요청과 IPv6 확장 헤더·IP 조각화, 앱 내부 광고는 필터링하지 못할 수 있습니다.", 12f, muted, false).withTop(14))
        body.addView(settingsAccordion("DNS 업스트림 서버 · 암호화 연결", dnsSection, plainHeader = true).withTop(10))
        buildCompatibilityPauseSection(body)
    }


    private fun buildSupportCenterCard(): View {
        return card(panel, 14).apply {
            setPadding(dp(15), dp(15), dp(15), dp(15))
            addView(text("고객지원 센터", 16f, white, true))
            addView(text(
                "자주 묻는 질문을 확인하고, 기능 제안·오류·결제·라이선스 문의를 접수하거나 답변을 조회할 수 있습니다.",
                11f, muted, false
            ).withTop(5))
            addView(text(
                "접수 번호와 조회 정보는 이 기기에 암호화해 저장합니다. 이메일은 선택 연락처이며, 자동 이메일 알림 없이도 앱에서 답변을 확인할 수 있습니다.",
                11f, muted, false
            ).withTop(6))
            addView(Button(this@MainActivity).apply {
                text = "자주 묻는 질문 (Q&A)"
                isAllCaps = false
                setTextColor(white)
                background = shape(panel2, 11)
                setOnClickListener { showSupportFaq() }
            }, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(10) })
            addView(Button(this@MainActivity).apply {
                text = "문의 및 의견 보내기"
                isAllCaps = false
                setTextColor(bg)
                background = shape(accent, 11)
                setOnClickListener { showSupportSubmitDialog() }
            }, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(8) })
            addView(Button(this@MainActivity).apply {
                text = "내 문의 답변 확인"
                isAllCaps = false
                setTextColor(white)
                background = shape(panel2, 11)
                setOnClickListener { showSupportLookupDialog() }
            }, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(8) })
        }
    }

    private fun showSupportFaq() {
        val questions = arrayOf(
            "광고 차단이 되지 않아요",
            "VPN 보호가 연결되지 않아요",
            "다른 앱이 직접 보내는 암호화 DNS(DoH/DoT)도 차단되나요?",
            "특정 앱을 보호에서 제외하고 싶어요",
            "Samsung Wallet에서 VPN 경고가 나와요",
            "필터 업데이트는 어떻게 하나요?",
            "Pro 라이선스는 어떻게 활성화하나요?",
            "기기 변경 또는 라이선스 만료"
        )
        val answers = arrayOf(
            "Guardian은 DNS 기반 광고·추적 도메인을 차단합니다. 앱 내부 광고, 다른 앱이 직접 전송하는 암호화 DNS(DoH/DoT) 우회 요청, 이미 내려받은 콘텐츠 광고는 차단되지 않을 수 있습니다. Guardian 자체 업스트림은 설정에서 DoT/DoH 암호화 전송을 지원합니다. 먼저 홈에서 보호 상태가 '보호 중'인지 확인하고, 필터링에서 선택한 목록의 다운로드 완료 여부와 마지막 업데이트 시각을 확인하세요. 특정 도메인이 계속 표시되면 사용자 차단 규칙에 도메인을 추가한 뒤 보호 규칙을 다시 적용하세요.",
            "Android VPN 권한을 허용하고 다른 VPN 앱이 동시에 실행 중인지 확인하세요. 설정의 필터링에서 필터 다운로드가 진행 중인지 확인하고, 문제가 계속되면 보호 화면의 최근 오류 내용을 복사해 문의에 첨부하세요.",
            "Guardian 자체 DNS 업스트림은 설정에서 DNS-over-TLS(DoT) 또는 DNS-over-HTTPS(DoH)로 암호화 전송할 수 있습니다. 별도로 다른 앱이 자체 서버에 직접 보내는 DoH/DoT 요청은 Guardian VPN을 우회하거나 TLS 안에 들어 있으므로 도메인 복호화·필터링 대상이 아닙니다. Guardian은 가짜 인증서를 설치하거나 TLS 통신을 중간에서 복호화하지 않습니다.",
            "하단 앱 제외 메뉴에서 앱 이름 또는 패키지명을 검색하고 제외할 앱을 선택한 뒤 저장하세요. 저장 후 적용된 앱 수와 실패 수를 확인하세요.",
            "앱별 트래픽 제외와 기기 전체 VPN 연결 해제는 다릅니다. 금융 앱이 VPN 연결 자체를 감지하면 호환성 설정의 자동 일시중지를 사용할 수 있습니다. 이 기능이 동작하는 동안에는 다른 앱도 DNS 보호를 받지 못합니다.",
            "설정의 필터링에서 필터 업데이트를 실행할 수 있습니다. 자동 업데이트를 켜면 선택한 주기에 따라 네트워크 연결 시 갱신합니다. 업데이트 실패 시에는 마지막으로 정상 적용된 캐시가 유지됩니다.",
            "설정의 '라이선스 및 프리미엄'에서 발급받은 라이선스 키를 입력하고 활성화하세요. 활성화와 기기 등록에는 운영 라이선스 서버 연결이 필요합니다.",
            "라이선스 관리자에게 기존 기기 등록 해제 또는 키 상태 확인을 요청하세요. 만료·정지된 키는 서버 정책에 따라 갱신 또는 재발급이 필요할 수 있습니다."
        )

        // Preserve the existing FAQ reference palette in Guardian mode and
        // switch the FAQ surfaces with the selected app-wide theme.
        val faqSurface = if (guardianTheme == GuardianTheme.BLACK) bg else Color.rgb(250, 244, 245)
        val faqCard = if (guardianTheme == GuardianTheme.BLACK) panel else Color.rgb(239, 234, 238)
        val faqHeader = if (guardianTheme == GuardianTheme.BLACK) panel2 else Color.rgb(211, 209, 219)
        val faqText = if (guardianTheme == GuardianTheme.BLACK) white else Color.rgb(43, 41, 46)
        val faqAnswer = if (guardianTheme == GuardianTheme.BLACK) muted else Color.rgb(78, 73, 77)
        val faqArrow = if (guardianTheme == GuardianTheme.BLACK) white else Color.rgb(39, 52, 70)
        // Use the same compact, unboxed chevron sizing as Settings and the
        // inquiry list so every expandable row has one consistent indicator.
        fun faqChevronButton(label: String, description: String): TextView =
            text(label, PremiumLicenseManagementUiPolicy.TRIANGLE_TEXT_SP, faqArrow, true).apply {
                gravity = Gravity.CENTER
                contentDescription = description
                background = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
                elevation = 0f
                isClickable = false
                isFocusable = false
            }

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            setBackgroundColor(faqSurface)
            setPadding(dp(14), dp(10), dp(14), dp(10))
        }
        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(faqSurface)
            setPadding(dp(2), dp(2), dp(2), dp(2))
        }
        scroll.addView(list, ViewGroup.LayoutParams(-1, -2))
        questions.forEachIndexed { index, question ->
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = shape(faqCard, 10)
                setPadding(dp(9), dp(7), dp(9), dp(7))
            }
            val header = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isClickable = true
                isFocusable = true
                background = shape(faqHeader, 8)
                setPadding(dp(8), dp(2), dp(4), dp(2))
                contentDescription = "$question 답변 펼치기"
            }
            header.addView(text(question, 14f, faqText, true).apply {
                setTextColor(faqText)
                setLinkTextColor(faqText)
            }, LinearLayout.LayoutParams(0, -2, 1f).apply {
                topMargin = dp(7)
                bottomMargin = dp(7)
            })
            val arrow = faqChevronButton("⌄", "$question 답변 펼치기")
            header.addView(arrow, LinearLayout.LayoutParams(dp(PremiumLicenseManagementUiPolicy.TRIANGLE_SIZE_DP), dp(PremiumLicenseManagementUiPolicy.TRIANGLE_SIZE_DP)))
            item.addView(header)
            val answer = text(answers[index], 13f, faqAnswer, false).apply {
                setTextColor(faqAnswer)
                visibility = View.GONE
                alpha = 0f
                setPadding(dp(8), dp(11), dp(8), dp(9))
                setLineSpacing(dp(2).toFloat(), 1f)
            }
            item.addView(answer)
            header.setOnClickListener {
                val expand = answer.visibility != View.VISIBLE
                android.transition.TransitionManager.beginDelayedTransition(list, android.transition.AutoTransition())
                answer.visibility = if (expand) View.VISIBLE else View.GONE
                answer.animate().alpha(if (expand) 1f else 0f).setDuration(180).start()
                arrow.text = if (expand) "⌃" else "⌄"
                arrow.contentDescription = "$question " + if (expand) "답변 접기" else "답변 펼치기"
                header.contentDescription = "$question " + if (expand) "답변 접기" else "답변 펼치기"
            }
            list.addView(item, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(7) })
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Guardian 자주 묻는 질문")
            .setView(scroll)
            .setPositiveButton("닫기", null)
            .create()
        dialog.setOnShowListener {
            dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(faqSurface))
            dialog.findViewById<TextView>(android.R.id.title)?.setTextColor(faqText)
            dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(faqArrow)
        }
        dialog.show()
    }

    private fun showSupportSubmitDialog() {
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(4))
        }
        val categories = listOf(
            "질문 / Q&A" to "question",
            "오류 신고" to "bug",
            "기능 제안 / 의견" to "suggestion",
            "결제 문의" to "billing",
            "라이선스 문의" to "license"
        )
        val category = Spinner(this).apply {
            adapter = darkSpinnerAdapter(categories.map { it.first }, selectedItemOutline = false)
            background = shape(inputSurface, 10).apply { setStroke(dp(1), inputStroke) }
            setPadding(dp(10), dp(4), dp(10), dp(4))
        }
        fun field(hintText: String, multiline: Boolean = false): EditText = EditText(this).apply {
            hint = hintText
            setHintTextColor(muted)
            setTextColor(white)
            textSize = 13f
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = shape(inputSurface, 10).apply { setStroke(dp(1), inputStroke) }
            if (multiline) {
                minLines = 4
                maxLines = 7
                gravity = Gravity.TOP
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            } else {
                setSingleLine(true)
                inputType = InputType.TYPE_CLASS_TEXT
            }
        }
        val subject = field("제목 (3~120자)")
        val email = field("관리자 연락용 이메일 (선택)")
        val message = field("문의 또는 의견을 자세히 입력하세요 (10~5,000자)", true)
        form.addView(text("문의 유형", 11f, muted, true))
        form.addView(withDropdownChevron(category), LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(5) })
        form.addView(subject, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(9) })
        form.addView(email, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(8) })
        form.addView(text("이메일은 관리자 연락처 참고용입니다. 자동 이메일 알림은 아직 지원하지 않으며, 앱 내 답변 확인에는 이메일이 필요하지 않습니다.", 10f, muted, false).withTop(4))
        form.addView(message, LinearLayout.LayoutParams(-1, dp(140)).apply { topMargin = dp(8) })
        val dialog = AlertDialog.Builder(this)
            .setTitle("문의 및 의견 보내기")
            .setView(form)
            .setNegativeButton("취소", null)
            .setPositiveButton("접수", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val title = subject.text.toString().trim()
                val body = message.text.toString().trim()
                if (title.length !in 3..120 || body.length !in 10..5000) {
                    android.widget.Toast.makeText(this, "제목은 3~120자, 내용은 10~5,000자로 입력하세요.", Toast.LENGTH_LONG).show()
                    return@setOnClickListener
                }
                val submit = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                submit.isEnabled = false
                submit.text = "접수 중…"
                val selectedCategory = categories[category.selectedItemPosition].second
                thread(name = "guardian-support-submit") {
                    val result = runCatching {
                        LicenseApiClient.submitSupportTicket(
                            this@MainActivity, selectedCategory, title, body, email.text.toString().trim()
                        )
                    }
                    runOnUiThread {
                        result.onSuccess { response ->
                            val ticketRef = response.optString("ticketRef")
                            val accessToken = response.optString("accessToken")
                            val saved = runCatching {
                                SupportTicketStore.save(this@MainActivity, ticketRef, accessToken, title)
                            }
                            dialog.dismiss()
                            val receiptMessage = if (saved.isSuccess) {
                                "접수 번호: $ticketRef\\n\\n조회 정보는 이 기기의 Android 보안 저장소로 암호화해 보관했습니다. '내 문의 답변 확인'에서 별도 코드 입력 없이 확인할 수 있습니다."
                            } else {
                                "접수 번호: $ticketRef\\n\\n문의는 서버에 접수됐지만 조회 정보를 이 기기에 저장하지 못했습니다. 이 상태에서는 자동 조회가 불가능하므로 앱 데이터를 삭제하지 마시고 고객지원에 접수 번호를 알려주세요."
                            }
                            AlertDialog.Builder(this@MainActivity)
                                .setTitle(if (saved.isSuccess) "문의 접수 완료" else "문의 접수 및 저장 확인")
                                .setMessage(receiptMessage)
                                .setPositiveButton("확인", null)
                                .show()
                        }.onFailure { error ->
                            submit.isEnabled = true
                            submit.text = "접수"
                            android.widget.Toast.makeText(this@MainActivity, "문의 접수 실패: ${SafeFailureSummary.describe(error)}", Toast.LENGTH_LONG).show()
                        }
                    }
                }
            }
        }
        dialog.show()
    }

    private fun showSupportLookupDialog() {
        val receipts = SupportTicketStore.all(this)
        if (receipts.isEmpty()) {
            val emptyState = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(22), dp(18), dp(22), dp(8))
                addView(text("아직 접수한 문의가 없습니다.", 15f, white, true))
                addView(text(
                    "문의 및 의견 보내기에서 질문을 접수하시면 이곳에 문의 목록이 저장됩니다. 문의를 선택하면 내가 보낸 질문, 처리 상태, 관리자 답변을 한 화면에서 확인할 수 있습니다.",
                    12f, muted, false
                ).withTop(10))
            }
            AlertDialog.Builder(this)
                .setTitle("내 문의함")
                .setView(emptyState)
                .setPositiveButton("문의 작성하기") { _, _ -> showSupportSubmitDialog() }
                .setNegativeButton("닫기", null)
                .show()
            return
        }
        val loading = android.app.ProgressDialog.show(
            this, "내 문의함", "저장된 문의 목록을 불러오는 중입니다.", true, false
        )
        thread(name = "guardian-support-title-index") {
            val titledReceipts = receipts.map { receipt ->
                if (receipt.subject.isNotBlank()) {
                    receipt
                } else {
                    runCatching {
                        val response = LicenseApiClient.lookupSupportTicket(
                            this@MainActivity, receipt.ticketRef, receipt.accessToken
                        )
                        val subject = response.optJSONObject("ticket")?.optString("subject").orEmpty().trim()
                        if (subject.isNotBlank()) {
                            SupportTicketStore.updateSubject(this@MainActivity, receipt.ticketRef, subject)
                            receipt.copy(subject = subject)
                        } else receipt
                    }.getOrDefault(receipt)
                }
            }
            runOnUiThread {
                loading.dismiss()
                val labels = titledReceipts.map { it.subject.ifBlank { "제목을 불러오지 못한 문의 · ${it.ticketRef}" } }
                val adapter = object : android.widget.ArrayAdapter<String>(
                    this@MainActivity,
                    android.R.layout.simple_list_item_1,
                    labels
                ) {
                    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                        val row = LinearLayout(this@MainActivity).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                            setPadding(dp(18), dp(12), dp(18), dp(12))
                            background = if (position % 2 == 0) shape(panel, 8) else shape(panel2, 8)
                        }
                        row.addView(text(labels[position], 14f, white, false), LinearLayout.LayoutParams(0, -2, 1f))
                        row.addView(text("▸", PremiumLicenseManagementUiPolicy.TRIANGLE_TEXT_SP, accent, true).apply {
                            gravity = Gravity.CENTER
                            contentDescription = "문의 내용 열기"
                        }, LinearLayout.LayoutParams(dp(PremiumLicenseManagementUiPolicy.TRIANGLE_SIZE_DP), dp(PremiumLicenseManagementUiPolicy.TRIANGLE_SIZE_DP)))
                        return row
                    }
                }
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("내 문의함 · ${DnsStatsNumberFormatter.format(titledReceipts.size.toLong())}건")
                    .setAdapter(adapter) { _, index ->
                        showSupportTicketConversation(titledReceipts[index])
                    }
                    .setPositiveButton("닫기", null)
                    .show()
            }
        }
    }

    private fun showSupportTicketConversation(receipt: SupportTicketStore.Receipt) {
        val loading = android.app.ProgressDialog.show(
            this, "문의 내용 불러오기", "질문과 답변을 확인하고 있습니다.", true, false
        )
        thread(name = "guardian-support-conversation") {
            val result = runCatching {
                LicenseApiClient.lookupSupportTicket(this@MainActivity, receipt.ticketRef, receipt.accessToken)
            }
            runOnUiThread {
                loading.dismiss()
                result.onSuccess { response ->
                    val ticket = response.optJSONObject("ticket")
                    if (ticket == null) {
                        Toast.makeText(this@MainActivity, "문의 내용을 불러오지 못했습니다. 잠시 후 다시 시도해 주세요.", Toast.LENGTH_LONG).show()
                        return@onSuccess
                    }
                    val status = when (ticket.optString("status")) {
                        "open" -> "접수 완료"
                        "in_progress" -> "답변 준비 중"
                        "answered" -> "답변 완료"
                        "closed" -> "문의 종료"
                        else -> "상태 확인 필요"
                    }
                    val conversation = LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(dp(16), dp(12), dp(16), dp(8))
                    }
                    conversation.addView(text(
                        "접수 번호  ${ticket.optString("ticket_ref", receipt.ticketRef)}",
                        11f, muted, false
                    ))
                    conversation.addView(text(
                        "상태  $status    ·    유형  ${ticket.optString("category")}",
                        12f, accent, true
                    ).withTop(7))
                    val createdAt = ticket.optString("created_at").trim()
                    if (createdAt.isNotBlank()) {
                        conversation.addView(text("접수 일시  ${createdAt.replace("T", " ").removeSuffix("Z").substringBefore(".")}", 10f, muted, false).withTop(4))
                    }
                    fun addConversationCard(heading: String, body: String, highlight: Boolean) {
                        val card = LinearLayout(this@MainActivity).apply {
                            orientation = LinearLayout.VERTICAL
                            setPadding(dp(14), dp(12), dp(14), dp(13))
                            background = shape(if (highlight) panel2 else inputSurface, 12).apply {
                                setStroke(dp(1), if (highlight) accent else inputStroke)
                            }
                        }
                        card.addView(text(heading, 12f, if (highlight) accent else white, true))
                        card.addView(text(body, 13f, white, false).withTop(9))
                        conversation.addView(card, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
                    }
                    addConversationCard("내가 보낸 질문", ticket.optString("message").ifBlank { "문의 내용이 비어 있습니다." }, false)
                    val reply = ticket.optString("admin_reply").trim()
                    addConversationCard(
                        "Guardian 고객지원 답변",
                        reply.ifBlank { "아직 답변이 등록되지 않았습니다. 답변이 등록되면 이 화면에서 질문 아래에 확인하실 수 있습니다." },
                        true
                    )
                    val scroll = ScrollView(this@MainActivity).apply {
                        isFillViewport = true
                        addView(conversation)
                    }
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle(ticket.optString("subject").ifBlank { "문의 내용과 답변" })
                        .setView(scroll)
                        .setPositiveButton("닫기", null)
                        .setNeutralButton("새로고침") { _, _ -> showSupportTicketConversation(receipt) }
                        .setNegativeButton("목록에서 삭제") { _, _ ->
                            SupportTicketStore.remove(this@MainActivity, receipt.ticketRef)
                            Toast.makeText(this@MainActivity, "이 기기에서 해당 문의의 조회 정보가 삭제되었습니다.", Toast.LENGTH_SHORT).show()
                        }
                        .show()
                }.onFailure { error ->
                    Toast.makeText(
                        this@MainActivity,
                        "문의 조회 실패: ${SafeFailureSummary.describe(error)}",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    private fun defaultTlsHostForDns(address: String): String? = when (address.lowercase()) {
        "1.1.1.1", "1.0.0.1", "2606:4700:4700::1111", "2606:4700:4700::1001" -> "cloudflare-dns.com"
        "8.8.8.8", "8.8.4.4", "2001:4860:4860::8888", "2001:4860:4860::8844" -> "dns.google"
        "9.9.9.9", "149.112.112.112", "2620:fe::fe", "2620:fe::9" -> "dns.quad9.net"
        "94.140.14.14", "94.140.15.15", "2a10:50c0::ad1:ff", "2a10:50c0::ad2:ff" -> "dns.adguard-dns.com"
        "94.140.14.15", "94.140.15.16", "2a10:50c0::bad1:ff", "2a10:50c0::bad2:ff" -> "family.dns.adguard.com"
        else -> null
    }

    private fun bottomNav(selected: String, asRail: Boolean = false): View {
        val nav = LinearLayout(this).apply {
            orientation = if (asRail) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setBackgroundColor(panel)
            clipChildren = false
            clipToPadding = false
            if (asRail) {
                // Spread destinations evenly over the rail height.
                setPadding(dp(6), dp(16), dp(6), dp(16))
                weightSum = GuardianNavigation.primaryItems.size.toFloat()
            } else {
                setPadding(dp(5), dp(8), dp(5), dp(8))
            }
        }
        val items = GuardianNavigation.primaryItems.map { Triple(it.id, it.icon, it.label) }
        items.forEach { (id, icon, label) ->
            val active = selected == id || (id == "settings" && GuardianNavigation.isSettingsDestination(selected))
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(4), if (asRail) dp(8) else dp(4), dp(4), if (asRail) dp(8) else dp(4))
                clipChildren = false
                clipToPadding = false
                contentDescription = label
                isSelected = active
                setOnClickListener { navigateToTab(id) }
                if (active) background = shape(panel2, 14)
            }
            item.addView(text(icon, if (asRail) 24f else 23f, if (active) accent else muted, true).apply {
                gravity = Gravity.CENTER
                textAlignment = View.TEXT_ALIGNMENT_CENTER
            })
            item.addView(text(label, if (asRail) 12f else 11f, if (active) white else muted, active).apply {
                gravity = Gravity.CENTER
                textAlignment = View.TEXT_ALIGNMENT_CENTER
                maxLines = if (asRail) 2 else 1
                includeFontPadding = false
                isSingleLine = !asRail
                setHorizontallyScrolling(false)
                minWidth = 0
                setPadding(0, dp(3), 0, 0)
            }, LinearLayout.LayoutParams(
                if (asRail) ViewGroup.LayoutParams.MATCH_PARENT else ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ))
            if (asRail) {
                nav.addView(item, LinearLayout.LayoutParams(-1, 0, 1f))
            } else {
                nav.addView(item, LinearLayout.LayoutParams(0, dp(56), 1f))
            }
        }
        return nav
    }

    private fun runDnsSelfTest() {
        val prefs = getSharedPreferences(GuardianVpnService.PREFS, MODE_PRIVATE)
        if (!ProtectionState.isActive(
                prefs.getBoolean(GuardianVpnService.KEY_ACTIVE, false),
                GuardianVpnService.isTunnelActive()
            )) {
            selfTestText?.text = "테스트할 수 없습니다 · 먼저 DNS 보호를 시작하세요."
            selfTestText?.setTextColor(red)
            return
        }
        selfTestText?.text = "DNS 규칙 엔진 테스트 실행 중…"
        thread(name = "guardian-dns-self-test") {
            try {
                val result = DnsProbe.evaluateRules()
                val message = if (result.passed) {
                    "규칙 엔진 통과 · ${result.blockedDomain} 차단 규칙 일치 및 NXDOMAIN 생성 · ${result.normalDomain} 정상 허용"
                } else {
                    "실패 · 차단 일치=${result.blockedRuleMatched}, RCODE=${result.blockedResponseCode}, 정상 도메인 차단=${result.normalDomainBlocked}"
                }
                runOnUiThread {
                    selfTestText?.text = message
                    selfTestText?.setTextColor(if (result.passed) accent else red)
                }
            } catch (e: Exception) {
                runOnUiThread {
                    selfTestText?.text = "실패 · ${SafeFailureSummary.codeFor(e)}"
                    selfTestText?.setTextColor(red)
                }
            }
        }
    }

    private fun isFilterConfigurationReady(): Boolean {
        val prefs = getSharedPreferences(GuardianVpnService.PREFS, MODE_PRIVATE)
        return FilterListManager.isProfileCacheCurrent(
            FilterListManager.hasCachedList(this),
            FilterListManager.selectedProfile(this).key,
            FilterListManager.cachedProfile(this).key,
            prefs.getBoolean(FilterListManager.KEY_SECURITY_ENABLED, false),
            FilterListManager.hasCachedSecurityList(this),
            prefs.getBoolean(FilterListManager.KEY_ANDROID_ADS_ENABLED, false),
            FilterListManager.hasCachedAndroidAdsList(this)
        )
    }

    private fun buildFilterOptions(): View {
        val options = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val prefs = getSharedPreferences(GuardianVpnService.PREFS, MODE_PRIVATE)
        val autoUpdateCheck = CheckBox(this).apply {
            applyToggleTint(this)
            text = "백그라운드에서 필터 자동 업데이트"
            textSize = 12f
            setTextColor(white)
            isChecked = prefs.getBoolean(FilterListManager.KEY_AUTO_UPDATE, true)
            setOnCheckedChangeListener { _, checked ->
                prefs.edit().putBoolean(FilterListManager.KEY_AUTO_UPDATE, checked).apply()
                FilterUpdateScheduler.sync(this@MainActivity)
            }
        }
        options.addView(autoUpdateCheck)
        options.addView(text(
            "자동 업데이트는 매일 오전 5시부터 네트워크 연결 시 실행됩니다. 기기 절전이나 네트워크 상태에 따라 실제 갱신은 늦어질 수 있습니다. 자동 업데이트를 끄면 수동 업데이트만 실행됩니다.",
            10f, muted, false
        ).withTop(3))
        val securityCheck = CheckBox(this).apply {
            applyToggleTint(this)
            text = "의심·추적 도메인 차단 (Steven Black 개별 hosts 목록 · MIT)"
            textSize = 12f
            setTextColor(white)
            isChecked = prefs.getBoolean(FilterListManager.KEY_SECURITY_ENABLED, false)
            setOnCheckedChangeListener { _, checked ->
                if (syncingFilterOptions) return@setOnCheckedChangeListener
                prefs.edit().putBoolean(FilterListManager.KEY_SECURITY_ENABLED, checked)
                    .putBoolean("security_filter_user_choice_v1", true).apply()
                if (checked && !FilterListManager.hasCachedSecurityList(this@MainActivity)) {
                    filterStatusText?.text = "의심·추적 도메인 목록을 다운로드합니다."
                    startFilterUpdate()
                } else {
                    // Apply both enabling and disabling immediately when protection is already active.
                    reloadProtectionRulesIfActive(prefs)
                    filterStatusText?.text = filterStatusDescription()
                }
            }
        }
        securityCheck.isEnabled = true
        securityFilterCheckBox = securityCheck
        options.addView(securityCheck)
        val androidAdsCheck = CheckBox(this).apply {
            applyToggleTint(this)
            text = if (prefs.getString(FilterListManager.KEY_ANDROID_ADS_LAST_ERROR, null) == "FILTER_SOURCE_NOT_PUBLISHED") "Android 앱 광고 SDK 차단 (AWAvenue Ads Rule · 승인 대기)" else "Android 앱 광고 SDK 차단 (AWAvenue Ads Rule)"
            textSize = 12f
            setTextColor(white)
            isChecked = prefs.getBoolean(FilterListManager.KEY_ANDROID_ADS_ENABLED, false)
            setOnCheckedChangeListener { _, checked ->
                if (syncingFilterOptions) return@setOnCheckedChangeListener
                prefs.edit().putBoolean(FilterListManager.KEY_ANDROID_ADS_ENABLED, checked).putBoolean("android_ads_filter_user_choice_v1", true).apply()
                if (checked && !FilterListManager.hasCachedAndroidAdsList(this@MainActivity)) {
                    filterStatusText?.text = "Android 앱 광고 SDK 필터를 다운로드합니다."
                    startFilterUpdate()
                } else {
                    if (ProtectionState.isActive(
                            prefs.getBoolean(GuardianVpnService.KEY_ACTIVE, false),
                            GuardianVpnService.isTunnelActive()
                        )) {
                        startService(Intent(this@MainActivity, GuardianVpnService::class.java).setAction(GuardianVpnService.ACTION_RELOAD_RULES))
                    }
                    filterStatusText?.text = filterStatusDescription()
                }
            }
        }
        androidAdsCheck.isEnabled = true
        androidAdsFilterCheckBox = androidAdsCheck
        options.addView(androidAdsCheck)
        options.addView(text(
            "Android 앱 광고 SDK 도메인을 추가로 차단합니다. DNS 수준 필터이므로 모든 앱 내부 광고가 제거되는 것은 아닙니다.",
            10f, muted, false
        ).withTop(2))
        val directDnsCheck = CheckBox(this).apply {
            applyToggleTint(this)
            text = "공용 DNS 직접 질의 포착 (고급 · 일부 비DNS 연결 영향 가능)"
            textSize = 12f
            setTextColor(white)
            isChecked = prefs.getBoolean(GuardianVpnService.KEY_DIRECT_DNS_CAPTURE, GuardianVpnService.DEFAULT_DIRECT_DNS_CAPTURE)
            setOnCheckedChangeListener { _, checked ->
                prefs.edit().putBoolean(GuardianVpnService.KEY_DIRECT_DNS_CAPTURE, checked).apply()
                filterStatusText?.text = if (checked) {
                    "공용 DNS 직접 질의 포착 설정 저장됨 · 보호를 중지한 뒤 다시 시작하면 적용됩니다."
                } else {
                    "시스템 가상 DNS만 포착하도록 설정됨 · 보호를 중지한 뒤 다시 시작하면 적용됩니다."
                }
            }
        }
        options.addView(directDnsCheck)
        options.addView(text(
            "고급 포착은 IP 주소 단위 경로를 사용하므로 해당 DNS 서버 IP로 향하는 DNS 이외의 연결도 VPN에 들어올 수 있습니다. DNS 외 트래픽은 중계하지 않으므로 연결 문제가 생기면 이 옵션을 끄세요.",
            10f, muted, false
        ).withTop(2))
        return options
    }

    private fun buildFilterProfileSelector(): View {
        val wrapper = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        wrapper.addView(text("차단 목록 프로필", 12f, muted, false))
        val profilePrefs = getSharedPreferences(GuardianVpnService.PREFS, MODE_PRIVATE)
        val filterProfiles = FilterListManager.availableProfiles()
        val profileSpinner = Spinner(this)
        val profileAdapter = object : ArrayAdapter<String>(
            this, android.R.layout.simple_spinner_item, filterProfiles.map { it.label }
        ) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                return (super.getView(position, convertView, parent) as TextView).apply {
                    setTextColor(white)
                    textSize = 13f
                    setPadding(dp(12), dp(9), dp(12), dp(9))
                    // The Spinner owns the single visible outline; avoid a second
                    // nested background on the selected-value TextView.
                    background = null
                }
            }

            override fun getDropDownView(position: Int, convertView: View?, parent: ViewGroup): View {
                return (super.getDropDownView(position, convertView, parent) as TextView).apply {
                    setTextColor(white)
                    textSize = 13f
                    setPadding(dp(14), dp(12), dp(14), dp(12))
                    background = shape(panel, 0)
                }
            }
        }
        profileSpinner.background = shape(inputSurface, 12).apply { setStroke(dp(1), inputStroke) }
        profileSpinner.setPadding(dp(8), dp(3), dp(8), dp(3))
        profileSpinner.setPopupBackgroundDrawable(shape(panel, 12))
        profileSpinner.adapter = profileAdapter
        val selectedProfileKey = FilterListManager.selectedProfile(this).key
        profileSpinner.setSelection(filterProfiles.indexOfFirst { it.key == selectedProfileKey }.coerceAtLeast(0))
        profileSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                val selected = filterProfiles[position]
                val current = profilePrefs.getString(FilterListManager.KEY_FILTER_PROFILE, "adguard") ?: "adguard"
                if (selected.key == current) return
                if (filterUpdateRunning.get()) {
                    val currentIndex = filterProfiles.indexOfFirst { it.key == current }.coerceAtLeast(0)
                    profileSpinner.setSelection(currentIndex)
                    filterStatusText?.text = "필터 업데이트 중에는 프로필을 변경할 수 없습니다."
                    return
                }
                profilePrefs.edit()
                    .putString(FilterListManager.KEY_FILTER_PROFILE, selected.key)
                    .putLong(FilterListManager.KEY_UPDATED_AT, 0L)
                    .apply()
                filterStatusText?.text = "선택한 프로필: ${selected.label} · 새 목록을 내려받습니다."
                startFilterUpdate()
            }
        }
        wrapper.addView(withDropdownChevron(profileSpinner))
        wrapper.addView(text(
            "강력한 프로필은 차단 범위가 넓지만 일부 정상 서비스가 차단될 수 있습니다.",
            10f, muted, false
        ).withTop(4))
        return wrapper
    }

    private fun buildCompatibilityPauseSection(body: LinearLayout) {
        val prefs = getSharedPreferences(GuardianVpnService.PREFS, MODE_PRIVATE)
        val selected = prefs.getStringSet(AppForegroundPauseSettings.KEY_PACKAGES, emptySet()).orEmpty()
        val enabled = prefs.getBoolean(AppForegroundPauseSettings.KEY_ENABLED, false)
        val usageAccess = ForegroundAppMonitor.hasUsageAccess(this)

        val section = card(panel, 16).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(14))
            addView(text("앱 실행 중 VPN 자동 일시중지", 15f, white, true))
            addView(
                text(
                    "선택한 앱이 화면에 표시되는 동안 Guardian VPN 연결을 기기 전체에서 일시 중지하고, 앱을 닫으면 자동으로 다시 연결합니다. 일시중지 중에는 다른 앱도 DNS 보호를 받지 못합니다.",
                    11f, muted, false
                ).withTop(6)
            )
        }

        val statusText = text("", 11f, muted, false).withTop(9) as TextView
        compatibilityStatusText = statusText
        section.addView(statusText)

        val accessButton = Button(this).apply {
            text = if (usageAccess) "사용 정보 접근 권한 허용됨" else "사용 정보 접근 권한 허용"
            setTextColor(if (usageAccess) muted else white)
            background = shape(panel2, 10)
            isEnabled = !usageAccess
            contentDescription = "사용 정보 접근 권한 설정"
            setOnClickListener { requestUsageAccessForCompatibilityPause() }
        }
        section.addView(accessButton, LinearLayout.LayoutParams(-1, dp(46)).apply {
            topMargin = dp(9)
        })

        val appsButton = Button(this).apply {
            text = "일시중지 앱 선택 (${DnsStatsNumberFormatter.format(selected.size.toLong())}개)"
            setTextColor(white)
            background = shape(panel2, 10)
            contentDescription = "VPN 자동 일시중지 앱 선택"
            setOnClickListener { showCompatibilityPauseAppsDialog() }
        }
        compatibilityAppsButton = appsButton
        section.addView(appsButton, LinearLayout.LayoutParams(-1, dp(46)).apply {
            topMargin = dp(8)
        })

        val pauseSwitch = Switch(this).apply {
            val toggleStates = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
            thumbTintList = ColorStateList(toggleStates, intArrayOf(accent, muted))
            trackTintList = ColorStateList(toggleStates, intArrayOf(Color.rgb(38, 112, 92), Color.rgb(78, 91, 112)))
            text = "선택 앱 실행 중 VPN 전체 일시중지"
            contentDescription = "선택 앱 실행 중 VPN 자동 일시중지"
            setTextColor(white)
            textSize = 13f
            isChecked = enabled
            setOnCheckedChangeListener { _, checked ->
                if (syncingCompatibilitySwitch) return@setOnCheckedChangeListener
                if (!checked) {
                    prefs.edit()
                        .putBoolean(AppForegroundPauseSettings.KEY_ENABLED, false)
                        .remove(AppForegroundPauseSettings.KEY_ERROR)
                        .commit()
                    notifyCompatibilitySettingsChanged()
                    updateCompatibilityPauseStatus()
                    return@setOnCheckedChangeListener
                }

                syncingCompatibilitySwitch = true
                isChecked = false
                syncingCompatibilitySwitch = false

                if (!ForegroundAppMonitor.hasUsageAccess(this@MainActivity)) {
                    requestUsageAccessForCompatibilityPause()
                    return@setOnCheckedChangeListener
                }
                val currentSelected = prefs.getStringSet(
                    AppForegroundPauseSettings.KEY_PACKAGES, emptySet()
                ).orEmpty()
                if (currentSelected.isEmpty()) {
                    android.widget.Toast.makeText(
                        this@MainActivity,
                        "먼저 VPN을 일시중지할 앱을 선택해 주세요.",
                        android.widget.Toast.LENGTH_LONG
                    ).show()
                    return@setOnCheckedChangeListener
                }

                AlertDialog.Builder(this@MainActivity)
                    .setTitle("기기 전체 VPN 일시중지")
                    .setMessage(
                        "선택한 앱이 화면에 표시되는 동안 Guardian VPN 연결을 완전히 중지합니다. 이 시간에는 기기 전체가 DNS 보호를 받지 못합니다. 선택 앱을 닫으면 자동으로 다시 연결됩니다. 사용 중인 앱 이름은 현재 실행 앱 확인에만 기기 안에서 사용하며 사용 이력을 저장하거나 서버로 전송하지 않습니다."
                    )
                    .setNegativeButton("취소", null)
                    .setPositiveButton("활성화") { _, _ ->
                        val saved = prefs.edit()
                            .putBoolean(AppForegroundPauseSettings.KEY_ENABLED, true)
                            .remove(AppForegroundPauseSettings.KEY_ERROR)
                            .commit()
                        if (!saved) {
                            android.widget.Toast.makeText(
                                this@MainActivity,
                                "호환성 설정을 저장하지 못했습니다.",
                                android.widget.Toast.LENGTH_LONG
                            ).show()
                        } else {
                            syncingCompatibilitySwitch = true
                            compatibilityPauseSwitch?.isChecked = true
                            syncingCompatibilitySwitch = false
                            notifyCompatibilitySettingsChanged()
                        }
                        updateCompatibilityPauseStatus()
                    }
                    .show()
            }
        }
        compatibilityPauseSwitch = pauseSwitch
        section.addView(pauseSwitch, LinearLayout.LayoutParams(-1, dp(48)).apply {
            topMargin = dp(8)
        })

        body.addView(settingsAccordion("앱 실행 중 VPN 자동 일시중지", section, plainHeader = true).withTop(12))
        updateCompatibilityPauseStatus()
    }

    private fun requestUsageAccessForCompatibilityPause() {
        AlertDialog.Builder(this)
            .setTitle("사용 정보 접근 권한")
            .setMessage(
                "Guardian은 선택한 앱이 현재 화면에 표시되는지만 확인해 VPN을 일시중지하거나 다시 연결합니다. 앱 사용 기록을 저장하거나 서버로 전송하지 않습니다. Android 설정에서 Guardian의 사용 정보 접근을 허용해야 합니다."
            )
            .setNegativeButton("취소", null)
            .setPositiveButton("설정 열기") { _, _ ->
                usageAccessSettingsOpened = true
                try {
                    startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
                } catch (error: Exception) {
                    usageAccessSettingsOpened = false
                    android.widget.Toast.makeText(
                        this,
                        "사용 정보 접근 설정을 열지 못했습니다: ${SafeFailureSummary.describe(error)}",
                        android.widget.Toast.LENGTH_LONG
                    ).show()
                }
            }
            .show()
    }

    private fun showCompatibilityPauseAppsDialog() {
        val prefs = getSharedPreferences(GuardianVpnService.PREFS, MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_APP_INVENTORY_DISCLOSURE_ACCEPTED, false)) {
            AlertDialog.Builder(this)
                .setTitle("설치 앱 목록 접근 안내")
                .setMessage(
                    "앱별 보호 제외 및 선택 앱 자동 VPN 일시중지 기능을 제공하기 위해 Guardian이 기기에 설치된 앱의 이름과 패키지명을 조회합니다. " +
                        "이 목록과 선택 설정은 이 기기에서만 사용하며 Guardian 서버로 전송하거나 광고·분석에 사용하지 않습니다. " +
                        "동의하면 두 기능의 앱 선택 목록을 표시합니다."
                )
                .setNegativeButton("취소", null)
                .setPositiveButton("동의하고 계속") { _, _ ->
                    val saved = prefs.edit()
                        .putBoolean(KEY_APP_INVENTORY_DISCLOSURE_ACCEPTED, true)
                        .commit()
                    if (saved) {
                        showTab("settings")
                        showCompatibilityPauseAppsDialog()
                    } else {
                        android.widget.Toast.makeText(
                            this,
                            "동의 상태를 저장하지 못했습니다. 저장 공간을 확인해 주세요.",
                            android.widget.Toast.LENGTH_LONG
                        ).show()
                    }
                }
                .show()
            return
        }
        val selected = prefs.getStringSet(
            AppForegroundPauseSettings.KEY_PACKAGES, emptySet()
        ).orEmpty().toMutableSet()
        var apps: List<Pair<String, String>> = emptyList()
        var inventoryReady = false
        var inventoryMessage = "설치 앱 목록을 불러오는 중…"
        var renderGeneration = 0
        val search = EditText(this).apply {
            hint = "앱 이름 또는 패키지명 검색"
            contentDescription = "VPN 자동 일시중지 앱 검색 입력"
            setHintTextColor(muted)
            setTextColor(white)
            textSize = 14f
            minHeight = dp(48)
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = shape(inputSurface, 10).apply { setStroke(dp(1), inputStroke) }
        }
        val appList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val inventorySummary = text("설치 앱 목록을 불러오는 중…", 11f, muted, false)
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            addView(appList, ViewGroup.LayoutParams(-1, -2))
        }
        val retryButton = Button(this).apply {
            text = "앱 목록 다시 불러오기"
            isAllCaps = false
            setTextColor(white)
            background = shape(panel2, 10)
            isEnabled = false
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
            addView(search, LinearLayout.LayoutParams(-1, dp(52)))
            addView(inventorySummary, LinearLayout.LayoutParams(-1, dp(36)))
            addView(scroll, LinearLayout.LayoutParams(-1, dp(314)).apply {
                topMargin = dp(8)
            })
            addView(retryButton, LinearLayout.LayoutParams(-1, dp(42)).apply {
                topMargin = dp(8)
            })
        }
        lateinit var dialog: AlertDialog
        fun renderApps(queryText: String) {
            appList.removeAllViews()
            if (!inventoryReady) {
                appList.addView(text("설치 앱 목록을 불러오는 중…", 12f, muted, false).apply {
                    setPadding(dp(8), dp(12), dp(8), dp(12))
                })
                return
            }
            if (apps.isEmpty()) {
                appList.addView(text(inventoryMessage, 12f, red, false).apply {
                    setPadding(dp(8), dp(12), dp(8), dp(12))
                })
                return
            }
            val query = queryText.trim().lowercase(Locale.ROOT)
            val visible = apps.filter { (pkg, label) ->
                query.isEmpty() ||
                    pkg.lowercase(Locale.ROOT).contains(query) ||
                    label.lowercase(Locale.ROOT).contains(query)
            }
            val generation = ++renderGeneration
            var nextIndex = 0
            fun appendBatch() {
                if (generation != renderGeneration || !dialog.isShowing) return
                val batchEnd = minOf(nextIndex + 40, visible.size)
                for (index in nextIndex until batchEnd) {
                    val (pkg, label) = visible[index]
                    appList.addView(CheckBox(this).apply {
                        applyAppSelectionTint(this)
                        text = "$label\n$pkg"
                        contentDescription = "자동 일시중지 앱 $pkg"
                        textSize = 12f
                        setTextColor(white)
                        isChecked = pkg in selected
                        setPadding(dp(4), dp(6), dp(4), dp(6))
                        setOnCheckedChangeListener { _, checked ->
                            if (checked) selected.add(pkg) else selected.remove(pkg)
                        }
                    })
                }
                nextIndex = batchEnd
                if (nextIndex < visible.size) appList.post { appendBatch() }
            }
            if (visible.isEmpty()) {
                appList.addView(text("검색 결과가 없습니다.", 12f, muted, false).apply {
                    setPadding(dp(8), dp(12), dp(8), dp(12))
                })
            } else {
                appList.post { appendBatch() }
            }
        }
        search.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                renderApps(s?.toString().orEmpty())
            }
            override fun afterTextChanged(s: android.text.Editable?) = Unit
        })
        dialog = AlertDialog.Builder(this)
            .setTitle("VPN 자동 일시중지 앱 선택")
            .setView(container)
            .setNegativeButton("취소", null)
            .setPositiveButton("저장", null)
            .create()
        dialog.setOnShowListener {
            // Force the entire app-picker surface to use the same dark palette as
            // its rows. AlertDialog otherwise inherits a light window background
            // on some Samsung/One UI theme combinations, reducing label contrast.
            dialog.window?.setBackgroundDrawable(shape(panel, 18))
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(accent)
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(white)
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).apply {
                isEnabled = false
                setOnClickListener {
                    if (!inventoryReady) return@setOnClickListener
                    val editor = prefs.edit()
                        .putStringSet(AppForegroundPauseSettings.KEY_PACKAGES, selected.toSet())
                    if (selected.isEmpty()) {
                        editor.putBoolean(AppForegroundPauseSettings.KEY_ENABLED, false)
                    }
                    val saved = editor.commit()
                    if (!saved) {
                        android.widget.Toast.makeText(
                            this@MainActivity,
                            "일시중지 앱 목록을 저장하지 못했습니다.",
                            android.widget.Toast.LENGTH_LONG
                        ).show()
                        return@setOnClickListener
                    }
                    compatibilityPauseSwitch?.let { control ->
                        syncingCompatibilitySwitch = true
                        control.isChecked = prefs.getBoolean(AppForegroundPauseSettings.KEY_ENABLED, false)
                        syncingCompatibilitySwitch = false
                    }
                    updateCompatibilityPauseStatus()
                    notifyCompatibilitySettingsChanged()
                    dialog.dismiss()
                }
            }
        }
        fun loadInventory() {
            inventoryReady = false
            inventoryMessage = "설치 앱 목록을 불러오는 중…"
            inventorySummary.text = inventoryMessage
            retryButton.isEnabled = false
            retryButton.text = "앱 목록 조회 중…"
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = false
            renderApps(search.text?.toString().orEmpty())
            thread(name = "guardian-compatibility-app-inventory") {
                val result = runCatching { InstalledAppInventory.load(this@MainActivity) }
                runOnUiThread {
                    if (!dialog.isShowing) return@runOnUiThread
                    inventoryReady = true
                    result.onSuccess { snapshot ->
                        apps = snapshot.apps
                        inventoryMessage = snapshot.statusMessage()
                        inventorySummary.text = inventoryMessage
                        android.util.Log.i(
                            "GuardianApps",
                            "Compatibility picker loaded ${apps.size} apps; queryAllPackages=${snapshot.queryAllPackagesGranted}, launcherFallback=${snapshot.launcherFallbackCount}"
                        )
                    }.onFailure { error ->
                        apps = emptyList()
                        inventoryMessage = "설치 앱 조회 실패: ${SafeFailureSummary.describe(error)}"
                        inventorySummary.text = inventoryMessage
                        android.util.Log.e("GuardianApps", "Could not load compatibility app inventory: ${SafeFailureSummary.codeFor(error)}")
                    }
                    retryButton.text = if (apps.isEmpty()) "다시 조회" else "목록 새로고침"
                    retryButton.isEnabled = true
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = apps.isNotEmpty()
                    renderApps(search.text?.toString().orEmpty())
                }
            }
        }
        retryButton.setOnClickListener { loadInventory() }
        dialog.show()
        renderApps(search.text?.toString().orEmpty())
        loadInventory()
    }
    private fun notifyCompatibilitySettingsChanged() {
        val prefs = getSharedPreferences(GuardianVpnService.PREFS, MODE_PRIVATE)
        if (prefs.getBoolean(GuardianVpnService.KEY_RESTORE_REQUESTED, false)) {
            try {
                startService(
                    Intent(this, GuardianVpnService::class.java)
                        .setAction(AppForegroundPauseSettings.ACTION_SETTINGS_CHANGED)
                )
            } catch (error: Exception) {
                compatibilityStatusText?.text =
                    "자동 재연결 설정 전달 실패: ${SafeFailureSummary.describe(error)}"
            }
        }
    }

    private fun updateCompatibilityPauseStatus() {
        val prefs = getSharedPreferences(GuardianVpnService.PREFS, MODE_PRIVATE)
        val selected = prefs.getStringSet(
            AppForegroundPauseSettings.KEY_PACKAGES, emptySet()
        ).orEmpty()
        var enabled = prefs.getBoolean(AppForegroundPauseSettings.KEY_ENABLED, false)
        val paused = prefs.getBoolean(AppForegroundPauseSettings.KEY_PAUSED, false)
        val pausedPackage = prefs.getString(AppForegroundPauseSettings.KEY_PAUSED_PACKAGE, null)
        val usageAccess = ForegroundAppMonitor.hasUsageAccess(this)
        var error = prefs.getString(AppForegroundPauseSettings.KEY_ERROR, null)
        if (usageAccess && error != null) {
            prefs.edit().remove(AppForegroundPauseSettings.KEY_ERROR).apply()
            error = null
        }
        if (selected.isEmpty() && enabled) {
            prefs.edit().putBoolean(AppForegroundPauseSettings.KEY_ENABLED, false).apply()
            enabled = false
        }
        if (!usageAccess && enabled) {
            prefs.edit().putBoolean(AppForegroundPauseSettings.KEY_ENABLED, false).apply()
            enabled = false
        }
        compatibilityPauseSwitch?.let { control ->
            if (control.isChecked != enabled) {
                syncingCompatibilitySwitch = true
                control.isChecked = enabled
                syncingCompatibilitySwitch = false
            }
        }
        val pausedLabel = pausedPackage?.let { packageId ->
            try {
                packageManager.getApplicationInfo(packageId, 0).loadLabel(packageManager).toString()
            } catch (_: Exception) {
                packageId
            }
        }
        compatibilityStatusText?.text = when {
            paused -> "${pausedLabel ?: "선택 앱"} 실행 중 · 기기 전체 VPN 보호가 일시 중지되었습니다."
            error != null -> error
            !usageAccess -> "사용 정보 접근 권한을 허용해야 선택 앱의 실행 상태를 감지할 수 있습니다."
            selected.isEmpty() -> "일시중지할 앱을 선택하면 Wallet 등 호환성 문제가 있는 앱에서 자동 전환할 수 있습니다."
            enabled -> "자동 일시중지 활성화 · 선택 앱 종료 후 VPN 자동 재연결"
            else -> "선택 앱 ${DnsStatsNumberFormatter.format(selected.size.toLong())}개 저장됨 · 자동 일시중지 꺼짐"
        }
        compatibilityAppsButton?.text = "일시중지 앱 선택 (${DnsStatsNumberFormatter.format(selected.size.toLong())}개)"
    }

    private fun refreshAppExclusionsAppliedStatus() {
        val target = appExclusionsAppliedStatus ?: return
        val prefs = getSharedPreferences(GuardianVpnService.PREFS, MODE_PRIVATE)
        val requested = prefs.getStringSet(GuardianVpnService.KEY_EXCLUDED_APPS, emptySet()).orEmpty()
        val applied = prefs.getStringSet(GuardianVpnService.KEY_EXCLUDED_APPS_APPLIED, emptySet()).orEmpty()
        val rejected = prefs.getStringSet(GuardianVpnService.KEY_EXCLUDED_APPS_ERROR, emptySet()).orEmpty()
        val active = ProtectionState.isActive(
            prefs.getBoolean(GuardianVpnService.KEY_ACTIVE, false),
            GuardianVpnService.isTunnelActive()
        )
        target.text = when {
            !active -> "VPN 미연결 · 저장된 제외 ${DnsStatsNumberFormatter.format(requested.size.toLong())}개 · 다음 보호 연결 때 적용"
            rejected.isNotEmpty() -> "VPN 연결됨 · 제외 적용 ${DnsStatsNumberFormatter.format(applied.size.toLong())}/${DnsStatsNumberFormatter.format(requested.size.toLong())}개 · 적용 실패 ${DnsStatsNumberFormatter.format(rejected.size.toLong())}개"
            else -> "VPN 연결됨 · 앱별 보호 제외 ${DnsStatsNumberFormatter.format(applied.size.toLong())}/${DnsStatsNumberFormatter.format(requested.size.toLong())}개 적용"
        }
        target.setTextColor(if (active && rejected.isNotEmpty()) red else muted)
    }

    private fun buildAppExclusions(body: LinearLayout) {
        val prefs = getSharedPreferences(GuardianVpnService.PREFS, MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_APP_INVENTORY_DISCLOSURE_ACCEPTED, false)) {
            AlertDialog.Builder(this)
                .setTitle("설치 앱 목록 접근 안내")
                .setMessage(
                    "앱별 보호 제외 기능을 제공하기 위해 Guardian이 기기에 설치된 앱의 이름과 패키지명을 조회합니다. " +
                        "이 목록과 선택한 제외 설정은 이 기기에서만 사용하며 Guardian 서버로 전송하거나 광고·분석에 사용하지 않습니다. " +
                        "동의하면 전체 설치 앱 목록을 표시합니다."
                )
                .setNegativeButton("취소", null)
                .setPositiveButton("동의하고 계속") { _, _ ->
                    val saved = prefs.edit()
                        .putBoolean(KEY_APP_INVENTORY_DISCLOSURE_ACCEPTED, true)
                        .commit()
                    if (saved && prefs.getBoolean(KEY_APP_INVENTORY_DISCLOSURE_ACCEPTED, false)) {
                        // Keep the user in Settings and render the inventory immediately.
                        // Returning to Protection discarded the user's current task and
                        // forced a second navigation through the consent-gated screen.
                        showTab("app-exclusions")
                    } else {
                        android.widget.Toast.makeText(
                            this,
                            "동의 상태를 저장하지 못했습니다. 저장 공간을 확인해 주세요.",
                            android.widget.Toast.LENGTH_LONG
                        ).show()
                    }
                }
                .show()
            return
        }
        val savedExclusions = prefs.getStringSet(GuardianVpnService.KEY_EXCLUDED_APPS, emptySet()).orEmpty().toMutableSet()
        val excluded = savedExclusions.toMutableSet()
        // QUERY_ALL_PACKAGES is required here because this control must list every
        // installed app, including non-launcher and system apps. The inventory is
        // used only to render this on-device exclusion picker; it is never uploaded.
        // Include disabled preinstalled packages (some OEM builds ship companion
        // apps such as Android Auto disabled until the user enables them).
        var apps: List<Pair<String, String>> = emptyList()
        var inventoryReady = false
        var inventoryMessage = "설치 앱 목록을 불러오는 중…"
        var renderGeneration = 0
        val search = EditText(this).apply {
            hint = "앱 이름 또는 패키지명 입력"
            contentDescription = "앱별 보호 제외 검색 입력"
            setHintTextColor(muted)
            setTextColor(white)
            textSize = 14f
            minHeight = dp(50)
            setSingleLine(true)
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(15), dp(12), dp(15), dp(12))
            background = shape(inputSurface, 12).apply { setStroke(dp(1), accent) }
            if (Build.VERSION.SDK_INT >= 29) {
                textCursorDrawable = GradientDrawable().apply {
                    setColor(accent)
                    setSize(dp(2), dp(20))
                }
            }
        }
        appExclusionsSearchInput = search
        search.setOnFocusChangeListener { view, focused ->
            view.background = shape(inputSurface, 12).apply {
                setStroke(dp(if (focused) 2 else 1), if (focused) accent else inputStroke)
            }
            if (focused) {
                window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
                contentScrollView?.post {
                    val bounds = android.graphics.Rect()
                    search.getDrawingRect(bounds)
                    contentScrollView?.offsetDescendantRectToMyCoords(search, bounds)
                    contentScrollView?.smoothScrollTo(0, (bounds.top - dp(18)).coerceAtLeast(0))
                }
            }
        }
        val inventorySummary = text("설치 앱 목록을 불러오는 중…", 11f, muted, false).withTop(4) as TextView
        val inventoryRetryButton = Button(this).apply {
            text = "앱 목록 다시 불러오기"
            contentDescription = "설치 앱 목록 다시 불러오기"
            isAllCaps = false
            setTextColor(white)
            background = shape(panel2, 10)
            isEnabled = false
        }
        val card = card(panel, 16).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
            addView(text("설치된 앱 검색", 13f, white, true))
            addView(inventorySummary)
            addView(text(
                "제외한 앱의 네트워크는 Android 시스템으로 우회됩니다. Guardian VPN 연결 자체는 계속 유지되므로, 기기 전체의 VPN 상태를 확인하는 앱은 경고를 표시할 수 있습니다.",
                10f, muted, false
            ).withTop(5))
            addView(search, LinearLayout.LayoutParams(-1, dp(54)).apply { topMargin = dp(9) })
            addView(inventoryRetryButton, LinearLayout.LayoutParams(-1, dp(42)).apply { topMargin = dp(7) })
        }
        val appListCard = card(panel, 16).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        val appList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        appListCard.addView(appList)
        body.addView(card.withTop(10))
        body.addView(appListCard.withTop(8))
        appFilterFeedback = text(
            "설치 앱 ${DnsStatsNumberFormatter.format(apps.size.toLong())}개 · 보호 제외 앱 ${DnsStatsNumberFormatter.format(excluded.size.toLong())}개",
            11f, muted, false
        ).withTop(8) as TextView
        body.addView(appFilterFeedback!!)
        appExclusionsAppliedStatus = text("", 11f, muted, false).withTop(5) as TextView
        body.addView(appExclusionsAppliedStatus!!)
        refreshAppExclusionsAppliedStatus()
        val saveButton = android.widget.Button(this).apply {
            text = "변경사항 저장"
            contentDescription = "앱별 보호 제외 변경사항 저장"
            isAllCaps = false
            textSize = 14f
            setTextColor(bg)
            minHeight = dp(50)
            background = shape(accent, 12)
            isEnabled = false
            setOnClickListener {
                val snapshot = excluded.toSet()
                val saved = prefs.edit()
                    .putStringSet(GuardianVpnService.KEY_EXCLUDED_APPS, snapshot)
                    .commit()
                if (!saved || prefs.getStringSet(GuardianVpnService.KEY_EXCLUDED_APPS, emptySet()).orEmpty() != snapshot) {
                    appFilterFeedback?.text = "제외 설정 저장에 실패했습니다. 기존 설정은 유지됩니다."
                    isEnabled = true
                    return@setOnClickListener
                }
                savedExclusions.clear()
                savedExclusions.addAll(snapshot)
                isEnabled = false
                text = "저장 완료"
                val protectionActive = ProtectionState.isActive(
                    prefs.getBoolean(GuardianVpnService.KEY_ACTIVE, false),
                    GuardianVpnService.isTunnelActive()
                )
                if (protectionActive) {
                    appFilterFeedback?.text = "제외 설정 저장 완료 · VPN에 새 제외 목록을 적용하고 있습니다."
                    try {
                        startService(Intent(this@MainActivity, GuardianVpnService::class.java)
                            .setAction(GuardianVpnService.ACTION_RECONFIGURE_EXCLUDED_APPS))
                    } catch (error: Exception) {
                        appFilterFeedback?.text = "설정은 저장됐지만 VPN 재적용 요청 실패: ${SafeFailureSummary.describe(error)}"
                    }
                } else {
                    appFilterFeedback?.text = "제외 설정 저장 완료 · 다음 보호 연결 때 적용됩니다."
                }
            }
        }
        body.addView(saveButton, LinearLayout.LayoutParams(-1, dp(54)).apply { topMargin = dp(10) })
        fun updateSaveState() {
            val dirty = excluded != savedExclusions
            saveButton.isEnabled = dirty
            saveButton.text = if (dirty) "변경사항 저장 (${DnsStatsNumberFormatter.format(excluded.size.toLong())}개 제외 선택)" else "변경사항 저장"
            if (dirty) {
                appFilterFeedback?.text = "저장되지 않은 변경사항 · 제외 앱 ${DnsStatsNumberFormatter.format(excluded.size.toLong())}개"
            }
        }
        fun renderApps(rawQuery: String) {
            appList.removeAllViews()
            if (!inventoryReady) {
                appList.addView(text("설치 앱 목록을 불러오는 중…", 12f, muted, false).apply {
                    setPadding(dp(8), dp(12), dp(8), dp(12))
                })
                return
            }
            if (apps.isEmpty()) {
                appList.addView(text(inventoryMessage, 12f, red, false).apply {
                    setPadding(dp(8), dp(12), dp(8), dp(12))
                })
                appFilterFeedback?.text = inventoryMessage
                return
            }
            val query = rawQuery.trim().lowercase(Locale.ROOT)
            val visible = apps.filter { (pkg, label) ->
                query.isEmpty() || label.lowercase(Locale.ROOT).contains(query) || pkg.lowercase(Locale.ROOT).contains(query)
            }
            val generation = ++renderGeneration
            var nextIndex = 0
            fun appendBatch() {
                if (generation != renderGeneration) return
                val batchEnd = minOf(nextIndex + 40, visible.size)
                for (index in nextIndex until batchEnd) {
                    val (pkg, label) = visible[index]
                    appList.addView(CheckBox(this).apply {
                        applyAppSelectionTint(this)
                        text = "$label\n$pkg"
                        contentDescription = "앱별 보호 제외 앱 $pkg"
                        textSize = 12f
                        setTextColor(white)
                        isChecked = pkg in excluded
                        isEnabled = pkg != packageName
                        setPadding(dp(4), dp(5), dp(4), dp(5))
                        setOnCheckedChangeListener { _, checked ->
                            if (checked) excluded.add(pkg) else excluded.remove(pkg)
                            updateSaveState()
                        }
                    })
                }
                nextIndex = batchEnd
                if (nextIndex < visible.size) appList.post { appendBatch() }
            }
            if (visible.isEmpty()) {
                appList.addView(text("검색 결과가 없습니다.", 12f, muted, false).apply {
                    setPadding(dp(8), dp(12), dp(8), dp(12))
                })
            } else {
                appList.post { appendBatch() }
            }
            updateSaveState()
            if (excluded == savedExclusions) {
                appFilterFeedback?.text = "검색 결과 ${DnsStatsNumberFormatter.format(visible.size.toLong())}개 / 전체 ${DnsStatsNumberFormatter.format(apps.size.toLong())}개 · 저장된 제외 앱 ${DnsStatsNumberFormatter.format(excluded.size.toLong())}개"
            }
        }
        search.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, before: Int, count: Int, after: Int) = renderApps(s?.toString().orEmpty())
            override fun afterTextChanged(s: android.text.Editable?) = Unit
        })
        fun loadAppExclusionInventory() {
            inventoryReady = false
            inventoryMessage = "설치 앱 목록을 불러오는 중…"
            inventorySummary.text = inventoryMessage
            inventoryRetryButton.text = "앱 목록 조회 중…"
            inventoryRetryButton.isEnabled = false
            renderApps(search.text?.toString().orEmpty())
            thread(name = "guardian-app-exclusion-inventory") {
                val result = runCatching { InstalledAppInventory.load(this@MainActivity) }
                runOnUiThread {
                    inventoryReady = true
                    result.onSuccess { snapshot ->
                        apps = snapshot.apps
                        inventoryMessage = snapshot.statusMessage()
                        inventorySummary.text = if (apps.isEmpty()) inventoryMessage else
                            "${inventoryMessage} · 앱 이름 또는 패키지명으로 검색하세요."
                        appFilterFeedback?.contentDescription = "앱별 보호 제외 앱 목록 준비 완료"
                        android.util.Log.i(
                            "GuardianApps",
                            "Exclusion picker loaded ${apps.size} apps; queryAllPackages=${snapshot.queryAllPackagesGranted}, launcherFallback=${snapshot.launcherFallbackCount}"
                        )
                    }.onFailure { error ->
                        apps = emptyList()
                        inventoryMessage = "설치 앱 조회 실패: ${SafeFailureSummary.describe(error)}"
                        inventorySummary.text = inventoryMessage
                        android.util.Log.e("GuardianApps", "Could not load app exclusion inventory: ${SafeFailureSummary.codeFor(error)}")
                    }
                    inventoryRetryButton.text = if (apps.isEmpty()) "다시 조회" else "목록 새로고침"
                    inventoryRetryButton.isEnabled = true
                    renderApps(search.text?.toString().orEmpty())
                }
            }
        }
        inventoryRetryButton.setOnClickListener { loadAppExclusionInventory() }
        renderApps("")
        loadAppExclusionInventory()
    }

    private fun formatIgnoredReasonCounts(
        counts: Map<FilterRuleParser.IgnoredReason, Int>
    ): String = FilterIgnoredReasonSummary.format(counts)

    private fun cachedIgnoredReasonDescription(ignoredKey: String, aggregate: Int): String? {
        if (aggregate <= 0) return null
        val counts = FilterListManager.cachedIgnoredByReason(this, ignoredKey)
            ?: return "사유별 집계 대기"
        return formatIgnoredReasonCounts(counts)
    }

    private fun filterStatusDescription(): String {
        val count = FilterListManager.cachedBlockCount(this)
        val updated = FilterListManager.lastUpdatedAt(this)
        val time = if (updated > 0L) SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(updated)) else "아직 업데이트되지 않음"
        val securityCount = FilterListManager.cachedSecurityBlockCount(this)
        val prefs = getSharedPreferences(GuardianVpnService.PREFS, MODE_PRIVATE)
        val securityOn = prefs.getBoolean(FilterListManager.KEY_SECURITY_ENABLED, false)
        val androidAdsOn = prefs.getBoolean(FilterListManager.KEY_ANDROID_ADS_ENABLED, false)
        val androidAdsCount = FilterListManager.cachedAndroidAdsBlockCount(this)
        val guardianBaseCount = if (FilterListManager.hasCachedGuardianBaseList(this)) {
            FilterListManager.cachedGuardianBaseBlockCount(this)
        } else 0
        val ignored = FilterListManager.cachedIgnoredCount(this)
        val securityIgnored = if (securityOn) FilterListManager.cachedSecurityIgnoredCount(this) else 0
        val androidAdsIgnored = if (androidAdsOn) FilterListManager.cachedAndroidAdsIgnoredCount(this) else 0
        val guardianBaseIgnored = if (FilterListManager.hasCachedGuardianBaseList(this)) {
            FilterListManager.cachedGuardianBaseIgnoredCount(this)
        } else 0
        val excludedTotal = ignored + securityIgnored + androidAdsIgnored + guardianBaseIgnored
        val exclusionDetails = listOfNotNull(
            cachedIgnoredReasonDescription(FilterListManager.KEY_IGNORED_COUNT, ignored)?.let { "광고·추적: $it" },
            if (securityOn) cachedIgnoredReasonDescription(FilterListManager.KEY_SECURITY_IGNORED_COUNT, securityIgnored)?.let { "보안: $it" } else null,
            if (androidAdsOn) cachedIgnoredReasonDescription(FilterListManager.KEY_ANDROID_ADS_IGNORED_COUNT, androidAdsIgnored)?.let { "앱 광고: $it" } else null,
            cachedIgnoredReasonDescription(FilterListManager.KEY_GUARDIAN_BASE_IGNORED_COUNT, guardianBaseIgnored)?.let { "Guardian 자체: $it" }
        ).joinToString(" / ")
        val lastError = prefs.getString(FilterListManager.KEY_LAST_ERROR, null)
        val securityError = if (securityOn) prefs.getString(FilterListManager.KEY_SECURITY_LAST_ERROR, null) else null
        val androidAdsError = if (androidAdsOn) prefs.getString(FilterListManager.KEY_ANDROID_ADS_LAST_ERROR, null) else null
        val guardianBaseError = prefs.getString(FilterListManager.KEY_GUARDIAN_BASE_LAST_ERROR, null)
        val selectedProfile = FilterListManager.selectedProfile(this)
        val cachedProfile = FilterListManager.cachedProfile(this)
        val profileLabel = if (FilterListManager.hasCachedList(this) && selectedProfile.key != cachedProfile.key) {
            "선택: ${selectedProfile.label} · 적용 중: ${cachedProfile.label}"
        } else selectedProfile.label
        val summary = "$profileLabel · 광고·추적 ${DnsStatsNumberFormatter.format(count.toLong())}개 · 보안 ${DnsStatsNumberFormatter.format((if (securityOn) securityCount else 0).toLong())}개 · 앱 광고 ${DnsStatsNumberFormatter.format((if (androidAdsOn) androidAdsCount else 0).toLong())}개 · Guardian 자체 ${DnsStatsNumberFormatter.format(guardianBaseCount.toLong())}개 · ${FilterDnsStatusText.summaryExcluded(ignored, securityIgnored, androidAdsIgnored, guardianBaseIgnored)} · 업데이트: $time"
        val exclusionDetailLine = exclusionDetails.takeIf { it.isNotBlank() }?.let { "제외 사유: $it" }
        val signedManifestStatus = FilterListManager.signedManifestStatus(this)
        return listOfNotNull(
            summary,
            exclusionDetailLine,
            signedManifestStatus,
            lastError?.takeIf { it.isNotBlank() }?.let { "광고 필터 업데이트 실패(이전 목록 유지): ${SafeFailureSummary.describeCode(it)}" },
            securityError?.takeIf { it.isNotBlank() }?.let { "의심·추적 도메인 필터 업데이트 실패(이전 목록 유지): ${SafeFailureSummary.describeCode(it)}" },
            androidAdsError?.takeIf { it.isNotBlank() }?.let { "Android 앱 광고 필터 업데이트 실패(이전 목록 유지): ${SafeFailureSummary.describeCode(it)}" },
            guardianBaseError?.takeIf { it.isNotBlank() }?.let { "Guardian 자체 필터 업데이트 실패(기존 규칙 유지): ${SafeFailureSummary.describeCode(it)}" }
        ).joinToString(" · ")
    }

    private fun setFilterUpdateStatus(message: String) {
        filterStatusText?.text = message
        homeFilterStatusText?.text = message
        protectionFeedback?.text = message
    }

    private fun startFilterUpdate() {
        if (!filterUpdateRunning.compareAndSet(false, true)) {
            setFilterUpdateStatus("필터 목록을 이미 다운로드하고 있습니다.")
            return
        }
        filterUpdateButton?.isEnabled = false
        filterUpdateButton?.text = "필터 다운로드 및 검증 중…"
        homeFilterUpdateButton?.isEnabled = false
        homeFilterUpdateButton?.text = "필터 다운로드 및 검증 중…"
        // Keep optional-filter choices interactive during downloads. The worker
        // compares the latest user selection with its captured snapshot and
        // schedules a follow-up pass if a choice changed mid-update.
        setFilterUpdateStatus("${FilterListManager.selectedProfile(this).label} 및 Guardian 자체 규칙을 내려받아 검증합니다.")
        android.util.Log.i("Guardian", "Starting filter update for ${FilterListManager.selectedProfile(this).key}")
        thread(name = "guardian-filter-update") {
            val hadPreviousMainCache = try { FilterListManager.hasCachedList(this) } catch (_: Exception) { false }
            val guardianBaseConfigured = FilterDistributionSettings.configuredGuardianOwnedBaseUrl(this).isNotBlank() &&
                BuildConfig.FIRST_PARTY_FILTER_PUBLIC_KEY.isNotBlank()
            var guardianBaseResult: FilterListManager.UpdateResult? = null
            var guardianBaseFailureCode: String? = null
            if (guardianBaseConfigured) {
                try {
                    guardianBaseResult = FilterListManager.updateGuardianBase(this)
                    getSharedPreferences(GuardianVpnService.PREFS, MODE_PRIVATE).edit()
                        .remove(FilterListManager.KEY_GUARDIAN_BASE_LAST_ERROR).apply()
                    android.util.Log.i(
                        "Guardian",
                        "Guardian-owned signed filter updated: ${guardianBaseResult?.blocked} rules"
                    )
                } catch (error: Exception) {
                    guardianBaseFailureCode = SafeFailureSummary.codeFor(error)
                    getSharedPreferences(GuardianVpnService.PREFS, MODE_PRIVATE).edit()
                        .putString(FilterListManager.KEY_GUARDIAN_BASE_LAST_ERROR, guardianBaseFailureCode).apply()
                    android.util.Log.w(
                        "Guardian",
                        "Guardian-owned signed filter update failed: $guardianBaseFailureCode"
                    )
                }
            }
            var baseFailureCode: String? = null
            try {
                val prefs = getSharedPreferences(GuardianVpnService.PREFS, MODE_PRIVATE)
                android.util.Log.i("Guardian", "Base filter update request entered")
                val result = try {
                    FilterListManager.update(this).also {
                        prefs.edit().remove(FilterListManager.KEY_LAST_ERROR).apply()
                        android.util.Log.i("Guardian", "Base filter downloaded: ${it.blocked} rules, ${it.bytes} bytes")
                    }
                } catch (error: Exception) {
                    baseFailureCode = SafeFailureSummary.codeFor(error)
                    prefs.edit().putString(FilterListManager.KEY_LAST_ERROR, baseFailureCode).apply()
                    android.util.Log.w("Guardian", "Selected community filter unavailable: $baseFailureCode")
                    null
                }
                val securityWasEnabled = prefs.getBoolean(FilterListManager.KEY_SECURITY_ENABLED, false)
                val androidAdsWasEnabled = prefs.getBoolean(FilterListManager.KEY_ANDROID_ADS_ENABLED, false)
                val securityWasCached = FilterListManager.hasCachedSecurityList(this)
                val androidAdsWasCached = FilterListManager.hasCachedAndroidAdsList(this)
                val securityResult = if (securityWasEnabled) {
                    try {
                        FilterListManager.updateSecurity(this).also {
                            prefs.edit().remove(FilterListManager.KEY_SECURITY_LAST_ERROR).apply()
                        }
                    } catch (e: Exception) {
                        android.util.Log.e("Guardian", "Security filter download failed: ${SafeFailureSummary.codeFor(e)}")
                        val editor = prefs.edit().putString(
                            FilterListManager.KEY_SECURITY_LAST_ERROR,
                            SafeFailureSummary.codeFor(e)
                        )
                        // Preserve the user's requested state. Missing cache is
                        // reported as unavailable; it must not silently flip the switch.
                        editor.apply()
                        null
                    }
                } else null
                val androidAdsResult = if (androidAdsWasEnabled) {
                    try {
                        FilterListManager.updateAndroidAds(this).also {
                            prefs.edit().remove(FilterListManager.KEY_ANDROID_ADS_LAST_ERROR).apply()
                        }
                    } catch (e: Exception) {
                        android.util.Log.e("Guardian", "Android ads filter download failed: ${SafeFailureSummary.codeFor(e)}")
                        prefs.edit().putString(
                            FilterListManager.KEY_ANDROID_ADS_LAST_ERROR,
                            SafeFailureSummary.codeFor(e)
                        ).apply()
                        // Preserve the opt-in choice even when the list is temporarily
                        // unavailable; status text reports the missing cache.
                        null
                    }
                } else null
                val active = ProtectionState.isActive(
                    prefs.getBoolean(GuardianVpnService.KEY_ACTIVE, false),
                    GuardianVpnService.isTunnelActive()
                )
                // The previous readiness note describes the old cache snapshot.
                // Clear it before asking the live service to rebuild rules so support
                // diagnostics never present stale filter availability as current.
                prefs.edit().remove(GuardianVpnService.KEY_FILTER_READINESS).apply()
                if (active) {
                    startService(Intent(this, GuardianVpnService::class.java).setAction(GuardianVpnService.ACTION_RELOAD_RULES))
                }
                android.util.Log.i(
                    "Guardian",
                    "Filter update completed; security=${securityResult != null}, androidAds=${androidAdsResult != null}"
                )
                val latestPrefs = getSharedPreferences(GuardianVpnService.PREFS, MODE_PRIVATE)
                val optionalSelectionChanged =
                    latestPrefs.getBoolean(FilterListManager.KEY_SECURITY_ENABLED, false) != securityWasEnabled ||
                    latestPrefs.getBoolean(FilterListManager.KEY_ANDROID_ADS_ENABLED, false) != androidAdsWasEnabled
                filterUpdateRunning.set(false)
                runOnUiThread {
                    syncFilterOptionControls()
                    val securityMessage = if (securityWasEnabled) {
                        when {
                            securityResult != null -> " · 보안 ${DnsStatsNumberFormatter.format(securityResult.blocked.toLong())}개" +
                                if (securityResult.ignored > 0) " (DNS 제외: ${formatIgnoredReasonCounts(securityResult.ignoredByReason)})" else ""
                            prefs.getString(FilterListManager.KEY_SECURITY_LAST_ERROR, null) == "FILTER_SOURCE_NOT_PUBLISHED" ->
                                " · 보안 위협 필터: 승인된 서명 배포 원본 미게시(현재 미적용)"
                            securityWasCached -> " · 보안 업데이트 실패(이전 목록 유지)"
                            else -> " · 보안 목록 다운로드 실패(캐시 없음 · 선택 상태 유지)"
                        }
                    } else ""
                    val androidAdsMessage = if (androidAdsWasEnabled) {
                        when {
                            androidAdsResult != null -> " · Android 앱 광고 ${DnsStatsNumberFormatter.format(androidAdsResult.blocked.toLong())}개" +
                                if (androidAdsResult.ignored > 0) " (DNS 제외: ${formatIgnoredReasonCounts(androidAdsResult.ignoredByReason)})" else ""
                            prefs.getString(FilterListManager.KEY_ANDROID_ADS_LAST_ERROR, null) == "FILTER_SOURCE_NOT_PUBLISHED" ->
                                " · Android 앱 광고 SDK 필터: 승인된 서명 배포 원본 미게시(현재 미적용)"
                            androidAdsWasCached -> " · 앱 광고 필터 업데이트 실패(이전 목록 유지)"
                            else -> " · 앱 광고 필터 다운로드 실패(캐시 없음 · 선택 상태 유지)"
                        }
                    } else ""
                    val guardianBaseMessage = when {
                        guardianBaseResult != null -> " · Guardian 자체 ${DnsStatsNumberFormatter.format((guardianBaseResult?.blocked ?: 0).toLong())}개 서명 적용" +
                            if ((guardianBaseResult?.ignored ?: 0) > 0) {
                                " (DNS 제외: ${formatIgnoredReasonCounts(guardianBaseResult?.ignoredByReason.orEmpty())})"
                            } else ""
                        guardianBaseFailureCode != null -> " · Guardian 자체 규칙 갱신 실패(${SafeFailureSummary.describeCode(guardianBaseFailureCode!!)})"
                        else -> ""
                    }
                    val selectedLabel = FilterListManager.selectedProfile(this).label
                    val mainMessage = if (result != null) {
                        val reasonDetail = if (result.ignored > 0) {
                            " · 제외 사유: ${formatIgnoredReasonCounts(result.ignoredByReason)}"
                        } else ""
                        "$selectedLabel · 광고·추적 ${DnsStatsNumberFormatter.format(result.blocked.toLong())}개 · ${FilterDnsStatusText.updateExcluded(result.ignored)}$reasonDetail · ${DnsStatsNumberFormatter.format((result.bytes / 1024).toLong())}KB"
                    } else {
                        val cacheMessage = if (hadPreviousMainCache) "이전 정상 목록 유지" else "앱 내 기본 규칙 유지"
                        "$selectedLabel 업데이트 실패(${SafeFailureSummary.describeCode(baseFailureCode ?: "UNKNOWN")}) · $cacheMessage"
                    }
                    val signedStatus = FilterListManager.signedManifestStatus(this)?.let { " · $it" } ?: ""
                    setFilterUpdateStatus("$mainMessage${securityMessage}${androidAdsMessage}${guardianBaseMessage}$signedStatus")
                    filterUpdateButton?.text = "필터 목록 업데이트"
                    filterUpdateButton?.isEnabled = true
                    homeFilterUpdateButton?.text = "필터 목록 업데이트"
                    homeFilterUpdateButton?.isEnabled = true
                    securityFilterSwitch?.isEnabled = true
                    androidAdsFilterSwitch?.isEnabled = true
                    securityFilterCheckBox?.isEnabled = true
                    androidAdsFilterCheckBox?.isEnabled = true
                    if (optionalSelectionChanged && !isFinishing && !isDestroyed) {
                        protectionFeedback?.text = "필터 선택이 다운로드 중 변경되어 최신 선택에 맞춰 다시 확인합니다."
                        startFilterUpdate()
                    }
                }
            } catch (e: Exception) {
                android.util.Log.e("Guardian", "Base filter update failed: ${SafeFailureSummary.codeFor(e)}; causeTypes=${SafeFailureSummary.diagnosticTypeChain(e)}")
                filterUpdateRunning.set(false)
                val failurePrefs = getSharedPreferences(GuardianVpnService.PREFS, MODE_PRIVATE)
                failurePrefs.edit()
                    .putString(FilterListManager.KEY_LAST_ERROR, SafeFailureSummary.codeFor(e)).apply()
                val protectionActive = ProtectionState.isActive(
                    failurePrefs.getBoolean(GuardianVpnService.KEY_ACTIVE, false),
                    GuardianVpnService.isTunnelActive()
                )
                if (guardianBaseResult != null && protectionActive) {
                    failurePrefs.edit().remove(GuardianVpnService.KEY_FILTER_READINESS).apply()
                    startService(
                        Intent(this, GuardianVpnService::class.java)
                            .setAction(GuardianVpnService.ACTION_RELOAD_RULES)
                    )
                }
                runOnUiThread {
                    val cacheMessage = if (hadPreviousMainCache) {
                        "이전 정상 필터를 계속 사용합니다."
                    } else {
                        "앱 내 기본 DNS 규칙으로 보호를 시작할 수 있지만, 추가 광고·추적 필터는 다운로드 후 적용됩니다."
                    }
                    val guardianBaseMessage = when {
                        guardianBaseResult != null -> " Guardian 자체 규칙 ${DnsStatsNumberFormatter.format((guardianBaseResult?.blocked ?: 0).toLong())}개는 서명 검증 후 적용했습니다."
                        guardianBaseFailureCode != null -> " Guardian 자체 규칙 갱신도 실패했습니다(${SafeFailureSummary.describeCode(guardianBaseFailureCode!!)})."
                        else -> ""
                    }
                    setFilterUpdateStatus("업데이트 실패: ${SafeFailureSummary.describe(e)} · $cacheMessage$guardianBaseMessage")
                    filterUpdateButton?.text = "다시 시도"
                    filterUpdateButton?.isEnabled = true
                    homeFilterUpdateButton?.text = "다시 시도"
                    homeFilterUpdateButton?.isEnabled = true
                    securityFilterSwitch?.isEnabled = true
                    androidAdsFilterSwitch?.isEnabled = true
                    securityFilterCheckBox?.isEnabled = true
                    androidAdsFilterCheckBox?.isEnabled = true
                    syncFilterOptionControls()
                }
            }
        }
    }

    private fun protectionActionBackground(active: Boolean): GradientDrawable {
        val colors = if (active) {
            intArrayOf(Color.rgb(210, 69, 65), Color.rgb(244, 116, 74))
        } else {
            intArrayOf(Color.rgb(69, 190, 139), Color.rgb(106, 211, 161))
        }
        val outline = if (active) Color.rgb(255, 166, 145) else Color.rgb(153, 245, 201)
        return GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, colors).apply {
            cornerRadius = dp(18).toFloat()
            setStroke(dp(2), outline)
        }
    }

    private fun onHomeProtectionButtonTapped() {
        val prefs = getSharedPreferences(GuardianVpnService.PREFS, MODE_PRIVATE)
        val active = ProtectionState.isActive(
            prefs.getBoolean(GuardianVpnService.KEY_ACTIVE, false),
            GuardianVpnService.isTunnelActive()
        )
        val compatibilityPaused = prefs.getBoolean(AppForegroundPauseSettings.KEY_PAUSED, false)
        if (active || compatibilityPaused) {
            try {
                startService(
                    Intent(this, GuardianVpnService::class.java)
                        .setAction(GuardianVpnService.ACTION_STOP)
                )
            } catch (error: Exception) {
                android.util.Log.e("GuardianProtection", "Could not stop protection from the home toggle: ${SafeFailureSummary.codeFor(error)}")
                status.text = "보호 중지 요청 실패: ${SafeFailureSummary.describe(error)}"
            }
            return
        }
        requestProtection()
    }

    private fun requestProtection() {
        android.util.Log.i("GuardianProtection", "Protection button tapped; bundled-rule readiness check starting")
        if (!protectionCheckRunning.compareAndSet(false, true)) {
            android.util.Log.w("GuardianProtection", "Readiness check already running; duplicate tap ignored")
            protectionFeedback?.text = "기본 보호 규칙 상태를 확인하고 있습니다. 잠시만 기다려 주세요."
            return
        }
        startButton?.isEnabled = false
        protectionFeedback?.text = "앱에 포함된 기본 DNS 규칙을 확인하고 있습니다."
        thread(name = "guardian-protection-readiness") {
            val startedAt = android.os.SystemClock.elapsedRealtime()
            val prefs = getSharedPreferences(GuardianVpnService.PREFS, MODE_PRIVATE)
            val readiness = try {
                // The bundled rules are sufficient to bring up the DNS VPN safely.
                // Downloaded lists are optional enhancements and must never be a hard
                // prerequisite for creating the tunnel on a first install/offline device.
                val bundled = assets.open("filter_rules.txt").bufferedReader().use(FilterRuleParser::parse)
                val baselineReady = FilterStartupGate.hasUsableBundledBaseline(
                    bundled.blocked.size,
                    bundled.importantBlocked.size
                )
                val unavailable = mutableListOf<String>()
                val mainReady = runCatching { FilterListManager.hasCachedList(this) }.getOrDefault(false)
                val selected = FilterListManager.selectedProfile(this)
                val cached = FilterListManager.cachedProfile(this)
                when {
                    !mainReady -> unavailable.add("광고·추적")
                    selected.key != cached.key -> unavailable.add("선택한 ${selected.label}")
                }
                if (prefs.getBoolean(FilterListManager.KEY_SECURITY_ENABLED, false) &&
                    !runCatching { FilterListManager.hasCachedSecurityList(this) }.getOrDefault(false)
                ) unavailable.add("의심·추적 도메인")
                if (prefs.getBoolean(FilterListManager.KEY_ANDROID_ADS_ENABLED, false) &&
                    !runCatching { FilterListManager.hasCachedAndroidAdsList(this) }.getOrDefault(false)
                ) unavailable.add("Android 앱 광고")
                val notice = if (unavailable.isEmpty()) null else
                    "기본 DNS 규칙으로 먼저 연결합니다. 추가 필터는 아직 준비되지 않았습니다: ${unavailable.joinToString()}."
                android.util.Log.i(
                    "GuardianProtection",
                    "Bundled-rule readiness: ready=$baselineReady optionalFiltersMissing=${unavailable.joinToString()} elapsedMs=${android.os.SystemClock.elapsedRealtime() - startedAt}"
                )
                baselineReady to if (baselineReady) notice else "앱 내 기본 DNS 규칙이 비어 있어 보호를 시작할 수 없습니다."
            } catch (error: Exception) {
                android.util.Log.e("GuardianProtection", "Bundled filter asset could not be loaded: ${SafeFailureSummary.codeFor(error)}")
                prefs.edit().putString(GuardianVpnService.KEY_STARTUP_TRACE, ProtectionDiagnostics.exceptionTraceSummary(error)).apply()
                false to "앱 내 기본 필터 라이브러리를 읽지 못했습니다. 진단 정보를 확인해 주세요. (${ProtectionDiagnostics.exceptionTypeChain(error)})"
            } catch (error: LinkageError) {
                android.util.Log.e("GuardianProtection", "Bundled filter component could not be loaded: ${SafeFailureSummary.codeFor(error)}")
                prefs.edit().putString(GuardianVpnService.KEY_STARTUP_TRACE, ProtectionDiagnostics.exceptionTraceSummary(error)).apply()
                false to "필터 구성요소를 불러오지 못했습니다. 진단 정보를 확인해 주세요. (${ProtectionDiagnostics.exceptionTypeChain(error)})"
            }
            runOnUiThread {
                protectionCheckRunning.set(false)
                startButton?.isEnabled = true
                if (!readiness.first) {
                    pendingFilterStartNotice = null
                    protectionFeedback?.text = readiness.second
                    setFilterUpdateStatus(readiness.second ?: "기본 필터를 확인할 수 없습니다.")
                    return@runOnUiThread
                }
                pendingFilterStartNotice = readiness.second
                readiness.second?.let(::setFilterUpdateStatus)
                val consent = VpnService.prepare(this)
                android.util.Log.i("GuardianProtection", "VPN consent check complete; consentRequired=${consent != null}")
                if (consent != null) startActivityForResult(consent, REQUEST_VPN) else startProtection()
            }
        }
    }

    private fun startProtection() {
        try {
            android.util.Log.i("GuardianProtection", "Starting GuardianVpnService after VPN consent")
            // Keep class resolution inside the diagnostic boundary too: a loader
            // failure can happen while evaluating GuardianVpnService::class.java.
            val service = Intent(this, GuardianVpnService::class.java).setAction(GuardianVpnService.ACTION_START)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(service) else startService(service)
            val baseMessage = "보호 시작 요청을 전달했습니다. VPN 연결을 확인하고 있습니다."
            val notice = pendingFilterStartNotice.also { pendingFilterStartNotice = null }
            val message = listOfNotNull(baseMessage, notice).joinToString(" ")
            if (currentTab == "home" && ::status.isInitialized && ::statusTitle.isInitialized) {
                status.text = message
                statusTitle.text = "연결 확인 중"
            } else if (currentTab == "protection") {
                protectionStatusText?.text = "연결 확인 중"
                protectionFeedback?.text = message
            }
        } catch (error: Exception) {
            pendingFilterStartNotice = null
            reportProtectionStartRequestFailure(error)
        } catch (error: LinkageError) {
            // Class/native runtime loading failures are Errors, not Exceptions.
            // Keep the safe caller trace so handset-only loader failures are diagnosable.
            pendingFilterStartNotice = null
            reportProtectionStartRequestFailure(error)
        }
    }

    private fun reportProtectionStartRequestFailure(error: Throwable) {
        android.util.Log.e("GuardianProtection", "Could not dispatch GuardianVpnService start request: ${SafeFailureSummary.codeFor(error)}")
        val message = "보호 시작 중 예기치 않은 오류가 발생했습니다 " +
            "(${ProtectionDiagnostics.exceptionTypeChain(error)}): " +
            SafeFailureSummary.describe(error)
        getSharedPreferences(GuardianVpnService.PREFS, MODE_PRIVATE).edit()
            .putString(GuardianVpnService.KEY_STARTUP_TRACE, ProtectionDiagnostics.exceptionTraceSummary(error, 16))
            .putString(GuardianVpnService.KEY_STATUS, message)
            .apply()
        if (currentTab == "home" && ::status.isInitialized && ::statusTitle.isInitialized) {
            statusTitle.text = "시작하지 못했습니다"
            status.text = message
        } else if (currentTab == "protection") {
            protectionStatusText?.text = "시작하지 못했습니다"
            protectionFeedback?.text = message
        } else {
            filterStatusText?.text = "보호를 시작하지 못했습니다: $message"
        }
    }

    private fun otherSubcategorySummary(malwarePhishing: Long, cryptomining: Long, telemetry: Long, misc: Long): String =
        "기타 세부 분류(추정)  ·  악성코드/피싱 ${String.format(Locale.getDefault(), "%,d", malwarePhishing)}  ·  채굴 ${String.format(Locale.getDefault(), "%,d", cryptomining)}  ·  원격 측정 ${String.format(Locale.getDefault(), "%,d", telemetry)}  ·  기타 ${String.format(Locale.getDefault(), "%,d", misc)}"

    private fun refreshStatus() {
        val prefs = getSharedPreferences(GuardianVpnService.PREFS, MODE_PRIVATE)
        // A persisted flag can outlive an Android process kill. Confirm this
        // process still owns the VPN tunnel before showing protection as active.
        val persistedActive = prefs.getBoolean(GuardianVpnService.KEY_ACTIVE, false)
        val active = ProtectionState.isActive(persistedActive, GuardianVpnService.isTunnelActive())
        appFilterFeedback?.let { feedback ->
            val requested = prefs.getStringSet(GuardianVpnService.KEY_EXCLUDED_APPS, emptySet()).orEmpty()
            val applied = prefs.getStringSet(GuardianVpnService.KEY_EXCLUDED_APPS_APPLIED, emptySet()).orEmpty()
            val stale = prefs.getStringSet(GuardianVpnService.KEY_EXCLUDED_APPS_ERROR, emptySet()).orEmpty()
            feedback.text = when {
                stale.isNotEmpty() -> "제외 적용 실패 또는 미설치 앱 ${DnsStatsNumberFormatter.format(stale.size.toLong())}개 · 적용 ${DnsStatsNumberFormatter.format(applied.size.toLong())}/${DnsStatsNumberFormatter.format(requested.size.toLong())}"
                active && requested != applied -> "제외 적용 확인 필요 · 적용 ${DnsStatsNumberFormatter.format(applied.size.toLong())}/${DnsStatsNumberFormatter.format(requested.size.toLong())}"
                active -> "앱별 보호 제외 적용 완료 · ${DnsStatsNumberFormatter.format(applied.size.toLong())}개"
                else -> "제외 앱 ${DnsStatsNumberFormatter.format(requested.size.toLong())}개 저장됨 · 보호 연결 시 적용"
            }
        }
        val recoveryPending = prefs.getBoolean(GuardianVpnService.KEY_RECOVERY_PENDING, false) && !active
        val staleSession = persistedActive && !active && !recoveryPending
        val compatibilityPaused = prefs.getBoolean(AppForegroundPauseSettings.KEY_PAUSED, false)
        val compatibilityPackage = prefs.getString(AppForegroundPauseSettings.KEY_PAUSED_PACKAGE, null)
        val compatibilityLabel = compatibilityPackage?.let { packageId ->
            try {
                packageManager.getApplicationInfo(packageId, 0).loadLabel(packageManager).toString()
            } catch (_: Exception) {
                packageId
            }
        }
        val message = when {
            compatibilityPaused -> "${compatibilityLabel ?: "선택 앱"} 실행 중 · 기기 전체 DNS 보호가 일시 중지되었습니다. 앱을 닫으면 자동으로 다시 연결됩니다."
            recoveryPending -> "VPN 보호를 자동으로 다시 연결하고 있습니다."
            staleSession -> "VPN 서비스가 다시 연결되는 중입니다. 자동 복구가 되지 않으면 '다시 연결'을 눌러 주세요."
            else -> prefs.getString(GuardianVpnService.KEY_STATUS, null)
        }
        // Not every tab creates the dashboard status views. Update only views
        // that exist so opening Rules/Protection/Settings cannot crash the app.
        if (currentTab == "home" && ::statusTitle.isInitialized) {
            statusTitle.text = when {
                active -> "보호가 실행 중입니다"
                compatibilityPaused -> "호환 앱 실행 중 · 보호 일시 중지"
                recoveryPending -> "보호 자동 복구 중"
                staleSession -> "보호 복구 대기 중"
                else -> "보호가 꺼져 있습니다"
            }
            statusDot.text = when {
                active -> "●  보호 중"
                compatibilityPaused -> "●  호환 앱으로 일시 중지"
                recoveryPending || staleSession -> "●  자동 복구 중"
                else -> "●  보호 꺼짐"
            }
            statusDot.setTextColor(
                when {
                    active || recoveryPending || staleSession -> accent
                    compatibilityPaused -> Color.rgb(255, 190, 80)
                    else -> red
                }
            )
            startButton?.text = when {
                active -> "■  보호 중지"
                compatibilityPaused -> "■  보호 완전 중지"
                recoveryPending -> "↻  보호 복구 중"
                staleSession -> "↻  다시 연결"
                else -> "▶  보호 시작"
            }
            // Keep the primary action visually prominent in both states:
            // emerald for starting protection, coral for stopping it.
            startButton?.isEnabled = !recoveryPending
            startButton?.setTextColor(if (active || compatibilityPaused) Color.WHITE else Color.rgb(8, 30, 25))
            startButton?.background = protectionActionBackground(active || compatibilityPaused)
            startButton?.elevation = dp(7).toFloat()
            startButton?.alpha = if (recoveryPending) 0.68f else 1f
        }
        if (currentTab == "home" && ::status.isInitialized) {
            status.text = message ?: if (active) "DNS 보호 서비스가 실행 중입니다." else "보호 시작을 눌러 VPN 권한을 승인하세요."
        }
        if (currentTab == "protection") {
            protectionStatusText?.text = when {
                active -> "보호가 실행 중입니다"
                compatibilityPaused -> "호환 앱 실행 중 · 보호 일시 중지"
                recoveryPending -> "보호 자동 복구 중"
                staleSession -> "보호 복구 대기 중"
                else -> "보호가 꺼져 있습니다"
            }
            protectionStatusDetail?.text = ProtectionDiagnostics.statusDetail(
                active,
                prefs.getLong(GuardianVpnService.KEY_DNS_QUERIES, 0L),
                prefs.getLong(GuardianVpnService.KEY_DNS_BLOCKED, 0L),
                prefs.getLong(GuardianVpnService.KEY_DNS_FORWARDED, 0L),
                prefs.getLong(GuardianVpnService.KEY_DNS_FAILED, 0L),
                privateDnsMode(),
                message
            )
        }
        statsText?.text = "질의 ${DnsStatsNumberFormatter.format(prefs.getLong(GuardianVpnService.KEY_DNS_QUERIES, 0L))} · 차단 ${DnsStatsNumberFormatter.format(prefs.getLong(GuardianVpnService.KEY_DNS_BLOCKED, 0L))} · 전달 ${DnsStatsNumberFormatter.format(prefs.getLong(GuardianVpnService.KEY_DNS_FORWARDED, 0L))} · 실패 ${DnsStatsNumberFormatter.format(prefs.getLong(GuardianVpnService.KEY_DNS_FAILED, 0L))} · 무시 ${DnsStatsNumberFormatter.format(prefs.getLong(GuardianVpnService.KEY_DNS_IGNORED, 0L))}"
        val totalQueries = prefs.getLong(GuardianVpnService.KEY_DNS_QUERIES, 0L)
        val blockedQueries = prefs.getLong(GuardianVpnService.KEY_DNS_BLOCKED, 0L)
        val blockRate = if (totalQueries > 0L) blockedQueries * 100.0 / totalQueries else 0.0
        blockRateValue?.text = String.format(Locale.getDefault(), "%.1f%%", blockRate)
        blockedCountValue?.text = String.format(Locale.getDefault(), "%,d", blockedQueries)
        queryCountValue?.text = String.format(Locale.getDefault(), "%,d", totalQueries)
        val adCount = prefs.getLong(GuardianVpnService.KEY_DNS_AD_BLOCKED, 0L)
        val trackerCount = prefs.getLong(GuardianVpnService.KEY_DNS_TRACKER_BLOCKED, 0L)
        val analyticsCount = prefs.getLong(GuardianVpnService.KEY_DNS_ANALYTICS_BLOCKED, 0L)
        val telemetryCount = prefs.getLong(GuardianVpnService.KEY_DNS_TELEMETRY_BLOCKED, 0L)
        val fingerprintingCount = prefs.getLong(GuardianVpnService.KEY_DNS_FINGERPRINTING_BLOCKED, 0L)
        val socialCount = prefs.getLong(GuardianVpnService.KEY_DNS_SOCIAL_BLOCKED, 0L)
        val otherCount = prefs.getLong(GuardianVpnService.KEY_DNS_OTHER_BLOCKED, 0L)
        adBlockedValue?.text = String.format(Locale.getDefault(), "%,d", adCount)
        trackerBlockedValue?.text = String.format(Locale.getDefault(), "%,d", trackerCount)
        analyticsBlockedValue?.text = String.format(Locale.getDefault(), "%,d", analyticsCount)
        telemetryBlockedValue?.text = String.format(Locale.getDefault(), "%,d", telemetryCount)
        fingerprintingBlockedValue?.text = String.format(Locale.getDefault(), "%,d", fingerprintingCount)
        socialBlockedValue?.text = String.format(Locale.getDefault(), "%,d", socialCount)
        otherBlockedValue?.text = String.format(Locale.getDefault(), "%,d", otherCount)
        otherSubcategoryValue?.text = otherSubcategorySummary(
            prefs.getLong(GuardianVpnService.KEY_DNS_OTHER_MALWARE_PHISHING_BLOCKED, 0L),
            prefs.getLong(GuardianVpnService.KEY_DNS_OTHER_CRYPTOMINING_BLOCKED, 0L),
            prefs.getLong(GuardianVpnService.KEY_DNS_OTHER_TELEMETRY_BLOCKED, 0L),
            prefs.getLong(GuardianVpnService.KEY_DNS_OTHER_MISC_BLOCKED, 0L)
        )
        val estimatedSavedData = estimatedSavedDataLabel(blockedQueries)
        savedDataValue?.text = estimatedSavedData
        homeSavedDataValue?.text = estimatedSavedData
        activityChart?.update(adCount, trackerCount, otherCount, prefs.getLong(GuardianVpnService.KEY_DNS_FORWARDED, 0L))
        recentText?.text = DnsRecentEventLog.display(prefs.getString(GuardianVpnService.KEY_DNS_RECENT, null))
            .ifBlank { "아직 기록된 DNS 활동이 없습니다." }
        diagnosticText?.text = "마지막 패킷 진단: ${prefs.getString(GuardianVpnService.KEY_DNS_DIAGNOSTIC, "아직 기록 없음")}"
        updateCompatibilityPauseStatus()
    }

    private fun loadUserRulesIntoEditors() {
        val prefs = getSharedPreferences(GuardianVpnService.PREFS, MODE_PRIVATE)
        blockRulesInput.setText(prefs.getString(GuardianVpnService.KEY_USER_BLOCK, "") ?: "")
        allowRulesInput.setText(prefs.getString(GuardianVpnService.KEY_USER_ALLOW, "") ?: "")
    }

    private fun saveUserRules() {
        val block = parseEditor(blockRulesInput, "차단 목록") ?: return
        val allow = parseEditor(allowRulesInput, "허용 목록") ?: return
        val prefs = getSharedPreferences(GuardianVpnService.PREFS, MODE_PRIVATE)
        prefs.edit().putString(GuardianVpnService.KEY_USER_BLOCK, block.joinToString("\n"))
            .putString(GuardianVpnService.KEY_USER_ALLOW, allow.joinToString("\n")).apply()
        val protectionActive = ProtectionState.isActive(
            prefs.getBoolean(GuardianVpnService.KEY_ACTIVE, false),
            GuardianVpnService.isTunnelActive()
        )
        if (protectionActive) {
            startService(Intent(this, GuardianVpnService::class.java).setAction(GuardianVpnService.ACTION_RELOAD_RULES))
            rulesFeedback?.text = "규칙을 저장하고 적용을 요청했습니다."
        } else rulesFeedback?.text = "규칙을 저장했습니다. 다음 보호 시작 시 적용됩니다."
    }

    private fun parseEditor(editor: EditText, label: String): List<String>? {
        val domains = linkedSetOf<String>()
        for ((index, raw) in editor.text.toString().lineSequence().withIndex()) {
            val value = raw.trim()
            if (value.isEmpty() || value.startsWith("#")) continue
            val domain = DomainFilter.normalizeRuleDomain(value)
            if (domain == null) {
                rulesFeedback?.text = "$label ${index + 1}번째 줄의 도메인을 확인하세요: $value"
                return null
            }
            domains.add(domain)
            if (domains.size > MAX_USER_RULES) {
                rulesFeedback?.text = "${label}은 최대 ${MAX_USER_RULES}개까지 등록할 수 있습니다."
                return null
            }
        }
        return domains.toList()
    }

    private fun recordSettingsUpdateCheck(channel: String) {
        getSharedPreferences(UPDATE_CHECK_THROTTLE_PREFS, MODE_PRIVATE)
            .edit()
            .putLong("last_settings_check_$channel", System.currentTimeMillis())
            .apply()
    }

    private fun setUpdateActionButtons(
        checkButton: Button?,
        installButton: Button,
        checking: Boolean,
        hasVerifiedApk: Boolean
    ) {
        val state = GuardianUpdateActionPolicy.resolve(checking, hasVerifiedApk)
        checkButton?.isEnabled = state.checkEnabled
        checkButton?.alpha = if (state.checkEnabled) 1f else 0.58f
        setUpdateInstallButtonReady(installButton, state.installEnabled)
    }

    private fun setUpdateInstallButtonReady(button: Button, ready: Boolean) {
        button.isEnabled = ready
        button.setTextColor(if (ready) bg else muted)
        button.background = shape(if (ready) accent else panel2, 12).apply {
            setStroke(dp(1), if (ready) accent else muted)
        }
        button.alpha = if (ready) 1f else 0.78f
    }

    private fun applyToggleTint(toggle: CompoundButton) {
        toggle.buttonTintList = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(accent, muted)
        )
    }

    private fun applyAppSelectionTint(toggle: CompoundButton) {
        // Unchecked selection boxes must remain visible on light and dark cards.
        toggle.buttonTintList = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(accent, inputStroke)
        )
    }

    private fun withDropdownChevron(spinner: Spinner): FrameLayout = FrameLayout(this).apply {
        // Keep the affordance visible without letting the arrow dominate compact form rows.
        spinner.setPadding(spinner.paddingLeft, spinner.paddingTop, dp(24), spinner.paddingBottom)
        addView(spinner, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ))
        addView(TextView(this@MainActivity).apply {
            text = "▾"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(accent)
            isClickable = false
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, FrameLayout.LayoutParams(dp(24), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.END or Gravity.CENTER_VERTICAL))
    }

    private fun darkSpinnerAdapter(
        items: List<String>,
        selectedItemOutline: Boolean = true
    ): ArrayAdapter<String> =
        object : ArrayAdapter<String>(this, android.R.layout.simple_spinner_item, items) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                return (super.getView(position, convertView, parent) as TextView).apply {
                    setTextColor(white)
                    textSize = 13f
                    setPadding(dp(12), dp(9), dp(12), dp(9))
                    // Some dropdowns already have an outlined Spinner surface.
                    // Do not draw a second nested box inside that surface.
                    background = if (selectedItemOutline) {
                        shape(inputSurface, 10).apply { setStroke(dp(1), inputStroke) }
                    } else {
                        null
                    }
                }
            }

            override fun getDropDownView(position: Int, convertView: View?, parent: ViewGroup): View {
                return (super.getDropDownView(position, convertView, parent) as TextView).apply {
                    setTextColor(white)
                    textSize = 13f
                    setPadding(dp(14), dp(12), dp(14), dp(12))
                    background = shape(panel, 0)
                }
            }
        }

    private fun estimatedSavedDataLabel(blockedQueries: Long): String =
        EstimatedSavedDataFormatter.label(blockedQueries)

    private inner class ActivityStatsChart : View(this@MainActivity) {
        private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = white
            textSize = dp(11).toFloat()
            typeface = Typeface.DEFAULT
        }
        private val values = LongArray(4)
        private val labels = arrayOf("광고 차단", "추적 차단", "기타 차단", "정상 전달")
        private val colors = intArrayOf(Color.rgb(255, 166, 94), Color.rgb(116, 167, 255), accent, muted)

        fun update(ads: Long, trackers: Long, other: Long, forwarded: Long) {
            values[0] = ads.coerceAtLeast(0L)
            values[1] = trackers.coerceAtLeast(0L)
            values[2] = other.coerceAtLeast(0L)
            values[3] = forwarded.coerceAtLeast(0L)
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val maxValue = values.maxOrNull()?.coerceAtLeast(1L) ?: 1L
            val labelWidth = dp(76).toFloat()
            val rightPadding = dp(38).toFloat()
            val barWidth = (width - labelWidth - rightPadding).coerceAtLeast(dp(20).toFloat())
            val rowHeight = height / 4f
            for (i in values.indices) {
                val top = i * rowHeight + dp(7)
                textPaint.color = muted
                canvas.drawText(labels[i], 0f, top + dp(12), textPaint)
                val barTop = top + dp(20)
                val barHeight = dp(12).toFloat()
                barPaint.color = panel2
                canvas.drawRoundRect(labelWidth, barTop, labelWidth + barWidth, barTop + barHeight, dp(6).toFloat(), dp(6).toFloat(), barPaint)
                val fraction = values[i].toDouble() / maxValue.toDouble()
                barPaint.color = colors[i]
                canvas.drawRoundRect(labelWidth, barTop, labelWidth + (barWidth * fraction).toFloat().coerceAtLeast(if (values[i] > 0L) dp(3).toFloat() else 0f), barTop + barHeight, dp(6).toFloat(), dp(6).toFloat(), barPaint)
                textPaint.color = white
                textPaint.textAlign = Paint.Align.RIGHT
                canvas.drawText(String.format(Locale.getDefault(), "%,d", values[i]), width.toFloat(), top + dp(12), textPaint)
                textPaint.textAlign = Paint.Align.LEFT
            }
        }
    }

    private fun metricCard(label: String, value: TextView, tint: Int) = card(panel, 15).apply {
        setPadding(dp(12), dp(12), dp(8), dp(10))
        addView(text(label, 10f, muted, false))
        value.setTextColor(tint)
        addView(value.withTop(7))
    }

    private fun infoCard(number: String, title: String, subtitle: String, tint: Int) = card(panel2, 16).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(14), dp(13), dp(12), dp(12))
        addView(text(number, 10f, tint, true))
        addView(text(title, 14f, white, true).withTop(7))
        addView(text(subtitle, 10f, muted, false).withTop(4))
    }

    private fun infoRow(title: String, subtitle: String, value: String, tint: Int) = card(panel, 16).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(15), dp(15), dp(15), dp(15))
        val labels = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL }
        labels.addView(text(title, 14f, white, true))
        labels.addView(text(subtitle, 11f, muted, false).withTop(4))
        addView(labels, LinearLayout.LayoutParams(0, -2, 1f))
        addView(text(value, 11f, tint, true))
    }.withTop(10)

    private fun card(color: Int, radius: Int) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = shape(color, radius)
    }

    private fun text(value: String, size: Float, color: Int, bold: Boolean) = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun domainEditor(hintText: String) = EditText(this).apply {
        hint = hintText
        setHintTextColor(muted)
        setTextColor(white)
        textSize = 13f
        gravity = Gravity.TOP or Gravity.START
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        setSingleLine(false)
        minLines = 3
        setPadding(dp(13), dp(13), dp(13), dp(13))
        background = shape(inputSurface, 13).apply { setStroke(dp(1), inputStroke) }
    }

    private fun editorHeight() = LinearLayout.LayoutParams(-1, dp(120))
    private fun shape(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }
    private fun space(width: Int) = View(this).apply { layoutParams = LinearLayout.LayoutParams(width, 1) }
    private fun View.withTop(value: Int): View {
        val p = layoutParams as? LinearLayout.LayoutParams ?: LinearLayout.LayoutParams(-1, -2)
        p.topMargin = dp(value)
        layoutParams = p
        return this
    }
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val UPDATE_CHECK_THROTTLE_PREFS = "guardian_update_check_throttle"
        private const val REQUEST_VPN = 100
        private const val REQUEST_PREMIUM_APK = 104
        private const val MAX_USER_RULES = 1000
        private const val KEY_APP_INVENTORY_DISCLOSURE_ACCEPTED = "app_inventory_disclosure_accepted_v1"
        private const val STATE_CURRENT_TAB = "guardian.ui.current_tab"
        private const val UI_STATE_PREFS = "guardian_ui_state"
        private const val PREF_LAST_SELECTED_TAB = "last_selected_tab"
        private const val STATE_FOCUS_LICENSE_ACTIVATION = "guardian.ui.focus_license_activation"
        private const val STATE_RULE_EDITOR_EXPANDED = "guardian.ui.rule_editor_expanded"
        private const val STATE_RULE_BLOCK_DRAFT = "guardian.ui.rule_block_draft"
        private const val STATE_RULE_ALLOW_DRAFT = "guardian.ui.rule_allow_draft"
        private const val STATE_SCROLL_Y = "guardian.ui.scroll_y"
    }
}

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
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.ShapeDrawable
import android.graphics.drawable.shapes.PathShape
import android.net.VpnService
import android.provider.Settings
import android.os.Build
import android.os.Handler
import android.os.Looper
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
import android.widget.ProgressBar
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

class MainActivity : Activity() {
    private val updateCheckHandler = Handler(Looper.getMainLooper())
    private val developmentUpdateCheck = object : Runnable {
        override fun run() {
            if (BuildConfig.DEBUG && !isFinishing && !isDestroyed) {
                checkAppUpdateOnStartup()
                updateCheckHandler.postDelayed(this, GuardianAutoUpdateCheckPolicy.DEVELOPMENT_INTERVAL_MILLIS)
            }
        }
    }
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
    private var rulesFeedback: TextView? = null
    private var statsText: TextView? = null
    private var recentText: TextView? = null
    private var blockedDomainSummaryText: TextView? = null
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
    private var inlineRulesEditorExpanded = false
    private var restoreInlineRulesEditor = false
    private var blockRateValue: TextView? = null
    private var blockedCountValue: TextView? = null
    private var queryCountValue: TextView? = null
    private val dnsCategoryValueViews = mutableListOf<TextView>()
    private var savedDataValue: TextView? = null
    private var activityChart: ActivityStatsChart? = null
    private var receiverRegistered = false
    private var currentTab = "home"
    private val tabBackStack = mutableListOf<String>()
    // Reused across tab rebuilds to keep navigation taps responsive.
    private var companyLogoBitmap: android.graphics.Bitmap? = null
    private var contentScrollView: ScrollView? = null
    private var focusLicenseActivationOnBuild = false
    private var licenseKeyInput: EditText? = null
    private var googlePlayBillingManager: GooglePlayBillingManager? = null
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
            }
        }
    }

    private val bg = Color.rgb(10, 16, 30)
    private val panel = Color.rgb(20, 29, 48)
    private val panel2 = Color.rgb(27, 39, 61)
    private val accent = Color.rgb(62, 207, 142) // Guardian emerald primary (#3ECF8E), inspired by awesome-design-md Supabase palette
    private val muted = Color.rgb(151, 166, 190)
    private val white = Color.rgb(241, 246, 255)
    private val red = Color.rgb(255, 112, 125)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = bg
        window.navigationBarColor = bg
        window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        window.decorView.systemUiVisibility = 0
        val persistedTab = getSharedPreferences(UI_STATE_PREFS, MODE_PRIVATE)
            .getString(PREF_LAST_SELECTED_TAB, null)
        val restoredTab = ActivityScreenState.restoreTab(
            savedInstanceState?.getString(STATE_CURRENT_TAB),
            persistedTab
        )
        val restoredScrollY = savedInstanceState?.getInt(STATE_SCROLL_Y, 0) ?: 0
        val retainedRuleDraft = lastNonConfigurationInstance as? RuleEditorDraft
        if (savedInstanceState != null) {
            android.util.Log.i(
                "GuardianUI",
                "Activity restored after configuration change; tab=$restoredTab scrollY=$restoredScrollY hasRuleDraft=${retainedRuleDraft != null}"
            )
        }
        savedInstanceState?.getStringArrayList(STATE_TAB_BACK_STACK)?.let { tabBackStack.addAll(it) }
        val restoreLicenseFocus = savedInstanceState?.getBoolean(STATE_FOCUS_LICENSE_ACTIVATION, false) == true
        val restoreInlineRuleDraft = restoredTab == "settings" &&
            (retainedRuleDraft?.inlineSettingsExpanded == true ||
                savedInstanceState?.getBoolean(STATE_INLINE_RULES_EDITOR_EXPANDED, false) == true) &&
            getSharedPreferences(UI_STATE_PREFS, MODE_PRIVATE)
                .getString("settings_selected_section_v1", "general") == "filtering"
        restoreInlineRulesEditor = restoreInlineRuleDraft
        showTab(restoredTab, focusLicenseActivation = restoreLicenseFocus)
        if (restoredTab == "rules") {
            retainedRuleDraft?.let { draft ->
                blockRulesInput.setText(draft.blockRules)
                allowRulesInput.setText(draft.allowRules)
            }
        } else if (restoreInlineRuleDraft) {
            blockRulesInput.setText(
                retainedRuleDraft?.blockRules
                    ?: savedInstanceState?.getString(STATE_INLINE_BLOCK_RULES_DRAFT).orEmpty()
            )
            allowRulesInput.setText(
                retainedRuleDraft?.allowRules
                    ?: savedInstanceState?.getString(STATE_INLINE_ALLOW_RULES_DRAFT).orEmpty()
            )
            inlineRulesEditorExpanded = true
        }
        val restoreEditorIntoView = restoreInlineRuleDraft ||
            (restoredTab == "rules" && retainedRuleDraft != null)
        if ((restoredScrollY > 0 || restoreEditorIntoView) && !restoreLicenseFocus) {
            contentScrollView?.let { scroll ->
                scroll.viewTreeObserver.addOnGlobalLayoutListener(object : android.view.ViewTreeObserver.OnGlobalLayoutListener {
                    override fun onGlobalLayout() {
                        scroll.viewTreeObserver.removeOnGlobalLayoutListener(this)
                        if (restoreEditorIntoView) {
                            // Keep the restored editor visible. The Filtering editor
                            // lives below its rule summaries inside the Settings scroll
                            // surface, so restoring only the previous scrollY can leave
                            // the expanded panel below the fixed bottom navigation.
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
                            "Restored Activity scroll position; requested=$restoredScrollY actual=${scroll.scrollY} max=${maximumScroll.coerceAtLeast(0)}"
                        )
                    }
                })
            }
        }
        requestNotificationPermissionIfNeeded()
        val filterPrefs = getSharedPreferences(GuardianVpnService.PREFS, MODE_PRIVATE)
        // One-time migration: turn on the Android app-ad SDK list for existing
        // installations too, not just fresh installs whose preference is absent.
        if (!filterPrefs.getBoolean("android_ads_default_enabled_v1", false)) {
            filterPrefs.edit()
                .putBoolean(FilterListManager.KEY_ANDROID_ADS_ENABLED, true)
                .putBoolean("android_ads_default_enabled_v1", true)
                .apply()
        }
        // Temporary rollout: enable the malware/phishing list for existing and
        // new installations. Its cache is fetched by the startup update check.
        if (!filterPrefs.getBoolean("security_filter_default_enabled_v1", false)) {
            filterPrefs.edit()
                .putBoolean(FilterListManager.KEY_SECURITY_ENABLED, true)
                .putBoolean("security_filter_default_enabled_v1", true)
                .apply()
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
        // Check the app's own update channel in the background. If a newer,
        // signature- and hash-verified APK is available, offer the Android
        // package installer; Android still requires the user to confirm install.
        checkAppUpdateOnStartup()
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

    private fun checkAppUpdateOnStartup() {
        val channel = when {
            BuildConfig.DEBUG -> "dev"
            BuildConfig.GUARDIAN_STABLE_UPDATER_ENABLED -> "stable"
            else -> return // Play Store builds are updated by Google Play.
        }
        val interval = if (channel == "dev") {
            GuardianAutoUpdateCheckPolicy.DEVELOPMENT_INTERVAL_MILLIS
        } else {
            GuardianAutoUpdateCheckPolicy.STABLE_INTERVAL_MILLIS
        }
        val prefs = getSharedPreferences(UPDATE_CHECK_THROTTLE_PREFS, MODE_PRIVATE)
        val key = "last_startup_check_$channel"
        val dismissedVersionKey = "dismissed_startup_version_$channel"
        val now = System.currentTimeMillis()
        if (!GuardianAutoUpdateCheckPolicy.shouldCheck(prefs.getLong(key, 0L), now, interval)) return
        prefs.edit().putLong(key, now).apply()

        thread(name = "guardian-startup-app-update") {
            try {
                val updateVersion: String
                val updateVersionCode: Int
                val apk: File
                if (channel == "dev") {
                    val update = DevUpdateManager.checkForUpdate() ?: return@thread
                    updateVersion = update.versionName
                    updateVersionCode = update.versionCode
                    if (!GuardianAutoUpdateCheckPolicy.shouldPromptForAvailableVersion(
                            prefs.getInt(dismissedVersionKey, 0), updateVersionCode
                        )) return@thread
                    apk = DevUpdateManager.download(this@MainActivity, update)
                } else {
                    val update = GuardianStableUpdateManager.checkForUpdate() ?: return@thread
                    updateVersion = update.versionName
                    updateVersionCode = update.versionCode
                    if (!GuardianAutoUpdateCheckPolicy.shouldPromptForAvailableVersion(
                            prefs.getInt(dismissedVersionKey, 0), updateVersionCode
                        )) return@thread
                    apk = GuardianStableUpdateManager.download(this@MainActivity, update)
                }
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    val dialog = AlertDialog.Builder(this@MainActivity)
                        .setTitle("Guardian 새 버전")
                        .setMessage(
                            "새 버전 $updateVersion 을(를) 사용할 수 있습니다.\\n" +
                                "APK 다운로드와 SHA-256·패키지·서명 인증서 검증을 완료했습니다. 지금 설치하시겠습니까?"
                        )
                        .setNegativeButton("나중에") { _, _ ->
                            prefs.edit().putInt(dismissedVersionKey, updateVersionCode).apply()
                        }
                        .setPositiveButton("업데이트 설치", null)
                        .create()
                    dialog.setOnShowListener {
                        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                            try {
                                val launched = if (channel == "dev") {
                                    DevUpdateManager.install(this@MainActivity, apk)
                                } else {
                                    GuardianStableUpdateManager.install(this@MainActivity, apk)
                                }
                                if (!launched) {
                                    Toast.makeText(
                                        this@MainActivity,
                                        "앱 설치 권한을 허용한 뒤 설정 > 프로그램 업데이트에서 다시 설치해 주세요.",
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                                dialog.dismiss()
                            } catch (error: Exception) {
                                Toast.makeText(
                                    this@MainActivity,
                                    "업데이트 설치 화면을 열지 못했습니다: " + SafeFailureSummary.describe(error),
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        }
                    }
                    dialog.show()
                }
            } catch (error: Exception) {
                android.util.Log.w(
                    "GuardianUpdater",
                    "Startup app update check failed; channel=$channel code=${SafeFailureSummary.codeFor(error)}"
                )
            }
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
                val lastUpdate = FilterListManager.lastUpdatedAt(this)
                val updateInterval = filterPrefs.getLong(
                    FilterListManager.KEY_UPDATE_INTERVAL_MS,
                    24L * 60L * 60L * 1000L
                )
                val securityEnabled = filterPrefs.getBoolean(FilterListManager.KEY_SECURITY_ENABLED, false)
                val hasMainCache = FilterListManager.hasCachedFile(this)
                val selectedProfileKey = FilterListManager.selectedProfile(this).key
                val cachedProfileKey = FilterListManager.cachedProfile(this).key
                val profileChanged = hasMainCache && selectedProfileKey != cachedProfileKey
                val securityStale = securityEnabled && (
                    !FilterListManager.hasCachedSecurityList(this) ||
                        System.currentTimeMillis() - FilterListManager.lastSecurityUpdatedAt(this) >= updateInterval
                    )
                val androidAdsEnabled = filterPrefs.getBoolean(FilterListManager.KEY_ANDROID_ADS_ENABLED, true)
                val androidAdsStale = androidAdsEnabled && (
                    !FilterListManager.hasCachedAndroidAdsList(this) ||
                        System.currentTimeMillis() - FilterListManager.lastAndroidAdsUpdatedAt(this) >= updateInterval
                    )
                val initialMainMissing = !FilterListManager.hasCachedList(this)
                val initialSecurityMissing = securityEnabled && !FilterListManager.hasCachedSecurityList(this)
                val initialAndroidAdsMissing = androidAdsEnabled && !FilterListManager.hasCachedAndroidAdsList(this)
                val scheduledRefreshDue = autoUpdate && (
                    System.currentTimeMillis() - lastUpdate >= updateInterval ||
                        securityStale || androidAdsStale || profileChanged
                    )
                val needsUpdate = FilterStartupPolicy.shouldRefresh(
                    mainCacheMissing = initialMainMissing,
                    securityCacheMissing = initialSecurityMissing,
                    securityEnabled = securityEnabled,
                    androidAdsCacheMissing = initialAndroidAdsMissing,
                    androidAdsEnabled = androidAdsEnabled,
                    scheduledRefreshDue = scheduledRefreshDue,
                    mainProfileChanged = profileChanged
                )
                android.util.Log.i(
                    "Guardian",
                    "Startup filter readiness: mainMissing=$initialMainMissing securityMissing=$initialSecurityMissing " +
                        "androidAdsMissing=$initialAndroidAdsMissing autoUpdate=$autoUpdate profileChanged=$profileChanged " +
                        "selectedProfile=$selectedProfileKey cachedProfile=$cachedProfileKey scheduledDue=$scheduledRefreshDue"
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
        android.util.Log.i("GuardianUI", "Saving Activity state; tab=$currentTab scrollY=$savedScrollY")
        outState.putString(STATE_CURRENT_TAB, currentTab)
        outState.putStringArrayList(STATE_TAB_BACK_STACK, ArrayList(tabBackStack))
        outState.putBoolean(STATE_FOCUS_LICENSE_ACTIVATION, focusLicenseActivationOnBuild)
        outState.putInt(STATE_SCROLL_Y, savedScrollY)
        outState.putBoolean(STATE_INLINE_RULES_EDITOR_EXPANDED, inlineRulesEditorExpanded)
        if (currentTab == "settings" && inlineRulesEditorExpanded &&
            ::blockRulesInput.isInitialized && ::allowRulesInput.isInitialized) {
            outState.putString(STATE_INLINE_BLOCK_RULES_DRAFT, blockRulesInput.text.toString())
            outState.putString(STATE_INLINE_ALLOW_RULES_DRAFT, allowRulesInput.text.toString())
        }
        super.onSaveInstanceState(outState)
    }

    private data class RuleEditorDraft(
        val blockRules: String,
        val allowRules: String,
        val inlineSettingsExpanded: Boolean = false
    )

    override fun onRetainNonConfigurationInstance(): Any? {
        val keepRulesDraft = currentTab == "rules"
        val keepInlineSettingsDraft = currentTab == "settings" && inlineRulesEditorExpanded
        if ((!keepRulesDraft && !keepInlineSettingsDraft) ||
            !::blockRulesInput.isInitialized || !::allowRulesInput.isInitialized) return null
        val draft = RuleEditorDraft(
            blockRulesInput.text.toString(),
            allowRulesInput.text.toString(),
            inlineSettingsExpanded = keepInlineSettingsDraft
        )
        android.util.Log.i(
            "GuardianUI",
            "Retaining rule editor draft; inlineSettingsExpanded=${draft.inlineSettingsExpanded} blockChars=${draft.blockRules.length} allowChars=${draft.allowRules.length}"
        )
        return draft
    }

    private fun animateSettingsPanel(panel: View, expanded: Boolean) {
        panel.animate().cancel()
        if (expanded) {
            panel.visibility = View.VISIBLE
            panel.alpha = 0f
            panel.translationY = -dp(14).toFloat()
            panel.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(230L)
                .start()
        } else {
            panel.animate()
                .alpha(0f)
                .translationY(-dp(10).toFloat())
                .setDuration(180L)
                .withEndAction {
                    panel.visibility = View.GONE
                    panel.alpha = 1f
                    panel.translationY = 0f
                }
                .start()
        }
    }

    private fun showExitConfirmation() {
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

    private fun showPremiumAfterLicenseAction(embedded: Boolean) {
        tabBackStack.clear()
        if (embedded) {
            getSharedPreferences(UI_STATE_PREFS, MODE_PRIVATE).edit()
                .putString("settings_selected_section_v1", "premium")
                .putBoolean("settings_pro_activation_expanded_v1", false)
                .apply()
            showTab("settings")
        } else {
            showTab("premium")
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (tabBackStack.isNotEmpty()) {
            val previous = tabBackStack.removeAt(tabBackStack.lastIndex)
            showTab(previous)
            return
        }
        if (currentTab != "home") {
            showTab("home")
            return
        }
        showExitConfirmation()
    }

    override fun onStart() {
        super.onStart()
        val filter = IntentFilter(GuardianVpnService.ACTION_STATUS_CHANGED).apply {
            addAction(FilterUpdateWorker.ACTION_FILTERS_CHANGED)
            addAction(GuardianVpnService.ACTION_UPSTREAM_TEST_RESULT)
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

    override fun onPause() {
        // Stop the one-minute development update poll as soon as the app leaves
        // the foreground. onResume() will restart it with the normal throttle.
        updateCheckHandler.removeCallbacks(developmentUpdateCheck)
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        // Development builds re-check when the app returns to foreground, throttled
        // to one minute. This keeps the dev feedback loop short without polling
        // continuously while the user is working in the app.
        checkAppUpdateOnStartup()
        if (BuildConfig.DEBUG) {
            updateCheckHandler.removeCallbacks(developmentUpdateCheck)
            updateCheckHandler.postDelayed(
                developmentUpdateCheck,
                GuardianAutoUpdateCheckPolicy.DEVELOPMENT_INTERVAL_MILLIS
            )
        }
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
        if (currentTab == "settings" &&
            getSharedPreferences(UI_STATE_PREFS, MODE_PRIVATE)
                .getString("settings_selected_section_v1", "general") == "premium"
        ) {
            getGooglePlayBillingManager()?.restorePurchases(silentIfEmpty = true)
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
        val pending = prefs.getBoolean(GuardianVpnService.KEY_RECOVERY_PENDING, false)
        val pendingAt = prefs.getLong("protection_recovery_requested_at", 0L)
        if (pending && now - pendingAt < 30_000L) return

        val lastAttempt = prefs.getLong("protection_ui_restore_retry_at", 0L)
        if (now - lastAttempt < 15_000L) return

        // A boot receiver cannot display Android's VPN consent UI. If Android
        // revoked Guardian's prepared-VPN grant, request consent when the user
        // next opens the app instead of repeatedly starting a service that
        // cannot establish a TUN interface.
        val vpnConsent = VpnService.prepare(this)
        if (vpnConsent != null) {
            prefs.edit()
                .putLong("protection_ui_restore_retry_at", now)
                .putBoolean(GuardianVpnService.KEY_RECOVERY_PENDING, false)
                .putString(
                    GuardianVpnService.KEY_STATUS,
                    "Android VPN 권한이 해제되었습니다. 다시 승인하면 보호가 재개됩니다."
                )
                .commit()
            android.util.Log.i("GuardianProtection", "UI recovery requires renewed Android VPN consent")
            startActivityForResult(vpnConsent, REQUEST_VPN)
            return
        }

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

    override fun onDestroy() {
        googlePlayBillingManager?.close()
        googlePlayBillingManager = null
        super.onDestroy()
    }

    override fun onStop() {
        updateCheckHandler.removeCallbacks(developmentUpdateCheck)
        if (receiverRegistered) {
            unregisterReceiver(stateReceiver)
            receiverRegistered = false
        }
        super.onStop()
    }

    @Deprecated("Deprecated in Android API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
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

    /**
     * Give Settings an immediate visual response before constructing its many controls.
     * The previous synchronous render built the entire long settings form on the tap
     * callback, so slower devices could appear to ignore the button.
     */
    private fun navigateToTab(
        tab: String,
        focusLicenseActivation: Boolean = false,
        focusAppExclusions: Boolean = false
    ) {
        if (tab == currentTab) {
            // Re-selecting the active Settings destination must return from a
            // nested category to the Settings landing category. Without this,
            // the selected bottom-navigation item is a no-op and users can get
            // stranded in a deep Settings panel with no predictable reset path.
            if (tab == "settings") {
                tabBackStack.clear()
                getSharedPreferences(UI_STATE_PREFS, MODE_PRIVATE).edit()
                    .putString("settings_selected_section_v1", "general")
                    .apply()
                showTab("settings")
            }
            return
        }
        val primaryDestinations = GuardianNavigation.primaryItems.map { it.id }.toSet()
        if (tab in primaryDestinations) tabBackStack.clear() else tabBackStack.add(currentTab)
        if (tab != "settings") {
            showTab(tab, focusLicenseActivation = focusLicenseActivation, focusAppExclusions = focusAppExclusions)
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
                showTab("settings", focusLicenseActivation = focusLicenseActivation, focusAppExclusions = focusAppExclusions)
            }
        }, 96L)
    }

    private fun showTab(
        tab: String,
        focusLicenseActivation: Boolean = false,
        focusAppExclusions: Boolean = false
    ) {
        currentTab = tab
        getSharedPreferences(UI_STATE_PREFS, MODE_PRIVATE).edit()
            .putString(PREF_LAST_SELECTED_TAB, tab)
            .apply()
        focusLicenseActivationOnBuild = focusLicenseActivation && tab == "license-activation"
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
        blockedDomainSummaryText = null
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
        dnsCategoryValueViews.clear()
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
            setPadding(horizontalPadding, dp(20), horizontalPadding, dp(24))
        }
        body.addView(header())
        when (tab) {
            "home" -> buildHome(body)
            "protection" -> buildProtection(body)
            "rules" -> buildRules(body)
            "activity" -> buildActivity(body)
            "premium" -> buildPremium(body)
            "updates" -> buildUpdates(body)
            "settings-general" -> buildSettingsGeneral(body)
            "license-activation" -> buildLicenseActivation(body)
            "admin" -> buildAdmin(body)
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
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.CENTER_HORIZONTAL
            )
        )
        if (focusLicenseActivationOnBuild && tab == "license-activation") {
            scroll.post {
                licenseKeyInput?.let { input ->
                    val bounds = android.graphics.Rect()
                    input.getDrawingRect(bounds)
                    scroll.offsetDescendantRectToMyCoords(input, bounds)
                    scroll.smoothScrollTo(0, (bounds.top - dp(28)).coerceAtLeast(0))
                    input.requestFocus()
                    input.post {
                        val keyboard = getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
                        keyboard.showSoftInput(input, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
                    }
                }
                focusLicenseActivationOnBuild = false
            }
        }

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
            workspace.addView(bottomNav(tab, asRail = true), LinearLayout.LayoutParams(dp(88), -1))
            workspace.addView(scroll, LinearLayout.LayoutParams(0, -1, 1f))
            root.addView(workspace, LinearLayout.LayoutParams(-1, 0, 1f))
        } else {
            root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
            root.addView(bottomNav(tab))
        }
        setContentView(root)
        root.requestApplyInsets()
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
            // The header is rebuilt on every tab change. Decode and recolor the
            // company wordmark only once per Activity instead of doing a full
            // bitmap pixel pass on every Settings/navigation tap.
            val cachedLogo = companyLogoBitmap ?: run {
                val encoded = assets.open("eugene_consulting_logo.b64").bufferedReader().use { it.readText() }
                val bytes = Base64.decode(encoded, Base64.DEFAULT)
                val source = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                // Recolor only the Korean wordmark. Keep the symbol and English subtitle untouched.
                val adjusted = source.copy(android.graphics.Bitmap.Config.ARGB_8888, true)
                for (y in 0 until adjusted.height.coerceAtMost(90)) {
                    for (x in 125 until adjusted.width) {
                        val pixel = adjusted.getPixel(x, y)
                        val alpha = android.graphics.Color.alpha(pixel)
                        val red = android.graphics.Color.red(pixel)
                        val green = android.graphics.Color.green(pixel)
                        val blue = android.graphics.Color.blue(pixel)
                        if (alpha > 0 && red < 90 && green < 90 && blue < 180) {
                            adjusted.setPixel(x, y, android.graphics.Color.argb(alpha, 255, 255, 255))
                        }
                    }
                }
                adjusted
            }.also { companyLogoBitmap = it }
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
        // Exit is provided in Settings; keep the brand header uncluttered.
        return wrap
    }

    private fun buildHome(body: LinearLayout) {
        val homeBg = Color.rgb(29, 29, 29)
        val homePanel = Color.rgb(57, 57, 57)
        val homeGreen = Color.rgb(105, 179, 132)
        val homeOrange = Color.rgb(244, 116, 74)
        val wideDashboard = ResponsiveLayoutPolicy.usesTwoColumnDashboard(resources.configuration.screenWidthDp)

        body.addView(text("보호 대시보드", 24f, white, true))
        body.addView(text("기기의 DNS 연결과 차단 활동을 한눈에 확인합니다.", 12f, muted, false).withTop(4))

        val hero = card(homeBg, 22).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(20))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.rgb(22, 38, 56), Color.rgb(34, 48, 64))
            ).apply {
                cornerRadius = dp(22).toFloat()
                setStroke(dp(1), Color.rgb(65, 91, 116))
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
            text = "보호 시작"
            isAllCaps = false
            textSize = 16f
            setTextColor(Color.WHITE)
            background = shape(homeOrange, 28)
            minHeight = dp(58)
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
            addView(text("앱 자체 DoH/DoT 요청은 가로채 차단하지 않습니다. 다만 아래 설정에서 Guardian의 DNS 업스트림 전송을 DoH/DoT로 암호화할 수 있습니다.", 11f, muted, false).withTop(6))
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
                "질의 ${formatCount(prefs.getLong(GuardianVpnService.KEY_DNS_QUERIES, 0L))} · 차단 ${formatCount(prefs.getLong(GuardianVpnService.KEY_DNS_BLOCKED, 0L))} · 전달 ${formatCount(prefs.getLong(GuardianVpnService.KEY_DNS_FORWARDED, 0L))} · 실패 ${formatCount(prefs.getLong(GuardianVpnService.KEY_DNS_FAILED, 0L))} · 무시 ${formatCount(prefs.getLong(GuardianVpnService.KEY_DNS_IGNORED, 0L))}",
                12f, accent, true
            ).withTop(10) as TextView
            addView(statsText!!)
        }
        body.addView(summary.withTop(18))

        val totalBlocked = prefs.getLong(GuardianVpnService.KEY_DNS_BLOCKED, 0L).coerceAtLeast(0L)
        val categoryCounts = longArrayOf(
            prefs.getLong(GuardianVpnService.KEY_DNS_AD_BLOCKED, 0L),
            prefs.getLong(GuardianVpnService.KEY_DNS_TRACKER_BLOCKED, 0L),
            prefs.getLong(GuardianVpnService.KEY_DNS_ANALYTICS_BLOCKED, 0L),
            prefs.getLong(GuardianVpnService.KEY_DNS_TELEMETRY_BLOCKED, 0L),
            prefs.getLong(GuardianVpnService.KEY_DNS_FINGERPRINTING_BLOCKED, 0L),
            prefs.getLong(GuardianVpnService.KEY_DNS_SOCIAL_BLOCKED, 0L)
        ).map { it.coerceAtLeast(0L) }.toLongArray()
        // Previous versions kept only aggregate totals for unclassified domains.
        // Preserve those historical counts here; do not fabricate retroactive labels.
        val unclassifiedCount = (totalBlocked - categoryCounts.sum()).coerceAtLeast(0L)
        val displayCounts = categoryCounts + unclassifiedCount
        val categoryLabels = listOf("광고", "추적", "분석", "텔레메트리", "핑거프린팅", "소셜", "미분류·기존 기록")
        val categoryColors = intArrayOf(
            Color.rgb(255, 166, 94), Color.rgb(116, 167, 255), Color.rgb(113, 205, 170),
            Color.rgb(184, 150, 255), Color.rgb(238, 146, 190), Color.rgb(106, 190, 210), muted
        )
        val chartCard = card(panel, 16).apply {
            setPadding(dp(15), dp(15), dp(15), dp(15))
            addView(text("전체 DNS 차단 활동", 14f, white, true))
            addView(text("전체 차단 ${String.format(Locale.getDefault(), "%,d", totalBlocked)}건 · 광고·추적 외 유형도 세분화", 11f, muted, false).withTop(5))
            activityChart = ActivityStatsChart()
            addView(activityChart, LinearLayout.LayoutParams(-1, dp(320)).apply { topMargin = dp(12) })
            activityChart?.update(displayCounts + prefs.getLong(GuardianVpnService.KEY_DNS_FORWARDED, 0L).coerceAtLeast(0L))
            val categoryGrid = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL }
            categoryLabels.indices.toList().chunked(3).forEachIndexed { rowIndex, indexes ->
                val categoryRow = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL }
                indexes.forEachIndexed { columnIndex, categoryIndex ->
                    if (columnIndex > 0) categoryRow.addView(space(6), LinearLayout.LayoutParams(dp(6), 1))
                    val value = text(String.format(Locale.getDefault(), "%,d", displayCounts[categoryIndex]), 15f, categoryColors[categoryIndex], true)
                    dnsCategoryValueViews.add(value)
                    categoryRow.addView(
                        metricCard(categoryLabels[categoryIndex], value, categoryColors[categoryIndex]),
                        LinearLayout.LayoutParams(0, dp(72), 1f)
                    )
                }
                while (categoryRow.childCount < 5) {
                    categoryRow.addView(space(6), LinearLayout.LayoutParams(0, 1, 1f))
                }
                categoryGrid.addView(categoryRow, LinearLayout.LayoutParams(-1, dp(72)).apply {
                    if (rowIndex > 0) topMargin = dp(6)
                })
            }
            addView(categoryGrid.withTop(10))
            addView(text("예상 절약 데이터", 11f, muted, false).withTop(14))
            savedDataValue = text(estimatedSavedDataLabel(totalBlocked), 18f, accent, true).withTop(4) as TextView
            addView(savedDataValue!!)
            addView(text("유형은 도메인 이름 기반의 추정 분류이며 차단 여부 자체에는 영향을 주지 않습니다. 미분류·기존 기록에는 과거 앱 버전에서 유형을 저장하지 않은 누적 건수와 판단 근거가 부족한 도메인이 포함됩니다. 절약 데이터는 차단 1건당 24KB를 가정한 추정치입니다.", 10f, muted, false).withTop(8))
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
                    .setMessage("DNS 질의·차단 통계, 최근 30일 일별 집계와 최근 요청 기록이 이 기기에서 삭제됩니다. 이 작업은 되돌릴 수 없습니다.")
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
                            .putLong(GuardianVpnService.KEY_DNS_ANALYTICS_BLOCKED, 0L)
                            .putLong(GuardianVpnService.KEY_DNS_TELEMETRY_BLOCKED, 0L)
                            .putLong(GuardianVpnService.KEY_DNS_FINGERPRINTING_BLOCKED, 0L)
                            .putLong(GuardianVpnService.KEY_DNS_SOCIAL_BLOCKED, 0L)
                            .putLong(GuardianVpnService.KEY_DNS_OTHER_BLOCKED, 0L)
                            .putString(GuardianVpnService.KEY_DNS_RECENT, "")
                            .putString(GuardianVpnService.KEY_DNS_DAILY_STATS, "")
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
            prefs.getString(GuardianVpnService.KEY_DNS_RECENT, null)
                ?: "아직 DNS 요청 기록이 없습니다. 보호를 시작한 뒤 앱이나 웹사이트를 이용해 주세요.",
            12f, muted, false
        ).withTop(10) as TextView
        body.addView(card(panel, 16).apply {
            setPadding(dp(15), dp(15), dp(15), dp(15))
            addView(recentText!!)
        }.withTop(10))
        body.addView(text("최근 차단 도메인 빈도 · 최근 DNS 기록 기준", 13f, white, true).withTop(16))
        blockedDomainSummaryText = text(
            DnsActivitySummary.recentBlockedDomains(prefs.getString(GuardianVpnService.KEY_DNS_RECENT, null)),
            11f, muted, false
        ).withTop(7) as TextView
        body.addView(card(panel, 14).apply {
            setPadding(dp(14), dp(12), dp(14), dp(12))
            addView(blockedDomainSummaryText!!)
        }.withTop(8))
        diagnosticText = text(
            "마지막 패킷 진단: ${prefs.getString(GuardianVpnService.KEY_DNS_DIAGNOSTIC, "아직 기록 없음")}",
            11f, muted, false
        ).withTop(12) as TextView
        body.addView(diagnosticText!!)
        body.addView(Button(this).apply {
            text = "개인정보 제외 진단 정보 복사"
            isAllCaps = false
            setTextColor(Color.WHITE)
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
            val androidAdsEnabled = prefs.getBoolean(FilterListManager.KEY_ANDROID_ADS_ENABLED, true)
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
                licenseApiConfigured = LicenseApiClient.isConfigured(this),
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
        body.addView(text("VPN 연결 상태와 실제 DNS 보호 범위, 진단 정보를 확인합니다.", 13f, muted, false).withTop(5))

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

        body.addView(text("필터 정책 관리", 18f, white, true).withTop(24))
        body.addView(text(
            "필터 프로필과 차단 규칙은 설정 → 필터링에서 관리합니다.",
            12f, muted, false
        ).withTop(5))
        body.addView(Button(this).apply {
            text = "필터링 설정 열기"
            isAllCaps = false
            setTextColor(white)
            background = shape(panel2, 12)
            setOnClickListener { navigateToTab("rules") }
        }, LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(10) })

        body.addView(text("현재 보호 범위", 18f, white, true).withTop(24))
        body.addView(infoRow("DNS 프로토콜", "시스템 가상 DNS의 IPv4 / IPv6 요청", "UDP/53 · TCP/53", accent))
        body.addView(infoRow("앱 자체 암호화 DNS", "앱 내부 DoH / DoT 요청 가로채기", "미지원", red))
        body.addView(text("참고: Guardian이 필터링한 DNS 질의를 업스트림 서버로 전달할 때 사용하는 DoH / DoT 전송은 설정에서 지원합니다. 앱이 자체적으로 직접 연결하는 암호화 DNS를 가로채는 기능과는 다릅니다.", 11f, muted, false).withTop(6))
        body.addView(text(
            "DNS 이외의 네트워크 트래픽은 중계하지 않습니다. IPv6 확장 헤더와 IP 조각화, HTTPS 내부 광고 요소, 앱에 직접 내장된 광고 콘텐츠는 필터링하지 못할 수 있습니다.",
            11f, muted, false
        ).withTop(8))
    }

    private fun protectionSwitchCard(
        title: String,
        description: String,
        checked: Boolean,
        onToggleCreated: ((Switch) -> Unit)? = null,
        onChanged: (Boolean) -> Unit
    ): View {
        val card = card(panel, 14).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        row.addView(text(title, 13f, white, true), LinearLayout.LayoutParams(0, -2, 1f))
        val toggle = Switch(this).apply {
            isChecked = checked
            val toggleStates = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
            thumbTintList = ColorStateList(toggleStates, intArrayOf(accent, muted))
            trackTintList = ColorStateList(toggleStates, intArrayOf(Color.rgb(38, 112, 92), Color.rgb(78, 91, 112)))
            contentDescription = title
            setOnCheckedChangeListener { _, enabled -> onChanged(enabled) }
        }
        onToggleCreated?.invoke(toggle)
        row.addView(toggle, LinearLayout.LayoutParams(dp(58), dp(42)))
        card.addView(row)
        card.addView(text(description, 10f, muted, false).withTop(4))
        return card
    }

    /** Keep visible filter controls aligned when a background worker disables an unavailable optional source. */
    private fun syncFilterOptionControls() {
        val prefs = getSharedPreferences(GuardianVpnService.PREFS, MODE_PRIVATE)
        syncingFilterOptions = true
        try {
            val securityEnabled = prefs.getBoolean(FilterListManager.KEY_SECURITY_ENABLED, false)
            val androidAdsEnabled = prefs.getBoolean(FilterListManager.KEY_ANDROID_ADS_ENABLED, true)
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
        body.addView(text("사용자 규칙", 16f, white, true).withTop(22))
        body.addView(text("차단 도메인", 14f, white, true).withTop(12))
        body.addView(text("도메인 하나를 한 줄에 입력하세요. 하위 도메인도 함께 차단됩니다.", 12f, muted, false).withTop(5))
        blockRulesInput = domainEditor("ads.example.com\ntracker.example.net")
        body.addView(blockRulesInput, editorHeight().apply { topMargin = dp(10) })
        body.addView(text("허용 도메인", 16f, white, true).withTop(20))
        body.addView(text("차단 목록보다 허용 규칙이 우선 적용됩니다.", 12f, muted, false).withTop(5))
        allowRulesInput = domainEditor("trusted.example.com")
        body.addView(allowRulesInput, editorHeight().apply { topMargin = dp(10) })
        body.addView(Button(this).apply {
            text = "규칙 저장 및 적용"
            isAllCaps = false
            setTextColor(bg)
            background = shape(accent, 14)
            setOnClickListener { saveUserRules() }
        }, LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = dp(16) })
        val feedback = text("규칙은 기기 내부에 안전하게 저장됩니다.", 12f, muted, false).withTop(10) as TextView
        rulesFeedback = feedback
        body.addView(feedback)
        loadUserRulesIntoEditors()
    }

    private fun buildUpdates(body: LinearLayout) {
        body.addView(text("프로그램 업데이트", 25f, white, true))
        body.addView(text("Guardian 앱 자체 업데이트입니다. 광고·보안 필터 목록 갱신과 별개입니다.", 13f, muted, false).withTop(5))
        val versionName = try {
            packageManager.getPackageInfo(packageName, 0).versionName ?: "확인 불가"
        } catch (_: Exception) { "확인 불가" }
        body.addView(infoRow("설치 버전", "Guardian AdBlock", versionName, accent).withTop(14))

        val developmentBuild = BuildConfig.DEBUG
        val stableUpdaterEnabled = BuildConfig.GUARDIAN_STABLE_UPDATER_ENABLED
        val adminUnlocked = GuardianUpdateAdminCredential.load(this) != null
        // The platform's default Spinner text can inherit a dark theme color
        // on Guardian's dark settings surface. Render both selected and
        // dropdown channel labels explicitly in high-contrast white.
        fun channelAdapter(channels: List<String>) =
            object : ArrayAdapter<String>(this@MainActivity, android.R.layout.simple_spinner_item, channels) {
                init {
                    setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
                }

                override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
                    (super.getView(position, convertView, parent) as TextView).apply {
                        setTextColor(Color.WHITE)
                        textSize = 14f
                        // Reserve space for the explicit white dropdown chevron.
                        setPadding(dp(14), 0, dp(40), 0)
                    }

                override fun getDropDownView(position: Int, convertView: View?, parent: ViewGroup): View =
                    (super.getDropDownView(position, convertView, parent) as TextView).apply {
                        setTextColor(Color.WHITE)
                        textSize = 14f
                        setPadding(dp(14), dp(10), dp(14), dp(10))
                        setBackgroundColor(panel2)
                    }
            }
        body.addView(text(
            if (adminUnlocked) "안정 및 공개 개발 채널은 모든 사용자에게 제공됩니다. Beta와 비공개 Dev는 공통 관리자 토큰으로 인증한 이 기기에서만 표시됩니다."
            else "안정 채널은 모든 사용자에게 제공됩니다. 개발 빌드에서는 공개 Dev도 사용할 수 있으며, 관리자 인증 후 Beta와 비공개 Dev가 추가됩니다.",
            12f, accent, false
        ).withTop(9))

        val channelNames = mutableListOf("안정 (Stable)")
        if (developmentBuild) channelNames += "개발 (공개 Dev)"
        if (adminUnlocked) channelNames += listOf("베타 (Beta)", "개발 (비공개 Dev)")
        val channelSpinner = Spinner(this).apply {
            adapter = channelAdapter(channelNames)
            isEnabled = true
            contentDescription = "Guardian 업데이트 채널 선택"
            // Draw the dropdown chevron explicitly: tinting the platform Spinner
            // background does not reliably recolor its native indicator across OEMs.
            val arrowPath = Path().apply {
                moveTo(0f, 0f)
                lineTo(16f, 0f)
                lineTo(8f, 8f)
                close()
            }
            val whiteArrow = ShapeDrawable(PathShape(arrowPath, 16f, 8f)).apply {
                paint.color = Color.WHITE
                paint.style = Paint.Style.FILL
            }
            background = LayerDrawable(arrayOf(shape(panel2, 12), whiteArrow)).apply {
                setLayerGravity(1, Gravity.END or Gravity.CENTER_VERTICAL)
                setLayerSize(1, dp(16), dp(8))
                setLayerInsetEnd(1, dp(14))
            }
        }
        body.addView(text("업데이트 채널", 13f, white, true).withTop(14))
        body.addView(channelSpinner, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(5) })
        channelSpinner.setSelection(
            GuardianUpdateChannelPolicy.defaultIndex(channelNames, developmentBuild)
        )

        // Keep the status line below the channel selector readable on the dark settings surface.
        val feedback = text("업데이트 확인 전", 12f, Color.WHITE, false).withTop(12) as TextView
        body.addView(feedback)
        var downloaded: File? = null
        val installButton = Button(this).apply {
            text = "업데이트 설치"
            isAllCaps = false
            isEnabled = false
            setTextColor(muted)
            background = shape(panel2, 12)
            alpha = 0.78f
            contentDescription = "검증된 업데이트 파일이 준비되면 활성화되는 업데이트 설치"
        }
        setUpdateInstallButtonReady(installButton, false)

        val checkButton = Button(this).apply {
            text = "업데이트 확인"
            isAllCaps = false
            isEnabled = developmentBuild || stableUpdaterEnabled || adminUnlocked
            setTextColor(bg)
            background = shape(accent, 12)
        }
        val adminButton = Button(this).apply {
            text = if (adminUnlocked) "공통 관리자 인증 해제" else "공통 관리자 인증"
            isAllCaps = false
            setTextColor(white)
            background = shape(panel2, 12)
            setOnClickListener {
                if (GuardianUpdateAdminCredential.load(this@MainActivity) != null) {
                    GuardianUpdateAdminCredential.clear(this@MainActivity)
                    channelSpinner.adapter = channelAdapter(
                        listOf("안정 (Stable)") +
                            (if (developmentBuild) listOf("개발 (공개 Dev)") else emptyList())
                    )
                    text = "공통 관리자 인증"
                    checkButton.isEnabled = developmentBuild || stableUpdaterEnabled
                    feedback.text = "공통 관리자 인증이 해제되었습니다. 라이선스 관리자와 Beta/Dev 업데이트 인증도 함께 해제되었습니다."
                } else {
                    val tokenInput = EditText(this@MainActivity).apply {
                        hint = "공통 관리자 API 토큰"
                        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                        maxLines = 1
                    }
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("공통 관리자 인증")
                        .setMessage(
                            "라이선스 관리자와 비공개 Beta/Dev 업데이트 채널이 같은 GUARDIAN_ADMIN_TOKEN을 사용합니다. 서버 운영자가 안전한 경로로 전달한 공통 관리자 API 토큰을 입력하세요. " +
                                "한 번 인증하면 Android Keystore로 암호화해 이 기기에 저장되고 두 기능에서 함께 사용됩니다. 토큰을 채팅이나 공개 메시지로 보내지 마세요."
                        )
                        .setView(tokenInput)
                        .setNegativeButton("취소", null)
                        .setPositiveButton("인증") { _, _ ->
                            val token = tokenInput.text?.toString().orEmpty().trim()
                            if (token.isBlank()) {
                                feedback.text = "관리자 인증 토큰을 입력하세요."
                            } else {
                                isEnabled = false
                                feedback.text = "관리자 인증 확인 중…"
                                thread(name = "guardian-update-admin-auth") {
                                    try {
                                        GuardianPrivateUpdateManager.authorize(this@MainActivity, token)
                                        runOnUiThread {
                                            channelSpinner.adapter = channelAdapter(
                                                listOf("안정 (Stable)") +
                                                    (if (developmentBuild) listOf("개발 (공개 Dev)") else emptyList()) +
                                                    listOf("베타 (Beta)", "개발 (비공개 Dev)")
                                            )
                                            text = "관리자 채널 인증 해제"
                                            checkButton.isEnabled = true
                                            feedback.text = "공통 관리자 인증 완료 · 라이선스 관리와 비공개 Beta/Dev 업데이트를 모두 사용할 수 있습니다."
                                            isEnabled = true
                                        }
                                    } catch (error: Exception) {
                                        GuardianUpdateAdminCredential.clear(this@MainActivity)
                                        runOnUiThread {
                                            feedback.text = "관리자 인증 실패: " + SafeFailureSummary.describe(error)
                                            isEnabled = true
                                        }
                                    }
                                }
                            }
                        }
                        .show()
                }
            }
        }
        body.addView(adminButton, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(8) })

        checkButton.setOnClickListener {
            val selectedChannel = channelSpinner.selectedItem?.toString().orEmpty()
            val channel = when (selectedChannel) {
                "개발 (공개 Dev)" -> "public_dev"
                "베타 (Beta)" -> "beta"
                "개발 (비공개 Dev)" -> "private_dev"
                else -> "stable"
            }
            val adminCredentialAvailable = GuardianUpdateAdminCredential.load(this@MainActivity) != null
            if ((channel == "beta" || channel == "private_dev") && !adminCredentialAvailable) {
                feedback.text = "Beta 및 비공개 Dev 채널은 관리자 인증이 필요합니다. 공개 Dev 채널은 인증 없이 사용할 수 있습니다."
                return@setOnClickListener
            }
            val channelLabel = when (channel) {
                "public_dev" -> "공개 Dev"
                "private_dev" -> "비공개 Dev"
                "beta" -> "Beta"
                else -> "정식"
            }
            checkButton.isEnabled = false
            setUpdateInstallButtonReady(installButton, false)
            downloaded = null
            feedback.text = "$channelLabel 업데이트 확인 중…"
            thread(name = "guardian-app-update-menu") {
                var updateStage = "업데이트 확인 준비"
                try {
                    if (channel == "stable") {
                        updateStage = "정식 릴리스 확인"
                        val update = GuardianStableUpdateManager.checkForUpdate()
                        if (update == null) {
                            runOnUiThread {
                                feedback.text = "현재 설치된 정식 버전이 최신입니다."
                                checkButton.isEnabled = true
                            }
                        } else {
                            runOnUiThread {
                                feedback.text = "새 정식 버전 ${update.versionName} 발견 · APK 다운로드 및 검증 중…"
                            }
                            val apk = GuardianStableUpdateManager.download(this@MainActivity, update)
                            runOnUiThread {
                                downloaded = apk
                                feedback.text = "${update.versionName} 다운로드 완료 · SHA-256, 패키지 및 운영 서명 인증서 검증 통과."
                                setUpdateInstallButtonReady(installButton, true)
                                checkButton.isEnabled = false
                            }
                        }
                    } else if (channel == "public_dev") {
                        updateStage = "공개 Dev 릴리스 확인"
                        val update = DevUpdateManager.checkForUpdate { stage ->
                            updateStage = stage
                            runOnUiThread { feedback.text = stage }
                        }
                        if (update == null) {
                            runOnUiThread {
                                feedback.text = "공개 Dev 채널에 현재 설치 버전보다 새로운 업데이트가 없습니다."
                                checkButton.isEnabled = true
                            }
                        } else {
                            updateStage = "공개 Dev APK 다운로드 및 검증"
                            runOnUiThread {
                                feedback.text = "새 공개 Dev 버전 ${update.versionName} 발견 · APK 다운로드 및 검증 중…"
                            }
                            val apk = DevUpdateManager.download(this@MainActivity, update)
                            runOnUiThread {
                                downloaded = apk
                                feedback.text = "${update.versionName} 다운로드 완료 · SHA-256, 패키지 및 운영 서명 인증서 검증 통과."
                                setUpdateInstallButtonReady(installButton, true)
                                checkButton.isEnabled = false
                            }
                        }
                    } else {
                        val privateChannel = if (channel == "private_dev") "dev" else channel
                        val update = GuardianPrivateUpdateManager.checkForUpdate(this@MainActivity, privateChannel) { stage ->
                            updateStage = stage
                            runOnUiThread { feedback.text = stage }
                        }
                        if (update == null) {
                            runOnUiThread {
                                feedback.text = "${privateChannel.uppercase()} 채널에 현재 설치 버전보다 새로운 업데이트가 없습니다."
                                checkButton.isEnabled = true
                            }
                        } else {
                            updateStage = "비공개 APK 다운로드 및 검증"
                            runOnUiThread {
                                feedback.text = "새 ${privateChannel.uppercase()} 버전 ${update.versionName} 발견 · 비공개 APK 검증 중…"
                            }
                            val apk = GuardianPrivateUpdateManager.download(this@MainActivity, update) { stage ->
                                runOnUiThread { feedback.text = stage }
                            }
                            runOnUiThread {
                                downloaded = apk
                                feedback.text = "${update.versionName} 다운로드 완료 · SHA-256, 패키지, 버전 및 서명 인증서 검증 통과."
                                setUpdateInstallButtonReady(installButton, true)
                                checkButton.isEnabled = false
                            }
                        }
                    }
                } catch (error: GuardianNoStableReleaseAvailableException) {
                    runOnUiThread {
                        downloaded = null
                        setUpdateInstallButtonReady(installButton, false)
                        feedback.text = error.message ?: "정식 업데이트가 아직 게시되지 않았습니다."
                        checkButton.isEnabled = true
                    }
                } catch (error: GuardianStableUpdateHttpException) {
                    android.util.Log.w(
                        "GuardianUpdater",
                        "Stable update endpoint returned HTTP ${error.statusCode}."
                    )
                    runOnUiThread {
                        downloaded = null
                        setUpdateInstallButtonReady(installButton, false)
                        feedback.text = "정식 업데이트 서버 응답 오류 (HTTP ${error.statusCode}). 잠시 후 다시 시도하세요."
                        checkButton.isEnabled = true
                    }
                } catch (error: Exception) {
                    android.util.Log.e(
                        "GuardianUpdater",
                        "Update flow failed at stage='$updateStage'; code=${SafeFailureSummary.codeFor(error)}; causes=${SafeFailureSummary.diagnosticTypeChain(error)}"
                    )
                    runOnUiThread {
                        downloaded = null
                        setUpdateInstallButtonReady(installButton, false)
                        feedback.text = if (channel == "stable") {
                            "정식 업데이트 확인에 실패했습니다. 네트워크 연결을 확인하고 다시 시도하세요."
                        } else {
                            "업데이트 실패 [$updateStage]: " + SafeFailureSummary.describe(error)
                        }
                        checkButton.isEnabled = true
                    }
                }
            }
        }
        body.addView(checkButton, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(14) })
        // Opening the in-app updater checks the appropriate channel immediately.
        // Development builds prefer the public Dev feed; production builds prefer Stable.
        if (checkButton.isEnabled) {
            checkButton.post {
                if (checkButton.isEnabled) checkButton.performClick()
            }
        }
        installButton.setOnClickListener {
            val apk = downloaded ?: return@setOnClickListener
            try {
                val launched = GuardianStableUpdateManager.install(this@MainActivity, apk)
                feedback.text = if (launched) {
                    "Android 시스템 설치 확인 화면을 열었습니다."
                } else {
                    "알 수 없는 앱 설치 권한을 허용한 뒤 다시 설치를 누르세요."
                }
            } catch (error: Exception) {
                feedback.text = "설치 화면을 열지 못했습니다: " + SafeFailureSummary.describe(error)
            }
        }
        body.addView(installButton, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(8) })
        body.addView(text(
            "Stable은 공식 정식 Release, Beta는 관리자 인증 기반 비공개 채널을 확인합니다. Dev는 관리자 인증이 있으면 비공개 채널을, 없으면 공개 개발 Release를 확인합니다. 모든 APK는 SHA-256·패키지 ID·버전·설치 서명 인증서를 검증한 뒤 설치 화면을 엽니다.",
            11f, muted, false
        ).withTop(14))
    }

    private fun buildPremium(body: LinearLayout) {
        val entitlement = LicenseEntitlementStore.current(this)
        val retainedLicense = LicenseEntitlementStore.currentForRefresh(this)
        val proActive = entitlement != null
        // Development builds expose the complete Premium preview independently
        // from real signed-license entitlement. Never use this flag to authorize
        // production features or alter LicenseEntitlementStore.
        val developmentPreview = BuildConfig.DEBUG
        val apiReady = LicenseApiClient.isConfigured(this)
        val settingsPrefs = getSharedPreferences(UI_STATE_PREFS, MODE_PRIVATE)
        val activationExpandedKey = "settings_pro_activation_expanded_v1"
        val activationExpanded = settingsPrefs.getBoolean(activationExpandedKey, false)
        val activationActionLabel = if (proActive || retainedLicense != null) "PRO 라이선스 관리" else "PRO 라이선스 활성화"
        val activationPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = shape(panel, 14)
            visibility = if (activationExpanded) View.VISIBLE else View.GONE
        }
        val activationButton = Button(this).apply {
            text = (if (activationExpanded) "⌃  " else "⌄  ") + if (activationExpanded) "$activationActionLabel 접기" else activationActionLabel
            isAllCaps = false
            gravity = Gravity.CENTER_VERTICAL
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(bg)
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(accent, Color.rgb(48, 174, 154))).apply {
                cornerRadius = dp(13).toFloat()
                setStroke(dp(1), Color.rgb(111, 239, 201))
            }
            contentDescription = if (activationExpanded) "$activationActionLabel 내용 접기" else "$activationActionLabel 내용 펼치기"
            setOnClickListener {
                val expanding = activationPanel.visibility != View.VISIBLE
                settingsPrefs.edit().putBoolean(activationExpandedKey, expanding).apply()
                if (expanding && activationPanel.childCount == 0) {
                    buildLicenseActivation(activationPanel, embedded = true)
                }
                animateSettingsPanel(activationPanel, expanding)
                if (expanding) {
                    window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
                    activationPanel.post {
                        licenseKeyInput?.let { input ->
                            input.requestFocus()
                            val keyboard = getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
                            keyboard.showSoftInput(input, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
                        }
                    }
                }
                text = (if (expanding) "⌃  " else "⌄  ") + if (expanding) "$activationActionLabel 접기" else activationActionLabel
                contentDescription = if (expanding) "$activationActionLabel 내용 접기" else "$activationActionLabel 내용 펼치기"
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
                // expiresAt belongs to the short-lived signed device token, not the
                // underlying license. Perpetual/annual validity is decided by the server.
                addView(text(
                    "기기 서명 토큰은 24시간 유효하며 앱이 네트워크 연결 시 12시간 주기로 갱신을 시도합니다. 실제 라이선스 만료·영구 여부는 서버에서 관리됩니다.",
                    11f, muted, false
                ).withTop(6))
            }
            addView(activationButton, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(16) })
        }.withTop(16))

        if (activationExpanded && activationPanel.childCount == 0) {
            buildLicenseActivation(activationPanel, embedded = true)
        }
        body.addView(activationPanel, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        buildGooglePlaySubscriptionCard(body, apiReady)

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

        body.addView(text("PRO 기능 미리보기", 18f, white, true).withTop(24))
        body.addView(text(
            if (developmentPreview) "개발 미리보기 모드 · 라이선스 권한을 부여하지 않으며, 실제 엔진 연결 상태를 각 항목에 표시합니다."
            else "라이선스 활성화 후 이용할 수 있는 프리미엄 기능입니다.",
            11f, muted, false
        ).withTop(5))
        body.addView(card(panel, 16).apply {
            setPadding(dp(15), dp(15), dp(15), dp(15))
            addView(text("피싱 URL 위험 신호 검사", 15f, white, true))
            addView(text(
                "URL을 기기 안에서 검사해 단축 주소, IP 호스트, 사용자 정보 삽입, 의심 포트와 혼동 유도 패턴을 안내합니다. 검사 주소를 서버로 전송하지 않으며 DNS 차단을 대체하지 않습니다.",
                11f, muted, false
            ).withTop(6))
            addView(text("오프라인 URL 휴리스틱 검사 연결 완료 · 앱 코드 분석 미지원", 10f, Color.rgb(238, 176, 82), true).withTop(9))
        }.withTop(10))
        body.addView(Button(this).apply {
            text = "URL 위험 신호 검사"
            isAllCaps = false
            setTextColor(bg)
            background = shape(accent, 12)
            setOnClickListener { showPremiumUrlRiskScan() }
        }, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(10) })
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

        val previewFeatures = listOf(
            Triple("고급 광고·추적 차단", "다중 DNS 필터 소스와 사용자 정의 규칙을 결합해 광고·추적 요청을 차단합니다.", "다중 필터 소스·사용자 규칙 연결 완료 · 서명 배포 검증 대기"),
            Triple("앱별 세밀한 보호 제어", "앱별 VPN 제외와 호환성 문제 앱의 일시중지·자동 재연결을 관리합니다.", "앱 제외·자동 재연결 구현 · 실기기 VPN 검증 대기"),
            Triple("실시간 위협·DNS 활동 분석", "DNS 요청과 차단 유형을 익명 집계해 보호 활동을 요약합니다.", "DNS 유형 집계·7일 익명 통계 구현 · 실시간 고급 탐지 미구현"),
            Triple("보안 프로필 및 자동화", "균형·강화·가벼운 보호 프로필을 선택하고 네트워크 상황에 따라 자동 전환합니다.", "수동 프로필 3종 · 선택형 네트워크 자동 전환 구현 · PRO 권한 필요"),
            Triple("피싱 링크·앱 보안 점검", "URL 위험 신호와 설치 앱의 권한·서명 메타데이터를 기기 안에서 점검합니다.", "URL 휴리스틱 + 설치 앱 권한·서명 위험 신호 구현 · APK 코드 분석/악성코드 판정 미지원"),
            Triple("프리미엄 리포트 및 통계", "누적 차단량과 최근 7일 보호 상태를 개인정보 없이 요약·내보냅니다.", "익명 DNS 리포트·7일 통계 구현 · 실기기 데이터 검증 대기")
        )
        previewFeatures.forEach { (name, description, status) ->
            body.addView(card(panel, 14).apply {
                setPadding(dp(15), dp(14), dp(15), dp(14))
                addView(text(name, 14f, white, true))
                addView(text(description, 11f, muted, false).withTop(5))
                addView(text(status, 10f, Color.rgb(238, 176, 82), true).withTop(8))
                if (name == "피싱 링크·앱 보안 점검") {
                    addView(Button(this@MainActivity).apply {
                        text = "URL 위험 신호 검사"
                        contentDescription = "URL 위험 신호 검사 열기"
                        isAllCaps = false
                        setTextColor(bg)
                        background = shape(accent, 10)
                        setOnClickListener { showPremiumUrlRiskScan() }
                    }.withTop(10))
                    addView(Button(this@MainActivity).apply {
                        text = "설치 앱 권한·서명 점검"
                        contentDescription = "설치 앱 권한 서명 점검 열기"
                        isAllCaps = false
                        setTextColor(bg)
                        background = shape(accent, 10)
                        setOnClickListener { showPremiumAppSecurityScan() }
                    }.withTop(8))
                }
            }.withTop(8))
        }

        // Manual protection presets are PRO-gated in release builds. They reuse
        // the existing filter downloader/cache and never weaken the two baseline
        // security lists when switching between profiles.
        if (proActive || developmentPreview) {
            val filterPrefs = getSharedPreferences(GuardianVpnService.PREFS, MODE_PRIVATE)
            val activeProfile = PremiumSecurityProfile.fromFilterProfileKey(
                filterPrefs.getString(FilterListManager.KEY_FILTER_PROFILE, "adguard")
            )
            body.addView(text("보안 프로필", 18f, white, true).withTop(22))
            body.addView(text(
                "보호 강도를 직접 선택하거나 네트워크 자동 전환을 켤 수 있습니다. 종량제 연결은 가벼운 보호, 비종량제 연결은 균형 보호로 바뀌며 악성코드·피싱 및 Android 앱 광고 SDK 보호는 항상 유지됩니다.",
                11f, muted, false
            ).withTop(5))
            val profileRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.TOP
                weightSum = PremiumSecurityProfile.entries.size.toFloat()
            }
            PremiumSecurityProfile.entries.forEachIndexed { index, profile ->
                val profileCard = card(panel, 13).apply {
                    setPadding(dp(9), dp(12), dp(9), dp(11))
                    addView(text(profile.title, 13f, white, true))
                    addView(text(profile.description, 10f, muted, false).withTop(6))
                    addView(text(
                        if (activeProfile == profile) "적용 중" else "선택 가능",
                        9f, if (activeProfile == profile) accent else muted, true
                    ).withTop(8))
                    addView(Button(this@MainActivity).apply {
                        text = if (activeProfile == profile) "선택됨" else "선택"
                        contentDescription = if (activeProfile == profile) {
                            "현재 보안 프로필 ${profile.title}"
                        } else {
                            "보안 프로필 ${profile.title} 선택"
                        }
                        isAllCaps = false
                        textSize = 11f
                        isEnabled = activeProfile != profile
                        setTextColor(if (isEnabled) bg else muted)
                        background = shape(if (isEnabled) accent else panel2, 10)
                        setOnClickListener {
                            val saved = filterPrefs.edit()
                                .putString(FilterListManager.KEY_FILTER_PROFILE, profile.filterProfileKey)
                                .putBoolean(FilterListManager.KEY_SECURITY_ENABLED, true)
                                .putBoolean(FilterListManager.KEY_ANDROID_ADS_ENABLED, true)
                                .commit()
                            if (!saved) {
                                Toast.makeText(this@MainActivity, "보안 프로필을 저장하지 못했습니다.", Toast.LENGTH_LONG).show()
                                return@setOnClickListener
                            }
                            val cachesReady = FilterListManager.hasCachedList(this@MainActivity) &&
                                FilterListManager.hasCachedSecurityList(this@MainActivity) &&
                                FilterListManager.hasCachedAndroidAdsList(this@MainActivity)
                            if (!cachesReady) {
                                startFilterUpdate()
                                Toast.makeText(this@MainActivity, "${profile.title}을 선택했습니다. 필요한 필터를 다운로드합니다.", Toast.LENGTH_LONG).show()
                            } else {
                                reloadProtectionRulesIfActive(filterPrefs)
                                Toast.makeText(this@MainActivity, "${profile.title}을 적용했습니다.", Toast.LENGTH_SHORT).show()
                            }
                            showTab("settings")
                        }
                    }, LinearLayout.LayoutParams(-1, dp(38)).apply { topMargin = dp(9) })
                }
                val params = LinearLayout.LayoutParams(0, -2, 1f).apply {
                    if (index > 0) leftMargin = dp(6)
                }
                profileRow.addView(profileCard, params)
            }
            body.addView(profileRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(9) })
            body.addView(card(panel, 14).apply {
                setPadding(dp(15), dp(14), dp(15), dp(14))
                val automationSwitch = Switch(this@MainActivity).apply {
                    text = "네트워크 상황별 자동 전환"
                    contentDescription = "네트워크 상황별 자동 전환"
                    textSize = 14f
                    setTextColor(white)
                    isChecked = filterPrefs.getBoolean(PremiumProfileAutomationManager.KEY_ENABLED, false)
                    setOnCheckedChangeListener { _, enabled ->
                        val saved = filterPrefs.edit()
                            .putBoolean(PremiumProfileAutomationManager.KEY_ENABLED, enabled)
                            .commit()
                        if (!saved) {
                            Toast.makeText(this@MainActivity, "자동 전환 설정을 저장하지 못했습니다.", Toast.LENGTH_LONG).show()
                            return@setOnCheckedChangeListener
                        }
                        if (GuardianVpnService.isTunnelActive()) {
                            startService(
                                Intent(this@MainActivity, GuardianVpnService::class.java)
                                    .setAction(GuardianVpnService.ACTION_RELOAD_RULES)
                            )
                        }
                        Toast.makeText(
                            this@MainActivity,
                            if (enabled) "네트워크 상황별 자동 전환을 켰습니다." else "네트워크 상황별 자동 전환을 껐습니다.",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
                addView(automationSwitch)
                addView(text(
                    "VPN 보호가 실행 중일 때 Android가 종량제로 판단한 인터넷 연결에서는 가벼운 보호, 비종량제로 판단한 연결에서는 균형 보호로 전환합니다. 켜면 네트워크가 바뀔 때 수동 프로필보다 자동 프로필이 우선합니다. 악성코드·피싱 및 Android 앱 광고 보호는 항상 유지됩니다. 기본값은 꺼짐입니다.",
                    11f, muted, false
                ).withTop(6))
            }.withTop(12))
        }

        // Local report preview is available in DEBUG builds without granting PRO entitlement.
        // Production FREE builds remain gated by the verified signed-license entitlement.
        if (proActive || developmentPreview) {
            val reportPrefs = getSharedPreferences(GuardianVpnService.PREFS, MODE_PRIVATE)
            val reportBlocked = reportPrefs.getLong(GuardianVpnService.KEY_DNS_BLOCKED, 0L).coerceAtLeast(0L)
            val reportAds = reportPrefs.getLong(GuardianVpnService.KEY_DNS_AD_BLOCKED, 0L).coerceAtLeast(0L)
            val reportTrackers = reportPrefs.getLong(GuardianVpnService.KEY_DNS_TRACKER_BLOCKED, 0L).coerceAtLeast(0L)
            val reportAnalytics = reportPrefs.getLong(GuardianVpnService.KEY_DNS_ANALYTICS_BLOCKED, 0L).coerceAtLeast(0L)
            val reportTelemetry = reportPrefs.getLong(GuardianVpnService.KEY_DNS_TELEMETRY_BLOCKED, 0L).coerceAtLeast(0L)
            val reportFingerprinting = reportPrefs.getLong(GuardianVpnService.KEY_DNS_FINGERPRINTING_BLOCKED, 0L).coerceAtLeast(0L)
            val reportSocial = reportPrefs.getLong(GuardianVpnService.KEY_DNS_SOCIAL_BLOCKED, 0L).coerceAtLeast(0L)
            val reportUnclassified = (
                reportBlocked - reportAds - reportTrackers - reportAnalytics -
                    reportTelemetry - reportFingerprinting - reportSocial
                ).coerceAtLeast(0L)
            val reportSnapshot = PremiumReportSnapshot(
                totalQueries = reportPrefs.getLong(GuardianVpnService.KEY_DNS_QUERIES, 0L),
                blockedQueries = reportBlocked,
                forwardedQueries = reportPrefs.getLong(GuardianVpnService.KEY_DNS_FORWARDED, 0L),
                failedQueries = reportPrefs.getLong(GuardianVpnService.KEY_DNS_FAILED, 0L),
                adBlocked = reportAds,
                trackerBlocked = reportTrackers,
                otherBlocked = reportUnclassified,
                protectionActive = GuardianVpnService.isTunnelActive(),
                analyticsBlocked = reportAnalytics,
                telemetryBlocked = reportTelemetry,
                fingerprintingBlocked = reportFingerprinting,
                socialBlocked = reportSocial
            )
            val reportText = PremiumReportBuilder.build(reportSnapshot, System.currentTimeMillis())
            val dailyByDate = PremiumDailyStatsStore.parse(
                reportPrefs.getString(GuardianVpnService.KEY_DNS_DAILY_STATS, null)
            ).associateBy { it.date }
            val utcToday = java.time.LocalDate.now(java.time.ZoneOffset.UTC)
            val dailyRows = (6 downTo 0).map { offset ->
                val date = utcToday.minusDays(offset.toLong())
                dailyByDate[date] ?: DailyDnsStats(date, 0L, 0L, 0L, 0L, 0L, 0L, 0L)
            }
            fun addDailyCounter(first: Long, second: Long): Long =
                if (Long.MAX_VALUE - first < second) Long.MAX_VALUE else first + second
            val lastSevenDays = dailyRows.fold(DailyDnsStats(utcToday, 0L, 0L, 0L, 0L, 0L, 0L, 0L)) { total, day ->
                total.copy(
                    totalQueries = addDailyCounter(total.totalQueries, day.totalQueries),
                    blockedQueries = addDailyCounter(total.blockedQueries, day.blockedQueries),
                    forwardedQueries = addDailyCounter(total.forwardedQueries, day.forwardedQueries),
                    failedQueries = addDailyCounter(total.failedQueries, day.failedQueries),
                    adBlocked = addDailyCounter(total.adBlocked, day.adBlocked),
                    trackerBlocked = addDailyCounter(total.trackerBlocked, day.trackerBlocked),
                    otherBlocked = addDailyCounter(total.otherBlocked, day.otherBlocked)
                )
            }
            body.addView(card(panel, 16).apply {
                setPadding(dp(15), dp(15), dp(15), dp(15))
                addView(text("프리미엄 DNS 리포트", 15f, white, true))
                if (!proActive) {
                    addView(text("개발 미리보기 · 실제 PRO 권한은 부여되지 않습니다.", 10f, Color.rgb(238, 176, 82), true).withTop(4))
                }
                addView(text(
                    "이 기기에서 수집한 누적 DNS 통계를 기반으로 생성합니다. 방문 도메인과 사용자 규칙은 포함하지 않습니다.",
                    11f, muted, false
                ).withTop(5))
                addView(text("최근 7일 DNS 추이", 13f, white, true).withTop(16))
                addView(text(
                    "전체 ${String.format(Locale.getDefault(), "%,d", lastSevenDays.totalQueries)}건 · 차단 ${String.format(Locale.getDefault(), "%,d", lastSevenDays.blockedQueries)}건 · 전달 ${String.format(Locale.getDefault(), "%,d", lastSevenDays.forwardedQueries)}건 · 실패 ${String.format(Locale.getDefault(), "%,d", lastSevenDays.failedQueries)}건",
                    10f, muted, false
                ).withTop(5))
                dailyRows.forEach { day ->
                    val ratio = if (day.totalQueries > 0L) {
                        ((day.blockedQueries.toDouble() / day.totalQueries.toDouble()) * 100.0).toInt().coerceIn(0, 100)
                    } else 0
                    val dailyRow = LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.VERTICAL
                        addView(text(
                            "${day.date.monthValue.toString().padStart(2, '0')}/${day.date.dayOfMonth.toString().padStart(2, '0')}  ·  전체 ${String.format(Locale.getDefault(), "%,d", day.totalQueries)}건  ·  차단 ${String.format(Locale.getDefault(), "%,d", day.blockedQueries)}건 (${ratio}%)",
                            10f, white, false
                        ))
                        addView(ProgressBar(this@MainActivity, null, android.R.attr.progressBarStyleHorizontal).apply {
                            max = 100
                            progress = ratio
                            minimumHeight = dp(7)
                            progressTintList = ColorStateList.valueOf(accent)
                            progressBackgroundTintList = ColorStateList.valueOf(panel2)
                        }, LinearLayout.LayoutParams(-1, dp(7)).apply { topMargin = dp(4) })
                    }
                    addView(dailyRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(9) })
                }
                addView(text(
                    "최근 30일 날짜별 카운터만 이 기기에 저장합니다. 도메인·앱 ID·IP·URL은 일별 통계에 저장하지 않습니다.",
                    10f, muted, false
                ).withTop(10))
                addView(Button(this@MainActivity).apply {
                    text = "리포트 복사"
                    isAllCaps = false
                    setTextColor(bg)
                    background = shape(accent, 12)
                    setOnClickListener {
                        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Guardian Premium DNS Report", reportText))
                        Toast.makeText(this@MainActivity, "개인정보를 제외한 DNS 리포트를 복사했습니다.", Toast.LENGTH_SHORT).show()
                    }
                }, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(12) })
                addView(Button(this@MainActivity).apply {
                    text = "리포트 공유"
                    isAllCaps = false
                    setTextColor(white)
                    background = shape(panel2, 12)
                    setOnClickListener {
                        val shareIntent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_SUBJECT, "Guardian Premium DNS 보호 리포트")
                            putExtra(Intent.EXTRA_TEXT, reportText)
                        }
                        startActivity(Intent.createChooser(shareIntent, "DNS 리포트 공유"))
                    }
                }, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(8) })
            }.withTop(14))
        }

        body.addView(text(
            "개발 미리보기는 UI와 기능 구성을 검토하기 위한 모드입니다. 실제 보안 동작은 각 기능의 엔진 구현과 테스트가 끝난 뒤에만 활성 상태로 표시합니다. 정식 배포 빌드에서는 서버 서명 라이선스로 이용 권한을 판정합니다.",
            10f, muted, false
        ).withTop(14))
    }


    private fun showPremiumAppSecurityScan() {
        // Installed-app inspection is PRO-gated in release builds; DEBUG is a non-entitling preview.
        if (LicenseEntitlementStore.current(this) == null && !BuildConfig.DEBUG) {
            Toast.makeText(this, "설치 앱 보안 점검은 PRO 라이선스 활성화 후 이용할 수 있습니다.", Toast.LENGTH_LONG).show()
            showTab("license-activation")
            return
        }
        val progress = AlertDialog.Builder(this)
            .setTitle("설치 앱 보안 점검")
            .setMessage("설치된 사용자 앱의 권한과 서명 메타데이터를 기기 안에서 확인하고 있습니다.")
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

    private fun showPremiumUrlRiskScan() {
        // PRO URL analysis must never be available in a production FREE build.
        // DEBUG preview is intentionally retained for development and does not grant entitlement.
        if (LicenseEntitlementStore.current(this) == null && !BuildConfig.DEBUG) {
            Toast.makeText(this, "URL 위험 신호 검사는 PRO 라이선스 활성화 후 이용할 수 있습니다.", Toast.LENGTH_LONG).show()
            showTab("license-activation")
            return
        }
        val input = EditText(this).apply {
            hint = "https://example.com"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine(true)
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(4))
            addView(input, LinearLayout.LayoutParams(-1, dp(52)))
            addView(text(
                "기기 내 규칙 기반 1차 점검입니다. 입력한 주소는 외부 서버로 전송하지 않습니다. 실시간 평판 조회, 악성코드 판정 또는 자동 차단 기능은 아닙니다.",
                11f, muted, false
            ).withTop(8))
        }
        AlertDialog.Builder(this)
            .setTitle("URL 위험 신호 검사")
            .setView(container)
            .setNegativeButton("취소", null)
            .setPositiveButton("검사") { _, _ ->
                val result = PremiumUrlRiskScanner.scan(input.text?.toString().orEmpty())
                val level = when (result.level) {
                    UrlRiskLevel.LOW -> "낮음"
                    UrlRiskLevel.REVIEW -> "주의"
                    UrlRiskLevel.HIGH -> "높음"
                }
                val details = buildString {
                    appendLine("위험 신호 수준: $level")
                    result.host?.let { appendLine("호스트: $it") }
                    if (result.indicators.isEmpty()) appendLine("탐지된 휴리스틱 위험 신호가 없습니다.")
                    else result.indicators.forEach { appendLine("• $it") }
                    appendLine()
                    append("이 결과는 휴리스틱 참고 정보이며 안전을 보증하지 않습니다.")
                }
                AlertDialog.Builder(this)
                    .setTitle("URL 검사 결과")
                    .setMessage(details)
                    .setNeutralButton("결과 복사") { _, _ ->
                        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Guardian URL Scan", details))
                        Toast.makeText(this, "검사 결과를 복사했습니다.", Toast.LENGTH_SHORT).show()
                    }
                    .setNegativeButton("공유") { _, _ ->
                        val shareIntent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_SUBJECT, "Guardian URL 위험 신호 검사")
                            putExtra(Intent.EXTRA_TEXT, details)
                        }
                        startActivity(Intent.createChooser(shareIntent, "검사 결과 공유"))
                    }
                    .setPositiveButton("확인", null)
                    .show()
            }
            .show()
    }


    private fun configuredPlayProductIds(): List<String> =
        parseGuardianPlayProductIds(BuildConfig.PLAY_SUBSCRIPTION_PRODUCT_IDS)

    private fun getGooglePlayBillingManager(): GooglePlayBillingManager? {
        val productIds = try {
            configuredPlayProductIds()
        } catch (error: IllegalArgumentException) {
            Toast.makeText(this, error.message ?: "Google Play 상품 설정을 확인하세요.", Toast.LENGTH_LONG).show()
            return null
        }
        if (productIds.isEmpty()) return null
        googlePlayBillingManager?.let { return it }
        return GooglePlayBillingManager(this, productIds) { outcome ->
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                Toast.makeText(this, outcome.message, Toast.LENGTH_LONG).show()
                if (outcome.success) showTab("settings")
            }
        }.also { googlePlayBillingManager = it }
    }

    private fun buildGooglePlaySubscriptionCard(body: LinearLayout, apiReady: Boolean) {
        val productIds = runCatching { configuredPlayProductIds() }.getOrElse { emptyList() }
        body.addView(card(panel, 16).apply {
            setPadding(dp(16), dp(16), dp(16), dp(16))
            addView(text("Google Play PRO 구독", 16f, white, true))
            addView(text(
                "Google Play 결제 후 Guardian 서버가 구매를 직접 확인하고 이 기기에 서명된 PRO 권한을 발급합니다.",
                11f, muted, false
            ).withTop(5))
            when {
                !apiReady -> addView(text(
                    "운영 라이선스 API 주소와 검증 공개키를 설정한 뒤 구독을 사용할 수 있습니다.",
                    11f, Color.rgb(238, 176, 82), true
                ).withTop(10))
                productIds.isEmpty() -> addView(text(
                    "Google Play 구독 상품 ID가 아직 빌드 설정에 등록되지 않았습니다. 상품 ID를 등록하면 구매 및 복원 기능이 활성화됩니다.",
                    11f, Color.rgb(238, 176, 82), true
                ).withTop(10))
                else -> {
                    val productsContainer = LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.VERTICAL
                    }
                    val productStatus = text("Google Play 상품 정보를 확인하고 있습니다.", 11f, muted, false).withTop(10) as TextView
                    addView(productStatus)
                    addView(productsContainer, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
                    addView(Button(this@MainActivity).apply {
                        text = "구매 복원"
                        isAllCaps = false
                        setTextColor(white)
                        background = shape(panel2, 12)
                        setOnClickListener { getGooglePlayBillingManager()?.restorePurchases() }
                    }, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(10) })
                    val manager = getGooglePlayBillingManager()
                    if (manager == null) {
                        productStatus.text = "Google Play 결제 설정을 초기화할 수 없습니다."
                    } else {
                        manager.queryProducts { products, error ->
                            runOnUiThread {
                                if (isFinishing || isDestroyed) return@runOnUiThread
                                productsContainer.removeAllViews()
                                when {
                                    error != null -> productStatus.text = error
                                    products.isEmpty() -> productStatus.text = "Google Play Console에서 구매 가능한 구독 상품을 찾지 못했습니다."
                                    else -> {
                                        productStatus.text = "구매 가능한 구독 상품"
                                        products.forEach { product ->
                                            productsContainer.addView(Button(this@MainActivity).apply {
                                                text = "${product.title} · ${product.formattedPrice}/${product.billingPeriodLabel}"
                                                isAllCaps = false
                                                setTextColor(bg)
                                                background = shape(accent, 12)
                                                setOnClickListener {
                                                    getGooglePlayBillingManager()?.launchPurchase(this@MainActivity, product.productId)
                                                }
                                            }, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(6) })
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            addView(text(
                "구독은 취소 전까지 자동 갱신되며, 결제는 Google Play 계정에 청구됩니다. 언제든지 Google Play에서 취소할 수 있습니다.",
                10f, muted, false
            ).withTop(10))
            addView(Button(this@MainActivity).apply {
                text = "Google Play 구독 관리"
                contentDescription = "Google Play 구독 관리 열기"
                isAllCaps = false
                setTextColor(Color.parseColor("#1D4ED8"))
                background = shape(Color.parseColor("#E8F1FF"), 12)
                setOnClickListener {
                    val subscriptionsUri = android.net.Uri.parse(
                        "https://play.google.com/store/account/subscriptions?package=${BuildConfig.APPLICATION_ID}"
                    )
                    try {
                        startActivity(Intent(Intent.ACTION_VIEW, subscriptionsUri))
                    } catch (_: android.content.ActivityNotFoundException) {
                        Toast.makeText(this@MainActivity, "Google Play 구독 관리 페이지를 열 수 없습니다.", Toast.LENGTH_LONG).show()
                    }
                }
            }, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(8) })
        }.withTop(16))
    }

    private fun buildSettings(body: LinearLayout) {
        val sections = listOf(
            Triple("general", "⚙", "일반"),
            Triple("filtering", "⛨", "필터링"),
            Triple("sources", "⌫", "소스 삭제"),
            Triple("premium", "◇", GuardianNavigation.LICENSE_PREMIUM_LABEL),
            Triple("support", "?", "고객 지원"),
            Triple("admin", "♙", "관리자"),
            Triple("info", "ⓘ", "정보"),
            Triple("exit", "⏻", "종료")
        )
        val prefs = getSharedPreferences(UI_STATE_PREFS, MODE_PRIVATE)
        val selected = prefs.getString("settings_selected_section_v1", "general")
            ?.takeIf { value -> sections.any { it.first == value && it.first != "exit" } } ?: "general"

        body.addView(text("설정", 25f, white, true))
        body.addView(text("왼쪽에서 항목을 선택하면 오른쪽에 세부 설정이 표시됩니다.", 12f, muted, false).withTop(4))

        val workspace = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
        }
        val rail = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(3), dp(8), dp(3), dp(8))
            background = shape(panel, 14)
        }
        sections.forEach { (key, glyph, label) ->
            val active = key == selected
            rail.addView(card(
                if (active) Color.rgb(39, 83, 82)
                else if (key == "exit") Color.rgb(76, 39, 49)
                else panel, 11
            ).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(2), dp(8), dp(2), dp(8))
                minimumHeight = dp(56)
                addView(text(glyph, 21f, if (active) accent else if (key == "exit") red else white, true).apply {
                    gravity = Gravity.CENTER
                    contentDescription = label
                })
                addView(text(label, 9f, if (active) accent else if (key == "exit") red else muted, active || key == "exit").apply {
                    gravity = Gravity.CENTER
                }.withTop(2))
                isClickable = true
                isFocusable = true
                contentDescription = "$label 설정"
                setOnClickListener {
                    if (key == "exit") {
                        showExitConfirmation()
                    } else {
                        prefs.edit().putString("settings_selected_section_v1", key).apply()
                        showTab("settings")
                    }
                }
            }.withTop(5), LinearLayout.LayoutParams(-1, dp(58)))
        }
        workspace.addView(rail, LinearLayout.LayoutParams(dp(62), -2))

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = shape(panel, 14)
        }
        when (selected) {
            "filtering" -> buildSettingsFiltering(content)
            "sources" -> buildSettingsSources(content)
            "premium" -> buildPremium(content)
            "support" -> buildSettingsSupport(content)
            "admin" -> buildAdmin(content)
            "info" -> buildSettingsInfo(content)
            else -> buildSettingsGeneral(content)
        }
        workspace.addView(content, LinearLayout.LayoutParams(0, -2, 1f).apply {
            leftMargin = dp(8)
        })
        body.addView(workspace, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })

    }

    private fun buildSettingsFiltering(body: LinearLayout) {
        body.addView(text("필터링", 20f, white, true))
        body.addView(text(
            "이 화면에는 사용자가 직접 등록한 차단·허용 규칙 전체를 표시합니다. 보호 상태와 공식 필터 소스, 앱별 제외는 각각 전용 메뉴에서 관리합니다.",
            11f, muted, false
        ).withTop(4))
        val prefs = getSharedPreferences(GuardianVpnService.PREFS, MODE_PRIVATE)
        fun savedRules(key: String): List<String> =
            (prefs.getString(key, "") ?: "")
                .lineSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() && !it.startsWith("#") }
                .distinct()
                .toList()

        fun addRuleGroup(title: String, rules: List<String>, emptyMessage: String) {
            body.addView(card(panel, 14).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(13), dp(13), dp(13), dp(13))
                val heading = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    addView(text(title, 14f, white, true), LinearLayout.LayoutParams(0, -2, 1f))
                    addView(text("${formatCount(rules.size.toLong())}개", 11f, accent, true))
                }
                addView(heading)
                if (rules.isEmpty()) {
                    addView(text(emptyMessage, 11f, muted, false).withTop(9))
                } else {
                    val rows = LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.VERTICAL
                    }
                    rules.forEachIndexed { index, rule ->
                        val ruleRow = LinearLayout(this@MainActivity).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                            setPadding(0, dp(7), 0, dp(7))
                            addView(text("${index + 1}.", 10f, muted, false),
                                LinearLayout.LayoutParams(dp(28), -2))
                            addView(text(rule, 12f, white, false),
                                LinearLayout.LayoutParams(0, -2, 1f))
                        }
                        rows.addView(ruleRow)
                        if (index < rules.lastIndex) {
                            rows.addView(View(this@MainActivity).apply {
                                setBackgroundColor(Color.rgb(66, 70, 77))
                            }, LinearLayout.LayoutParams(-1, dp(1)))
                        }
                    }
                    addView(rows.withTop(6))
                }
            }.withTop(10))
        }

        addRuleGroup(
            "사용자 차단 규칙",
            savedRules(GuardianVpnService.KEY_USER_BLOCK),
            "등록된 사용자 차단 규칙이 없습니다."
        )
        addRuleGroup(
            "사용자 허용 규칙",
            savedRules(GuardianVpnService.KEY_USER_ALLOW),
            "등록된 사용자 허용 규칙이 없습니다."
        )
        val editorPanel = card(panel, 14).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(14))
            visibility = View.GONE
            addView(text("사용자 규칙 편집", 15f, white, true))
            addView(text(
                "도메인을 한 줄에 하나씩 입력하세요. 저장하면 보호 중인 VPN에도 즉시 다시 적용됩니다.",
                11f, muted, false
            ).withTop(5))
            blockRulesInput = domainEditor("차단 도메인")
            blockRulesInput.setText(prefs.getString(GuardianVpnService.KEY_USER_BLOCK, "") ?: "")
            addView(text("차단 도메인", 13f, white, true).withTop(14))
            addView(blockRulesInput, editorHeight().apply { topMargin = dp(7) })
            allowRulesInput = domainEditor("허용 도메인")
            allowRulesInput.setText(prefs.getString(GuardianVpnService.KEY_USER_ALLOW, "") ?: "")
            addView(text("허용 도메인", 13f, white, true).withTop(14))
            addView(allowRulesInput, editorHeight().apply { topMargin = dp(7) })
            val feedback = text("변경 사항은 저장 전까지 적용되지 않습니다.", 11f, muted, false).withTop(9) as TextView
            rulesFeedback = feedback
            addView(Button(this@MainActivity).apply {
                text = "규칙 저장 및 적용"
                isAllCaps = false
                setTextColor(bg)
                background = shape(accent, 12)
                contentDescription = "사용자 차단 및 허용 규칙 저장 및 적용"
                setOnClickListener { saveUserRules() }
            }, LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(12) })
            addView(feedback)
        }.withTop(10) as LinearLayout

        body.addView(text("전체 필터 규칙", 14f, white, true).withTop(14))
        val editButton = Button(this).apply {
            text = "편집"
            isAllCaps = false
            setTextColor(bg)
            background = shape(accent, 12)
            contentDescription = "전체 필터 규칙 편집"
            setOnClickListener {
                val expand = editorPanel.visibility != View.VISIBLE
                inlineRulesEditorExpanded = expand
                text = if (expand) "닫기" else "편집"
                contentDescription = if (expand) "전체 필터 규칙 편집 닫기" else "전체 필터 규칙 편집"
                animateSettingsPanel(editorPanel, expand)
            }
        }
        body.addView(editButton, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(7) })
        body.addView(editorPanel)

        if (restoreInlineRulesEditor) {
            inlineRulesEditorExpanded = true
            editButton.text = "닫기"
            editButton.contentDescription = "전체 필터 규칙 편집 닫기"
            editorPanel.visibility = View.VISIBLE
            restoreInlineRulesEditor = false
        }
    }

    private fun buildSettingsSources(body: LinearLayout) {
        val prefs = getSharedPreferences(GuardianVpnService.PREFS, MODE_PRIVATE)
        body.addView(text("보호 및 필터 소스 삭제", 20f, white, true))
        body.addView(text(
            "다운로드한 광고·추적, 보안, Android 앱 광고 필터 캐시를 삭제합니다. 앱에 내장된 기본 DNS 차단 규칙과 사용자 차단·허용 규칙은 삭제하지 않습니다.",
            11f, muted, false
        ).withTop(5))

        val sources = listOf(
            Triple("광고·추적 필터", FilterListManager.hasCachedList(this), FilterListManager.cachedBlockCount(this)),
            Triple("악성코드·피싱 필터", FilterListManager.hasCachedSecurityList(this), FilterListManager.cachedSecurityBlockCount(this)),
            Triple("Android 앱 광고 필터", FilterListManager.hasCachedAndroidAdsList(this), FilterListManager.cachedAndroidAdsBlockCount(this))
        )
        sources.forEach { (label, available, count) ->
            body.addView(infoRow(
                label,
                if (available) "다운로드 캐시 사용 가능" else "다운로드 캐시 없음",
                if (available) "${formatCount(count.toLong())}개 규칙" else "미설치",
                if (available) accent else muted
            ).withTop(8))
        }
        body.addView(card(panel2, 12).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
            addView(text("삭제 후 보호 동작", 13f, white, true))
            addView(text(
                "기본 내장 DNS 규칙은 계속 적용됩니다. 선택형 보안·앱 광고 소스는 자동으로 꺼지며, 광고·추적 필터는 다음 업데이트 때 다시 내려받을 수 있습니다.",
                10f, muted, false
            ).withTop(5))
        }.withTop(14))
        body.addView(Button(this).apply {
            text = "다운로드 필터 소스 모두 삭제"
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = shape(Color.rgb(145, 54, 61), 12)
            contentDescription = "다운로드된 필터 소스 캐시 삭제"
            setOnClickListener {
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("다운로드 필터 소스를 삭제할까요?")
                    .setMessage("다운로드한 필터 캐시만 삭제합니다. 내장 기본 DNS 규칙과 사용자 규칙은 유지됩니다. 보호가 실행 중이면 기본 규칙으로 다시 적용합니다.")
                    .setNegativeButton("취소", null)
                    .setPositiveButton("삭제") { _, _ ->
                        try {
                            val removedBytes = FilterListManager.clearDownloadedSources(this@MainActivity)
                            reloadProtectionRulesIfActive(prefs)
                            Toast.makeText(
                                this@MainActivity,
                                "다운로드 필터 소스를 삭제했습니다. (${removedBytes / 1024}KB)",
                                Toast.LENGTH_LONG
                            ).show()
                            showTab("settings")
                        } catch (error: Exception) {
                            Toast.makeText(
                                this@MainActivity,
                                "삭제 실패: ${error.message ?: error.javaClass.simpleName}",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                    .show()
            }
        }, LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(16) })
    }

    private fun buildAdmin(body: LinearLayout) {
        body.addView(text("관리자 인증", 25f, white, true))
        body.addView(text(
            "관리자 API 비밀키는 앱에서 만들 수 없습니다. 서버 운영자가 안전한 경로로 전달한 GUARDIAN_ADMIN_TOKEN을 입력하세요. 이 토큰은 라이선스 발급·정지와 비공개 Beta/Dev 업데이트 채널에서 공통으로 사용합니다. 어느 화면에서 한 번 인증하면 Android Keystore로 암호화해 이 기기에 저장되어 다른 관리자 기능에서도 재사용됩니다. 고객용 라이선스 키와는 다릅니다.",
            12f, muted, false
        ).withTop(6))

        val credentialCard = card(panel, 14).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(14))
            addView(text("관리자 API 비밀키", 14f, white, true))
            val credentialInput = EditText(this@MainActivity).apply {
                hint = "관리자 비밀키 입력"
                setHintTextColor(muted)
                setTextColor(white)
                textSize = 13f
                setSingleLine(true)
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                setPadding(dp(12), dp(12), dp(12), dp(12))
                background = shape(panel2, 11)
                contentDescription = "관리자 인증 비밀키"
            }
            addView(credentialInput, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(9) })
            val authFeedback = text(
                if (GuardianAdminSessionStore.read(this@MainActivity) == null)
                    "관리자 비밀키를 입력하고 인증하세요."
                else "이 기기에 암호화된 관리자 인증 정보가 있습니다. 비밀키를 다시 입력하지 않고 인증할 수 있습니다.",
                10f, muted, false
            ).withTop(8) as TextView
            addView(authFeedback)
            val authButton = Button(this@MainActivity).apply {
                text = "관리자 인증 및 연결"
                isAllCaps = false
                setTextColor(bg)
                background = shape(accent, 12)
                setOnClickListener {
                    val supplied = credentialInput.text?.toString()?.trim().orEmpty()
                    val token = supplied.ifBlank { GuardianAdminSessionStore.read(this@MainActivity).orEmpty() }
                    if (token.length < 32) {
                        authFeedback.text = "관리자 비밀키를 입력하세요."
                        return@setOnClickListener
                    }
                    isEnabled = false
                    authFeedback.text = "서버에서 관리자 권한을 확인하고 있습니다."
                    Thread({
                        try {
                            GuardianAdminApiClient.authenticate(this@MainActivity, token)
                            GuardianAdminSessionStore.save(this@MainActivity, token)
                            runOnUiThread {
                                authFeedback.text = "관리자 인증 성공 · 라이선스 발급 기능을 사용할 수 있습니다."
                                credentialInput.setText("")
                                credentialInput.clearFocus()
                                body.findViewWithTag<View>("guardian_admin_license_panel")?.let { body.removeView(it) }
                                renderAdminLicensePanel(body)
                                isEnabled = true
                            }
                        } catch (error: Exception) {
                            runOnUiThread {
                                authFeedback.text = "관리자 인증 실패: ${SafeFailureSummary.describe(error)}"
                                isEnabled = true
                            }
                        }
                    }, "guardian-admin-auth").start()
                }
            }
            addView(authButton, LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(10) })
        }
        body.addView(credentialCard.withTop(14))
        if (GuardianAdminSessionStore.read(this) != null) {
            renderAdminLicensePanel(body)
        }
    }

    private fun renderAdminLicensePanel(body: LinearLayout) {
        if (body.findViewWithTag<View>("guardian_admin_license_panel") != null) return
        val token = GuardianAdminSessionStore.read(this) ?: return
        val licenseList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val panel = card(panel, 16).apply {
            tag = "guardian_admin_license_panel"
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(14))
            addView(text("라이선스 발급", 18f, white, true))
            addView(text("고객 정보는 선택 사항입니다. 고객 정보를 입력할 경우 이름과 이메일을 함께 입력해야 합니다.", 11f, muted, false).withTop(4))

            fun field(hintText: String, type: Int = InputType.TYPE_CLASS_TEXT): EditText =
                EditText(this@MainActivity).apply {
                    hint = hintText
                    setHintTextColor(muted)
                    setTextColor(white)
                    textSize = 13f
                    setSingleLine(true)
                    inputType = type
                    setPadding(dp(11), dp(10), dp(11), dp(10))
                    background = shape(panel2, 10)
                }

            val customerName = field("고객 이름")
            val customerEmail = field("고객 이메일", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS)
            val orderRef = field("주문 번호 (선택)")
            addView(customerName, LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(10) })
            addView(customerEmail, LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(7) })
            addView(orderRef, LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(7) })

            val planSpinner = Spinner(this@MainActivity).apply {
                adapter = android.widget.ArrayAdapter(
                    this@MainActivity,
                    android.R.layout.simple_spinner_dropdown_item,
                    listOf("7일", "30일", "90일", "365일", "영구", "직접 입력")
                )
                setSelection(3)
            }
            val daysInput = field("유효 기간 (일)", InputType.TYPE_CLASS_NUMBER).apply { setText("365") }
            val devicesInput = field("최대 등록 기기 수", InputType.TYPE_CLASS_NUMBER).apply { setText("1") }
            addView(text("라이선스 기간", 12f, white, true).withTop(12))
            addView(planSpinner, LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(5) })
            addView(daysInput, LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(7) })
            addView(text("기기 수 제한 (1~20대)", 11f, muted, false).withTop(8))
            addView(devicesInput, LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(5) })
            planSpinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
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
            val issuedKey = text("", 15f, accent, true)
            val copyButton = Button(this@MainActivity).apply {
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
            }
            issuedCard.addView(text("발급된 라이선스 키 · 이 화면에서만 표시", 11f, muted, false))
            issuedCard.addView(issuedKey.withTop(8))
            issuedCard.addView(copyButton, LinearLayout.LayoutParams(-1, dp(42)).apply { topMargin = dp(8) })
            addView(issuedCard, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })

            val feedback = text("발급 키는 생성 직후 한 번만 표시됩니다. 안전한 곳에 보관하세요.", 10f, muted, false).withTop(9) as TextView
            addView(Button(this@MainActivity).apply {
                text = "PRO 라이선스 발급"
                isAllCaps = false
                setTextColor(bg)
                background = shape(accent, 12)
                setOnClickListener {
                    val activeToken = GuardianAdminSessionStore.read(this@MainActivity)
                    if (activeToken == null) {
                        feedback.text = "관리자 인증이 만료되었습니다. 다시 인증하세요."
                        return@setOnClickListener
                    }
                    val days = daysInput.text.toString().toIntOrNull()
                    val devices = devicesInput.text.toString().toIntOrNull()
                    val lifetime = planSpinner.selectedItemPosition == 4
                    if (days == null || (lifetime && days != 0) || (!lifetime && days !in 1..36500) ||
                        devices == null || devices !in 1..20) {
                        feedback.text = "영구 라이선스는 기간 0일, 기간제는 1~36500일이며 기기 수는 1~20대입니다."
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
                    feedback.text = "서버에서 라이선스 키를 생성하고 있습니다."
                    Thread({
                        try {
                            val result = GuardianAdminApiClient.issueLicense(
                                this@MainActivity, activeToken, name, email, order, days, devices, planCode
                            )
                            val licenseKey = result.optString("licenseKey")
                            if (licenseKey.isBlank()) throw IllegalStateException("서버가 발급 키를 반환하지 않았습니다.")
                            runOnUiThread {
                                issuedKey.text = licenseKey
                                issuedCard.visibility = View.VISIBLE
                                feedback.text = "발급 완료 · 키는 한 번만 표시됩니다."
                                isEnabled = true
                                loadAdminLicenses(token, licenseList, feedback)
                            }
                        } catch (error: Exception) {
                            runOnUiThread {
                                feedback.text = "라이선스 발급 실패: ${SafeFailureSummary.describe(error)}"
                                isEnabled = true
                            }
                        }
                    }, "guardian-license-issue").start()
                }
            }, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(12) })
            addView(feedback)
        }

        val listHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(text("발급 내역", 18f, white, true), LinearLayout.LayoutParams(0, -2, 1f))
            addView(Button(this@MainActivity).apply {
                text = "새로고침"
                isAllCaps = false
                setTextColor(white)
                background = shape(panel2, 10)
                setOnClickListener { loadAdminLicenses(token, licenseList, null) }
            }, LinearLayout.LayoutParams(dp(88), dp(38)))
        }
        panel.addView(listHeader.withTop(18))
        panel.addView(licenseList.withTop(8))
        panel.addView(Button(this).apply {
            text = "관리자 로그아웃"
            isAllCaps = false
            setTextColor(white)
            background = shape(panel2, 11)
            setOnClickListener {
                GuardianAdminSessionStore.clearAll(this@MainActivity)
                Toast.makeText(this@MainActivity, "관리자 인증을 종료했습니다.", Toast.LENGTH_SHORT).show()
                showTab("admin")
            }
        }, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(16) })
        body.addView(panel.withTop(14))
        loadAdminLicenses(token, licenseList, null)
    }

    private fun loadAdminLicenses(token: String, container: LinearLayout, feedback: TextView?) {
        Thread({
            try {
                val items = GuardianAdminApiClient.listLicenses(this, token)
                runOnUiThread {
                    container.removeAllViews()
                    if (items.length() == 0) {
                        container.addView(text("발급된 라이선스가 없습니다.", 11f, muted, false))
                    }
                    for (index in 0 until items.length()) {
                        val item = items.optJSONObject(index) ?: continue
                        val id = item.optString("id")
                        val ref = item.optString("license_ref")
                        val expiresAt = if (item.isNull("expires_at")) "" else item.optString("expires_at")
                        val expiry = if (expiresAt.isBlank()) "영구" else expiresAt.take(10).ifBlank { "정보 없음" }
                        val status = item.optString("status", "unknown")
                        val isExpired = status == "active" && expiresAt.isNotBlank() &&
                            runCatching { !java.time.Instant.parse(expiresAt).isAfter(java.time.Instant.now()) }.getOrDefault(false)
                        val displayStatus = if (isExpired) "expired" else status
                        val row = card(panel2, 11).apply {
                            orientation = LinearLayout.VERTICAL
                            setPadding(dp(11), dp(10), dp(11), dp(10))
                            addView(text(ref, 11f, white, true))
                            addView(text(
                                "${when (displayStatus) { "active" -> "사용 가능"; "expired" -> "만료"; "revoked" -> "정지"; else -> displayStatus }} · 만료: $expiry · 기기: ${item.optInt("active_devices")}/${item.optInt("max_devices", 1)}",
                                10f, muted, false
                            ).withTop(5))
                            if (displayStatus == "active") {
                                addView(Button(this@MainActivity).apply {
                                    text = "라이선스 정지"
                                    isAllCaps = false
                                    setTextColor(Color.WHITE)
                                    background = shape(Color.rgb(145, 54, 61), 9)
                                    setOnClickListener {
                                        AlertDialog.Builder(this@MainActivity)
                                            .setTitle("라이선스를 정지할까요?")
                                            .setMessage("이 라이선스와 등록된 모든 기기의 PRO 권한이 해제됩니다.")
                                            .setNegativeButton("취소", null)
                                            .setPositiveButton("정지") { _, _ ->
                                                isEnabled = false
                                                Thread({
                                                    try {
                                                        GuardianAdminApiClient.revokeLicense(this@MainActivity, token, id)
                                                        loadAdminLicenses(token, container, feedback)
                                                    } catch (error: Exception) {
                                                        runOnUiThread {
                                                            feedback?.text = "라이선스 정지 실패: ${SafeFailureSummary.describe(error)}"
                                                            isEnabled = true
                                                        }
                                                    }
                                                }, "guardian-license-revoke").start()
                                            }.show()
                                    }
                                }, LinearLayout.LayoutParams(-1, dp(38)).apply { topMargin = dp(7) })
                            }
                        }
                        container.addView(row)
                    }
                }
            } catch (error: Exception) {
                if (error is GuardianAdminApiException && error.statusCode in 401..403) {
                    GuardianAdminSessionStore.clearAll(this)
                }
                runOnUiThread {
                    feedback?.text = "발급 내역 조회 실패: ${SafeFailureSummary.describe(error)}"
                    if (container.childCount == 0) container.addView(text("관리자 인증이 만료되었거나 권한이 없습니다. 상단에서 다시 인증하세요.", 11f, muted, false))
                }
            }
        }, "guardian-admin-license-list").start()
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
        body.addView(infoRow("앱 업데이트·배포 URL", "Guardian 공식 APK 및 소스 배포", "GitHub Releases", accent).apply {
            isClickable = true
            setOnClickListener { startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://github.com/justinhblee-prog/guardian/releases"))) }
        })
        body.addView(infoRow("필터 목록 배포 URL", "자동 갱신되는 필터 데이터 저장소", "GitHub", accent).apply {
            isClickable = true
            setOnClickListener { startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://github.com/justinhblee-prog/guardian/tree/guardian-filter-data"))) }
        })
        body.addView(card(panel, 14).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(15), dp(14), dp(15), dp(14))
            addView(text("회사 및 개발자 정보", 14f, white, true))
            addView(text("(주)유진컨설팅", 14f, accent, true).withTop(9))
            addView(text("제품: Guardian AdBlock", 12f, white, false).withTop(5))
            addView(text("제작자: 이학범", 12f, white, false).withTop(4))
            addView(text("연락처: 010-5201-3121", 12f, muted, false).withTop(4))
            addView(text("문의 및 지원은 지원 메뉴의 고객 지원 센터를 이용해 주세요.", 11f, muted, false).withTop(8))
        }.withTop(18))
    }

    private fun buildLicenseActivation(body: LinearLayout, embedded: Boolean = false) {
        if (!embedded) {
            body.addView(Button(this).apply {
                text = "←  Premium으로 돌아가기"
                isAllCaps = false
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                setTextColor(white)
                background = shape(panel2, 12)
                setOnClickListener {
                    if (tabBackStack.isNotEmpty()) {
                        val previous = tabBackStack.removeAt(tabBackStack.lastIndex)
                        showTab(previous)
                    } else {
                        showTab("premium")
                    }
                }
            }, LinearLayout.LayoutParams(-1, dp(44)).apply { bottomMargin = dp(16) })
        }
        body.addView(text("PRO 라이선스 활성화", 25f, white, true))
        body.addView(text("발급받은 라이선스 키를 이 기기에 등록하고 서버 서명 토큰을 확인합니다.", 13f, muted, false).withTop(5))
        val verifiedLicense = LicenseEntitlementStore.current(this)
        // Keep an expired-but-valid signed token available for device-slot release.
        // It must never be presented as an active Pro entitlement.
        val releasableLicense = LicenseEntitlementStore.currentForRefresh(this)
        body.addView(infoRow(
            "라이선스",
            when {
                verifiedLicense != null -> "서버 서명 및 이 기기 등록을 확인했습니다"
                releasableLicense != null -> "라이선스가 만료되었습니다 · 이 기기 등록 해제 가능"
                else -> "서명 라이선스 미등록 · 무료 보호 기능 사용 중"
            },
            if (verifiedLicense != null) "PRO" else "FREE",
            if (verifiedLicense != null) accent else muted
        ))
        
        body.addView(card(panel, 14).apply {
            setPadding(dp(15), dp(15), dp(15), dp(15))
            addView(text("라이선스 키 입력", 15f, white, true))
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
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                setPadding(dp(12), dp(12), dp(12), dp(12))
                background = shape(panel2, 11)
            }
            this@MainActivity.licenseKeyInput = licenseKeyInput
            addView(licenseKeyInput, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(12) })
            val licenseFeedback = text(
                if (!LicenseApiClient.isConfigured(this@MainActivity)) "운영 라이선스 HTTPS 주소 또는 앱 내 RSA 검증 공개키가 올바르게 설정되지 않았습니다."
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
                            runOnUiThread { showPremiumAfterLicenseAction(embedded) }
                        } catch (error: Exception) {
                            runOnUiThread {
                                licenseFeedback.text = "라이선스 활성화 실패: ${SafeFailureSummary.describe(error)}"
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
                                runOnUiThread { showPremiumAfterLicenseAction(embedded) }
                            } catch (error: Exception) {
                                runOnUiThread {
                                    if (error is LicenseApiException && error.invalidatesEntitlement) {
                                        // Rebuild settings after the local signed token was cleared.
                                        showPremiumAfterLicenseAction(embedded)
                                    } else {
                                        licenseFeedback.text = "라이선스 갱신 실패: ${SafeFailureSummary.describe(error)}"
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
                                runOnUiThread { showPremiumAfterLicenseAction(embedded) }
                            } catch (error: Exception) {
                                runOnUiThread {
                                    licenseFeedback.text = "기기 등록 해제 실패: ${SafeFailureSummary.describe(error)}"
                                    isEnabled = true
                                }
                            }
                        }
                    }
                }
                addView(deactivateButton, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(8) })
            }
        }.withTop(12))
        
    }

    private fun buildSettingsGeneral(body: LinearLayout) {
        body.addView(text("일반", 25f, white, true))
        body.addView(text("Guardian 앱 업데이트와 운영 서버 연결을 관리합니다.", 13f, muted, false).withTop(5))
        val settingsPrefs = getSharedPreferences(UI_STATE_PREFS, MODE_PRIVATE)
        val updateExpandedKey = "settings_general_updates_expanded_v1"
        val updateExpanded = settingsPrefs.getBoolean(updateExpandedKey, false)
        val updatePanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = shape(panel, 14)
            visibility = if (updateExpanded) View.VISIBLE else View.GONE
        }
        if (updateExpanded) buildUpdates(updatePanel)
        val updateButton = Button(this).apply {
            text = (if (updateExpanded) "⌃  " else "⌄  ") + if (updateExpanded) "프로그램 업데이트 확인 접기" else "프로그램 업데이트 확인"
            isAllCaps = false
            gravity = Gravity.CENTER_VERTICAL
            setTextColor(bg)
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(accent, Color.rgb(48, 174, 154))).apply {
                cornerRadius = dp(13).toFloat()
                setStroke(dp(1), Color.rgb(111, 239, 201))
            }
            contentDescription = if (updateExpanded) "프로그램 업데이트 확인 내용 접기" else "프로그램 업데이트 확인 내용 펼치기"
            setOnClickListener {
                val expanding = updatePanel.visibility != View.VISIBLE
                settingsPrefs.edit().putBoolean(updateExpandedKey, expanding).apply()
                if (expanding && updatePanel.childCount == 0) buildUpdates(updatePanel)
                animateSettingsPanel(updatePanel, expanding)
                text = (if (expanding) "⌃  " else "⌄  ") + if (expanding) "프로그램 업데이트 확인 접기" else "프로그램 업데이트 확인"
                contentDescription = if (expanding) "프로그램 업데이트 확인 내용 접기" else "프로그램 업데이트 확인 내용 펼치기"
            }
        }
        body.addView(updateButton, LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(14) })
        body.addView(updatePanel, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        body.addView(card(panel, 14).apply {
            setPadding(dp(15), dp(15), dp(15), dp(15))
            addView(text("라이선스 서버 주소 (고급 설정)", 15f, white, true))
            addView(text(
                "기본 클라우드 라이선스 서버를 사용합니다. 별도 자체 호스팅 서버를 운영하는 경우에만 HTTPS 주소를 변경하세요. 개인 노트북을 계속 켜둘 필요는 없습니다.",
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
                background = shape(panel2, 11)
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
        }.withTop(12))
        body.addView(card(panel, 14).apply {
            setPadding(dp(15), dp(15), dp(15), dp(15))
            addView(text("서명 필터 배포 서버", 15f, white, true))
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
                background = shape(panel2, 11)
                setText(FilterDistributionSettings.configuredBaseUrl(this@MainActivity))
            }
            addView(filterServerInput, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(10) })
            val filterServerFeedback = text(
                "현재 주소: " + FilterDistributionSettings.configuredBaseUrl(this@MainActivity)
                    .ifBlank { "미설정 · 서명 배포 서버 연결 전에는 기존 필터 공급원을 사용합니다." },
                10f, muted, false
            ).withTop(7) as TextView
            addView(filterServerFeedback)
            addView(Button(this@MainActivity).apply {
                text = "필터 서버 주소 저장"
                isAllCaps = false
                setTextColor(bg)
                background = shape(accent, 12)
                setOnClickListener {
                    try {
                        FilterDistributionSettings.saveBaseUrl(this@MainActivity, filterServerInput.text.toString())
                        filterServerFeedback.text = "저장 완료 · 다음 필터 업데이트부터 새 HTTPS 서버와 앱 내 서명 공개키를 사용합니다."
                    } catch (error: Exception) {
                        filterServerFeedback.text = "필터 서버 설정 실패: ${SafeFailureSummary.describe(error)}"
                    }
                }
            }, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(8) })
            addView(Button(this@MainActivity).apply {
                text = "빌드 기본 주소로 되돌리기"
                isAllCaps = false
                setTextColor(white)
                background = shape(panel2, 12)
                setOnClickListener {
                    FilterDistributionSettings.resetBaseUrl(this@MainActivity)
                    filterServerInput.setText(BuildConfig.FILTER_MANIFEST_BASE_URL)
                    filterServerFeedback.text = "빌드 기본 주소로 되돌렸습니다."
                }
            }, LinearLayout.LayoutParams(-1, dp(42)).apply { topMargin = dp(6) })
        }.withTop(12))
        body.addView(text("DNS 업스트림 서버 · 암호화 연결", 18f, white, true).withTop(24))
        body.addView(text("차단되지 않은 DNS 질의를 전달할 서버를 선택합니다.", 12f, muted, false).withTop(5))
        val dnsPrefs = getSharedPreferences(GuardianVpnService.PREFS, MODE_PRIVATE)
        val knownDnsOptions = listOf(
            "Cloudflare · IPv4 · 1.1.1.1" to "1.1.1.1",
            "Cloudflare · IPv6 · 2606:4700:4700::1111" to "2606:4700:4700::1111",
            "Google · IPv4 · 8.8.8.8" to "8.8.8.8",
            "Google · IPv6 · 2001:4860:4860::8888" to "2001:4860:4860::8888",
            "Quad9 · IPv4 · 9.9.9.9" to "9.9.9.9",
            "Quad9 · IPv6 · 2620:fe::fe" to "2620:fe::fe",
            "AdGuard DNS · IPv4 · 광고/추적 차단" to "94.140.14.14",
            "AdGuard DNS · IPv6 · 광고/추적 차단" to "2a10:50c0::ad1:ff",
            "AdGuard DNS 가족 보호 · IPv4 · 성인 콘텐츠 차단" to "94.140.14.15",
            "AdGuard DNS 가족 보호 · IPv6 · 성인 콘텐츠 차단" to "2a10:50c0::bad1:ff"
        )
        val currentDns = dnsPrefs.getString(GuardianVpnService.KEY_UPSTREAM_DNS, GuardianVpnService.DEFAULT_UPSTREAM_DNS)
            ?: GuardianVpnService.DEFAULT_UPSTREAM_DNS
        var tlsHostInput: EditText? = null
        val dnsOptions = knownDnsOptions.toMutableList()
        if (knownDnsOptions.none { it.second == currentDns }) {
            dnsOptions.add(0, "사용자 지정 · $currentDns" to currentDns)
        }
        val dnsSpinner = Spinner(this)
        val dnsAdapter = darkSpinnerAdapter(dnsOptions.map { it.first })
        dnsSpinner.background = shape(panel2, 12)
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
        body.addView(card(panel, 14).apply {
            setPadding(dp(12), dp(5), dp(12), dp(5))
            addView(dnsSpinner)
        }.withTop(10))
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
            background = shape(panel2, 12)
            setPadding(dp(8), dp(3), dp(8), dp(3))
            setPopupBackgroundDrawable(shape(panel, 12))
            adapter = darkSpinnerAdapter(transportOptions.map { it.first })
            setSelection(transportOptions.indexOfFirst { it.second == currentTransport }.coerceAtLeast(0))
        }
        body.addView(text("암호화 DNS · 업스트림 전송 방식", 15f, white, true).withTop(16))
        body.addView(card(panel, 14).apply {
            setPadding(dp(12), dp(5), dp(12), dp(5))
            addView(transportSpinner)
        }.withTop(8))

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
            background = shape(panel2, 12)
            setText(currentTlsHost)
            visibility = if (currentTransport == "dot" || currentTransport == "doh") View.VISIBLE else View.GONE
        }
        body.addView(tlsHostInput!!, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(10) })
        val tlsHostFeedback = text(
            "DoT/DoH는 TLS 인증서와 호스트 이름을 검증합니다. 사용자 지정 DNS IP를 선택했다면 해당 IP에 맞는 인증서 호스트를 입력하세요.",
            10f, muted, false
        ).withTop(6) as TextView
        tlsHostFeedback.visibility = if (currentTransport == "dot" || currentTransport == "doh") View.VISIBLE else View.GONE
        body.addView(tlsHostFeedback)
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
        body.addView(tlsHostSaveButton, LinearLayout.LayoutParams(-1, dp(42)).apply { topMargin = dp(8) })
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

        body.addView(text(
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
            background = shape(panel2, 12)
            if (knownDnsOptions.none { it.second == currentDns }) setText(currentDns)
        }
        body.addView(customDnsInput, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(10) })
        val customDnsFeedback = text("IP 주소만 입력할 수 있습니다. 호스트 이름은 허용하지 않습니다.", 11f, muted, false).withTop(6) as TextView
        body.addView(customDnsFeedback)
        body.addView(Button(this).apply {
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
        buildCompatibilityPauseSection(body)
        body.addView(text("현재 DNS 필터는 UDP/53 및 TCP/53 요청을 처리합니다. 업스트림은 UDP/TCP, DNS-over-TLS 또는 DNS-over-HTTPS를 선택할 수 있습니다. 앱 자체 DoH/DoT 우회 요청, IPv6 확장 헤더·IP 조각화, 앱 내부 광고는 필터링하지 못할 수 있습니다.", 12f, muted, false).withTop(14))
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
                "문의 접수 시 입력한 내용과 선택 이메일은 답변 처리를 위해 서버로 전송됩니다. 진단 정보는 별도 동의 없이는 전송하지 않습니다.",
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
        val questions = arrayOf("광고 차단이 되지 않아요", "VPN 보호가 연결되지 않아요", "지문 센서가 없거나 Samsung 휴대폰이 아니어도 되나요?", "특정 앱을 보호에서 제외하고 싶어요", "Samsung Wallet에서 VPN 경고가 나와요", "필터 업데이트는 어떻게 하나요?", "Pro 라이선스는 어떻게 활성화하나요?", "기기 변경 또는 라이선스 만료")
        val answers = arrayOf(
            "먼저 홈 화면에서 VPN 보호가 실행 중인지 확인하고, 설정 > 필터링에서 광고 필터와 필요한 필터 소스가 켜져 있는지 확인한 뒤 필터를 업데이트하세요. Guardian은 DNS 도메인 기반으로 차단하므로 앱 내부에 포함된 광고, 자체 암호화 DNS(DoH/DoT)로 우회하는 요청, 이미 내려받은 광고 콘텐츠는 차단되지 않을 수 있습니다. 특정 앱에서만 발생하면 해당 앱의 네트워크/DNS 우회 여부도 확인하세요.",
            "Android VPN 권한을 허용하고 다른 VPN 앱과 충돌하는지 확인하세요. 계속 실패하면 오류 신고를 접수해 주세요.",
            "네. Guardian은 Android Keystore를 사용하지만 생체 인증을 요구하지 않습니다. 지문·얼굴 센서와 Samsung 전용 서비스는 필요하지 않습니다. Android 8.0 이상에서 제조사와 관계없이 사용할 수 있습니다. 보호 기능은 Android VPN 권한으로 동작합니다.",
            "보호 화면의 앱별 보호 제외에서 앱 목록을 검색하고 제외할 앱을 선택한 뒤 저장하세요. VPN 보호가 실행 중이면 제외 설정이 VPN에 다시 적용되었는지 적용 상태도 확인하세요.",
            "앱별 트래픽 제외와 기기 전체 VPN 연결 해제는 다릅니다. 금융 앱이 VPN 연결 자체를 감지하면 자동 일시중지 호환성 설정을 사용할 수 있습니다.",
            "설정의 일반 또는 필터링에서 업데이트를 실행하세요. 자동 업데이트는 설정한 주기에 따라 동작합니다.",
            "PRO 라이선스 화면에서 발급받은 라이선스 키를 입력하고 활성화하세요. 운영 라이선스 서버 연결이 필요합니다.",
            "라이선스 관리자에게 등록 기기 해제 또는 갱신을 요청하세요."
        )
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), dp(8)) }
        questions.indices.forEach { index ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = shape(panel2, 11)
                setPadding(dp(12), dp(11), dp(12), dp(11))
            }
            val question = TextView(this).apply {
                text = "⌄  " + questions[index]
                textSize = 13f
                setTextColor(white)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER_VERTICAL
                minHeight = dp(34)
                isClickable = true
                isFocusable = true
            }
            val answer = TextView(this).apply {
                text = answers[index]
                textSize = 12f
                setTextColor(muted)
                setPadding(dp(4), dp(10), dp(4), dp(3))
                visibility = View.GONE
            }
            question.setOnClickListener {
                val expanded = answer.visibility != View.VISIBLE
                answer.visibility = if (expanded) View.VISIBLE else View.GONE
                question.text = (if (expanded) "⌃  " else "⌄  ") + questions[index]
            }
            row.addView(question)
            row.addView(answer)
            content.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        }
        val scroll = ScrollView(this).apply { isFillViewport = true; addView(content) }
        AlertDialog.Builder(this).setTitle("Guardian 자주 묻는 질문").setView(scroll).setNegativeButton("닫기", null).show()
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
            adapter = darkSpinnerAdapter(categories.map { it.first })
            background = shape(panel2, 10)
            setPadding(dp(10), dp(4), dp(10), dp(4))
        }
        fun field(hintText: String, multiline: Boolean = false): EditText = EditText(this).apply {
            hint = hintText
            setHintTextColor(muted)
            setTextColor(white)
            textSize = 13f
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = shape(panel2, 10)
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
        val email = field("연락 이메일 (선택)")
        val message = field("문의 또는 의견을 자세히 입력하세요 (10~5,000자)", true)
        form.addView(text("문의 유형", 11f, muted, true))
        form.addView(category, LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(5) })
        form.addView(subject, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(9) })
        form.addView(email, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(8) })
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
                            val ticketRefValue = response.optString("ticketRef")
                            val accessTokenValue = response.optString("accessToken")
                            storeSupportLookupCredentials(ticketRefValue, accessTokenValue)
                            val receipt = "접수 번호: $ticketRefValue\n조회 코드: $accessTokenValue\n\n앱에 안전하게 저장되어 다음부터 자동으로 입력됩니다."
                            dialog.dismiss()
                            AlertDialog.Builder(this@MainActivity)
                                .setTitle("문의 접수 완료")
                                .setMessage(receipt)
                                .setPositiveButton("접수 정보 복사") { _, _ ->
                                    val clipboard = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                    clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Guardian 문의 접수 정보", receipt))
                                    android.widget.Toast.makeText(this@MainActivity, "접수 정보가 복사되었습니다.", Toast.LENGTH_SHORT).show()
                                }
                                .setNegativeButton("닫기", null)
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

    // Keep the ticket lookup secret encrypted at rest with a non-exportable Android Keystore AES key.
    private fun storeSupportLookupCredentials(ticketRef: String, accessToken: String) {
        if (ticketRef.isBlank() || accessToken.isBlank()) return
        runCatching {
            val alias = "guardian.support.lookup.v1"
            val keyStore = java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            val secretKey = (keyStore.getKey(alias, null) as? javax.crypto.SecretKey) ?: run {
                val generator = javax.crypto.KeyGenerator.getInstance("AES", "AndroidKeyStore")
                generator.init(android.security.keystore.KeyGenParameterSpec.Builder(
                    alias,
                    android.security.keystore.KeyProperties.PURPOSE_ENCRYPT or android.security.keystore.KeyProperties.PURPOSE_DECRYPT
                ).setBlockModes(android.security.keystore.KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(android.security.keystore.KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setRandomizedEncryptionRequired(true).build())
                generator.generateKey()
            }
            val payload = org.json.JSONObject().put("ticketRef", ticketRef).put("accessToken", accessToken).toString().toByteArray(Charsets.UTF_8)
            val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(javax.crypto.Cipher.ENCRYPT_MODE, secretKey)
            val encrypted = cipher.doFinal(payload)
            getSharedPreferences("guardian_support_private", MODE_PRIVATE).edit()
                .putString("lookup_credentials_v1", Base64.encodeToString(cipher.iv + encrypted, Base64.NO_WRAP)).apply()
        }.onFailure { android.util.Log.e("GuardianSupport", "Secure support credential storage failed") }
    }

    private fun loadSupportLookupCredentials(): Pair<String, String>? = runCatching {
        val storedText = getSharedPreferences("guardian_support_private", MODE_PRIVATE).getString("lookup_credentials_v1", null) ?: return null
        val stored = Base64.decode(storedText, Base64.NO_WRAP)
        require(stored.size > 12)
        val keyStore = java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val secretKey = keyStore.getKey("guardian.support.lookup.v1", null) as javax.crypto.SecretKey
        val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(javax.crypto.Cipher.DECRYPT_MODE, secretKey, javax.crypto.spec.GCMParameterSpec(128, stored.copyOfRange(0, 12)))
        val json = org.json.JSONObject(String(cipher.doFinal(stored.copyOfRange(12, stored.size)), Charsets.UTF_8))
        val ticket = json.optString("ticketRef")
        val token = json.optString("accessToken")
        if (ticket.isBlank() || token.isBlank()) null else ticket to token
    }.getOrNull()

    private fun showSupportLookupDialog() {
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(4))
        }
        fun input(hintText: String): EditText = EditText(this).apply {
            hint = hintText
            setHintTextColor(muted)
            setTextColor(white)
            textSize = 13f
            setSingleLine(true)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = shape(panel2, 10)
        }
        val savedCredentials = loadSupportLookupCredentials()
        val ticketRef = input("접수 번호")
        val accessToken = input("조회 코드")
        savedCredentials?.let { ticketRef.setText(it.first); accessToken.setText(it.second) }
        form.addView(text(
            if (savedCredentials != null) "이 기기에서 접수한 문의 정보를 자동으로 불러왔습니다." else "저장된 문의가 없습니다. 먼저 문의를 접수해 주세요.",
            11f, if (savedCredentials != null) accent else muted, false
        ))
        form.addView(ticketRef, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(8) })
        form.addView(accessToken, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(8) })
        val dialog = AlertDialog.Builder(this)
            .setTitle("내 문의 답변 확인")
            .setView(form)
            .setNegativeButton("취소", null)
            .setPositiveButton("조회", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (ticketRef.text.isNullOrBlank() || accessToken.text.isNullOrBlank()) {
                    android.widget.Toast.makeText(this, "접수 번호와 조회 코드를 입력하세요.", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val button = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                button.isEnabled = false
                button.text = "조회 중…"
                thread(name = "guardian-support-lookup") {
                    val result = runCatching {
                        LicenseApiClient.lookupSupportTicket(this@MainActivity, ticketRef.text.toString(), accessToken.text.toString())
                    }
                    runOnUiThread {
                        result.onSuccess { response ->
                            val ticket = response.optJSONObject("ticket")
                            val details = if (ticket == null) "문의 정보를 읽을 수 없습니다." else
                                "상태: ${ticket.optString("status")}\n유형: ${ticket.optString("category")}\n제목: ${ticket.optString("subject")}\n\n접수 내용:\n${ticket.optString("message")}\n\n답변:\n${ticket.optString("admin_reply").ifBlank { "아직 답변이 등록되지 않았습니다." }}"
                            dialog.dismiss()
                            AlertDialog.Builder(this@MainActivity)
                                .setTitle("문의 처리 현황")
                                .setMessage(details)
                                .setPositiveButton("확인", null)
                                .show()
                        }.onFailure { error ->
                            button.isEnabled = true
                            button.text = "조회"
                            android.widget.Toast.makeText(this@MainActivity, "문의 조회 실패: ${SafeFailureSummary.describe(error)}", Toast.LENGTH_LONG).show()
                        }
                    }
                }
            }
        }
        dialog.show()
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
            setBackgroundColor(Color.rgb(15, 23, 39))
            setPadding(if (asRail) dp(7) else dp(5), dp(5), if (asRail) dp(7) else dp(5), dp(12))
            clipChildren = false
            clipToPadding = false
        }
        val items = GuardianNavigation.primaryItems.map { Triple(it.id, it.icon, it.label) }
        items.forEach { (id, icon, label) ->
            val active = selected == id || (id == "settings" && GuardianNavigation.isSettingsDestination(selected))
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(if (asRail) dp(4) else 0, if (asRail) dp(12) else dp(4), if (asRail) dp(4) else 0, if (asRail) dp(12) else dp(4))
                contentDescription = label
                isSelected = active
                setOnClickListener { navigateToTab(id) }
                if (active) background = shape(Color.rgb(31, 54, 76), 14)
            }
            item.addView(text(icon, if (asRail) 24f else 21f, if (active) accent else muted, true).apply { gravity = Gravity.CENTER })
            item.addView(text(label, if (asRail) 11f else 10f, if (active) white else muted, active).apply { gravity = Gravity.CENTER; setPadding(0, dp(2), 0, 0) })
            if (asRail) {
                nav.addView(item, LinearLayout.LayoutParams(-1, dp(68)))
            } else {
                nav.addView(item, LinearLayout.LayoutParams(0, dp(54), 1f))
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
            prefs.getBoolean(FilterListManager.KEY_ANDROID_ADS_ENABLED, true),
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
        options.addView(text("필터 업데이트 주기", 12f, muted, false).withTop(8))
        val intervals = listOf(
            "6시간마다" to 6L * 60L * 60L * 1000L,
            "12시간마다" to 12L * 60L * 60L * 1000L,
            "24시간마다" to 24L * 60L * 60L * 1000L,
            "7일마다" to 7L * 24L * 60L * 60L * 1000L
        )
        val intervalSpinner = Spinner(this)
        val intervalAdapter = darkSpinnerAdapter(intervals.map { it.first })
        intervalSpinner.background = shape(panel2, 12)
        intervalSpinner.setPadding(dp(8), dp(3), dp(8), dp(3))
        intervalSpinner.setPopupBackgroundDrawable(shape(panel, 12))
        intervalSpinner.adapter = intervalAdapter
        val currentInterval = prefs.getLong(FilterListManager.KEY_UPDATE_INTERVAL_MS, 24L * 60L * 60L * 1000L)
        intervalSpinner.setSelection(
            FilterUpdateScheduler.selectionIndex(currentInterval, intervals.map { it.second }, defaultIndex = 2)
        )
        // Spinner may emit the initial selection while the filters screen is being rendered.
        // Only persist and reschedule when the user actually changes the interval.
        var selectedInterval = currentInterval
        intervalSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                val nextInterval = intervals[position].second
                if (nextInterval == selectedInterval) return
                selectedInterval = nextInterval
                prefs.edit().putLong(FilterListManager.KEY_UPDATE_INTERVAL_MS, nextInterval).apply()
                FilterUpdateScheduler.sync(this@MainActivity)
            }
        }
        options.addView(intervalSpinner)
        options.addView(text(
            "설정한 주기에 따라 백그라운드에서 네트워크 연결 시 자동 갱신합니다. 앱 실행 시에도 만료된 목록을 확인합니다.",
            10f, muted, false
        ).withTop(3))
        val securityCheck = CheckBox(this).apply {
            applyToggleTint(this)
            text = "악성코드·피싱 보호 (HaGeZi Threat Intelligence · 전체 사용자)"
            textSize = 12f
            setTextColor(white)
            isChecked = prefs.getBoolean(FilterListManager.KEY_SECURITY_ENABLED, false)
            setOnCheckedChangeListener { _, checked ->
                if (syncingFilterOptions) return@setOnCheckedChangeListener
                prefs.edit().putBoolean(FilterListManager.KEY_SECURITY_ENABLED, checked).apply()
                if (checked && !FilterListManager.hasCachedSecurityList(this@MainActivity)) {
                    filterStatusText?.text = "보안 필터 목록을 다운로드합니다."
                    startFilterUpdate()
                } else {
                    // Apply both enabling and disabling immediately when protection is already active.
                    reloadProtectionRulesIfActive(prefs)
                    filterStatusText?.text = filterStatusDescription()
                }
            }
        }
        securityCheck.isEnabled = !filterUpdateRunning.get()
        securityFilterCheckBox = securityCheck
        options.addView(securityCheck)
        val androidAdsCheck = CheckBox(this).apply {
            applyToggleTint(this)
            text = "Android 앱 광고 SDK 차단 (AWAvenue Ads Rule)"
            textSize = 12f
            setTextColor(white)
            isChecked = prefs.getBoolean(FilterListManager.KEY_ANDROID_ADS_ENABLED, true)
            setOnCheckedChangeListener { _, checked ->
                if (syncingFilterOptions) return@setOnCheckedChangeListener
                prefs.edit().putBoolean(FilterListManager.KEY_ANDROID_ADS_ENABLED, checked).apply()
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
        androidAdsCheck.isEnabled = !filterUpdateRunning.get()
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
        val profileAdapter = darkSpinnerAdapter(filterProfiles.map { it.label })
        profileSpinner.background = shape(panel2, 12)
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
        wrapper.addView(profileSpinner)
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
            text = "일시중지 앱 선택 (${formatCount(selected.size.toLong())}개)"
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

        body.addView(section.withTop(12))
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
            background = shape(panel2, 10)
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
            else -> "선택 앱 ${formatCount(selected.size.toLong())}개 저장됨 · 자동 일시중지 꺼짐"
        }
        compatibilityAppsButton?.text = "일시중지 앱 선택 (${formatCount(selected.size.toLong())}개)"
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
            !active -> "VPN 미연결 · 저장된 제외 ${formatCount(requested.size.toLong())}개 · 다음 보호 연결 때 적용"
            rejected.isNotEmpty() -> "VPN 연결됨 · 제외 적용 ${formatCount(applied.size.toLong())}/${formatCount(requested.size.toLong())}개 · 적용 실패 ${formatCount(rejected.size.toLong())}개"
            else -> "VPN 연결됨 · 앱별 보호 제외 ${formatCount(applied.size.toLong())}/${formatCount(requested.size.toLong())}개 적용"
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
            background = shape(panel2, 12).apply { setStroke(dp(1), accent) }
            if (Build.VERSION.SDK_INT >= 29) {
                textCursorDrawable = GradientDrawable().apply {
                    setColor(accent)
                    setSize(dp(2), dp(20))
                }
            }
        }
        appExclusionsSearchInput = search
        search.setOnFocusChangeListener { view, focused ->
            view.background = shape(panel2, 12).apply {
                setStroke(dp(if (focused) 2 else 1), if (focused) accent else muted)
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
            "설치 앱 ${formatCount(apps.size.toLong())}개 · 보호 제외 앱 ${formatCount(excluded.size.toLong())}개",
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
            setTextColor(Color.WHITE)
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
            saveButton.text = if (dirty) "변경사항 저장 (${formatCount(excluded.size.toLong())}개 제외 선택)" else "변경사항 저장"
            if (dirty) {
                appFilterFeedback?.text = "저장되지 않은 변경사항 · 제외 앱 ${formatCount(excluded.size.toLong())}개"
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
                appFilterFeedback?.text = "검색 결과 ${formatCount(visible.size.toLong())}개 / 전체 ${formatCount(apps.size.toLong())}개 · 저장된 제외 앱 ${formatCount(excluded.size.toLong())}개"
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

    private fun filterStatusDescription(): String {
        val count = FilterListManager.cachedBlockCount(this)
        val updated = FilterListManager.lastUpdatedAt(this)
        val time = if (updated > 0L) SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(updated)) else "아직 업데이트되지 않음"
        val securityCount = FilterListManager.cachedSecurityBlockCount(this)
        val prefs = getSharedPreferences(GuardianVpnService.PREFS, MODE_PRIVATE)
        val securityOn = prefs.getBoolean(FilterListManager.KEY_SECURITY_ENABLED, false)
        val androidAdsOn = prefs.getBoolean(FilterListManager.KEY_ANDROID_ADS_ENABLED, true)
        val androidAdsCount = FilterListManager.cachedAndroidAdsBlockCount(this)
        val ignored = FilterListManager.cachedIgnoredCount(this)
        val securityIgnored = if (securityOn) FilterListManager.cachedSecurityIgnoredCount(this) else 0
        val androidAdsIgnored = if (androidAdsOn) FilterListManager.cachedAndroidAdsIgnoredCount(this) else 0
        val lastError = prefs.getString(FilterListManager.KEY_LAST_ERROR, null)
        val securityError = if (securityOn) prefs.getString(FilterListManager.KEY_SECURITY_LAST_ERROR, null) else null
        val androidAdsError = if (androidAdsOn) prefs.getString(FilterListManager.KEY_ANDROID_ADS_LAST_ERROR, null) else null
        val selectedProfile = FilterListManager.selectedProfile(this)
        val cachedProfile = FilterListManager.cachedProfile(this)
        val profileLabel = if (FilterListManager.hasCachedList(this) && selectedProfile.key != cachedProfile.key) {
            "선택: ${selectedProfile.label} · 적용 중: ${cachedProfile.label}"
        } else selectedProfile.label
        val summary = "$profileLabel · 광고·추적 ${formatCount(count.toLong())}개 · 보안 ${formatCount((if (securityOn) securityCount else 0).toLong())}개 · 앱 광고 ${formatCount((if (androidAdsOn) androidAdsCount else 0).toLong())}개 · 미지원 규칙 ${formatCount((ignored + securityIgnored + androidAdsIgnored).toLong())}개 제외 · 업데이트: $time"
        val signedManifestStatus = FilterListManager.signedManifestStatus(this)
        return listOfNotNull(
            summary,
            signedManifestStatus,
            lastError?.takeIf { it.isNotBlank() }?.let { "광고 필터 업데이트 실패(이전 목록 유지): ${SafeFailureSummary.describeCode(it)}" },
            securityError?.takeIf { it.isNotBlank() }?.let { "보안 필터 업데이트 실패(이전 목록 유지): ${SafeFailureSummary.describeCode(it)}" },
            androidAdsError?.takeIf { it.isNotBlank() }?.let { "Android 앱 광고 필터 업데이트 실패(이전 목록 유지): ${SafeFailureSummary.describeCode(it)}" }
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
        // Freeze optional-filter choices while their enabled/cache snapshot is
        // being processed. Otherwise a user could enable a list mid-update,
        // after the snapshot, leaving protection configured with no cache.
        securityFilterSwitch?.isEnabled = false
        androidAdsFilterSwitch?.isEnabled = false
        securityFilterCheckBox?.isEnabled = false
        androidAdsFilterCheckBox?.isEnabled = false
        setFilterUpdateStatus("${FilterListManager.selectedProfile(this).label} 목록을 내려받아 규칙을 검증합니다.")
        android.util.Log.i("Guardian", "Starting filter update for ${FilterListManager.selectedProfile(this).key}")
        thread(name = "guardian-filter-update") {
            val hadPreviousMainCache = try { FilterListManager.hasCachedList(this) } catch (_: Exception) { false }
            try {
                android.util.Log.i("Guardian", "Base filter update request entered")
                val result = FilterListManager.update(this)
                android.util.Log.i("Guardian", "Base filter downloaded: ${result.blocked} rules, ${result.bytes} bytes")
                val prefs = getSharedPreferences(GuardianVpnService.PREFS, MODE_PRIVATE)
                prefs.edit().remove(FilterListManager.KEY_LAST_ERROR).apply()
                val securityWasEnabled = prefs.getBoolean(FilterListManager.KEY_SECURITY_ENABLED, false)
                val androidAdsWasEnabled = prefs.getBoolean(FilterListManager.KEY_ANDROID_ADS_ENABLED, true)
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
                        if (FilterUpdatePolicy.shouldDisableOptionalFilter(securityWasEnabled, securityWasCached)) {
                            editor.putBoolean(FilterListManager.KEY_SECURITY_ENABLED, false)
                        }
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
                        if (!androidAdsWasCached) prefs.edit()
                            .putBoolean(FilterListManager.KEY_ANDROID_ADS_ENABLED, false).apply()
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
                filterUpdateRunning.set(false)
                runOnUiThread {
                    if (securityWasEnabled && securityResult == null && !securityWasCached) {
                        securityFilterSwitch?.isChecked = false
                        securityFilterCheckBox?.isChecked = false
                    }
                    if (androidAdsWasEnabled && androidAdsResult == null && !androidAdsWasCached) {
                        androidAdsFilterSwitch?.isChecked = false
                        androidAdsFilterCheckBox?.isChecked = false
                    }
                    val securityMessage = if (securityWasEnabled) {
                        if (securityResult != null) " · 보안 ${formatCount(securityResult.blocked.toLong())}개" else if (securityWasCached) " · 보안 업데이트 실패(이전 목록 유지)" else " · 보안 목록 다운로드 실패(캐시 없음 · 자동 비활성화)"
                    } else ""
                    val androidAdsMessage = if (androidAdsWasEnabled) {
                        if (androidAdsResult != null) " · Android 앱 광고 ${formatCount(androidAdsResult.blocked.toLong())}개" else if (androidAdsWasCached) " · 앱 광고 필터 업데이트 실패(이전 목록 유지)" else " · 앱 광고 필터 다운로드 실패(캐시 없음 · 자동 비활성화)"
                    } else ""
                    val signedStatus = FilterListManager.signedManifestStatus(this)?.let { " · $it" } ?: ""
                    setFilterUpdateStatus("${FilterListManager.selectedProfile(this).label} · 광고·추적 ${formatCount(result.blocked.toLong())}개 · 미지원 ${formatCount(result.ignored.toLong())}개 제외${securityMessage}${androidAdsMessage} · ${formatCount((result.bytes / 1024).toLong())}KB$signedStatus")
                    filterUpdateButton?.text = "필터 목록 업데이트"
                    filterUpdateButton?.isEnabled = true
                    homeFilterUpdateButton?.text = "필터 목록 업데이트"
                    homeFilterUpdateButton?.isEnabled = true
                    securityFilterSwitch?.isEnabled = true
                    androidAdsFilterSwitch?.isEnabled = true
                    securityFilterCheckBox?.isEnabled = true
                    androidAdsFilterCheckBox?.isEnabled = true
                }
            } catch (e: Exception) {
                android.util.Log.e("Guardian", "Base filter update failed: ${SafeFailureSummary.codeFor(e)}; causeTypes=${SafeFailureSummary.diagnosticTypeChain(e)}")
                filterUpdateRunning.set(false)
                getSharedPreferences(GuardianVpnService.PREFS, MODE_PRIVATE).edit()
                    .putString(FilterListManager.KEY_LAST_ERROR, SafeFailureSummary.codeFor(e)).apply()
                runOnUiThread {
                    val cacheMessage = if (hadPreviousMainCache) {
                        "이전 정상 필터를 계속 사용합니다."
                    } else {
                        "앱 내 기본 DNS 규칙으로 보호를 시작할 수 있지만, 추가 광고·추적 필터는 다운로드 후 적용됩니다."
                    }
                    setFilterUpdateStatus("업데이트 실패: ${SafeFailureSummary.describe(e)} · $cacheMessage")
                    filterUpdateButton?.text = "다시 시도"
                    filterUpdateButton?.isEnabled = true
                    homeFilterUpdateButton?.text = "다시 시도"
                    homeFilterUpdateButton?.isEnabled = true
                    securityFilterSwitch?.isEnabled = true
                    androidAdsFilterSwitch?.isEnabled = true
                    securityFilterCheckBox?.isEnabled = true
                    androidAdsFilterCheckBox?.isEnabled = true
                }
            }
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
                val bundled = assets.open(BundledFilterRules.ASSET_NAME).bufferedReader().use(BundledFilterRules::parse)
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
                ) unavailable.add("악성코드·피싱")
                if (prefs.getBoolean(FilterListManager.KEY_ANDROID_ADS_ENABLED, true) &&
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
                false to "앱에 포함된 기본 DNS 규칙 파일을 읽지 못했습니다. 앱 업데이트 후에도 계속되면 진단 정보를 확인해 주세요. (${ProtectionDiagnostics.exceptionTypeChain(error)})"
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
                stale.isNotEmpty() -> "제외 적용 실패 또는 미설치 앱 ${formatCount(stale.size.toLong())}개 · 적용 ${formatCount(applied.size.toLong())}/${formatCount(requested.size.toLong())}"
                active && requested != applied -> "제외 적용 확인 필요 · 적용 ${applied.size}/${requested.size}"
                active -> "앱별 보호 제외 적용 완료 · ${formatCount(applied.size.toLong())}개"
                else -> "제외 앱 ${formatCount(requested.size.toLong())}개 저장됨 · 보호 연결 시 적용"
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
                active -> "보호 중지"
                compatibilityPaused -> "보호 완전 중지"
                recoveryPending -> "보호 복구 중"
                staleSession -> "다시 연결"
                else -> "보호 시작"
            }
            // The main protection control is a real toggle: while the tunnel is
            // active it remains tappable and stops protection instead of looking
            // disabled. Only suppress taps while an automatic recovery is running.
            startButton?.isEnabled = !recoveryPending
            startButton?.background = shape(
                if (active || compatibilityPaused) panel2 else accent, 28
            )
            startButton?.alpha = if (recoveryPending) 0.58f else 1f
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
        statsText?.text = "질의 ${formatCount(prefs.getLong(GuardianVpnService.KEY_DNS_QUERIES, 0L))} · 차단 ${formatCount(prefs.getLong(GuardianVpnService.KEY_DNS_BLOCKED, 0L))} · 전달 ${formatCount(prefs.getLong(GuardianVpnService.KEY_DNS_FORWARDED, 0L))} · 실패 ${formatCount(prefs.getLong(GuardianVpnService.KEY_DNS_FAILED, 0L))} · 무시 ${formatCount(prefs.getLong(GuardianVpnService.KEY_DNS_IGNORED, 0L))}"
        val totalQueries = prefs.getLong(GuardianVpnService.KEY_DNS_QUERIES, 0L)
        val blockedQueries = prefs.getLong(GuardianVpnService.KEY_DNS_BLOCKED, 0L)
        val blockRate = if (totalQueries > 0L) blockedQueries * 100.0 / totalQueries else 0.0
        blockRateValue?.text = String.format(Locale.getDefault(), "%.1f%%", blockRate)
        blockedCountValue?.text = String.format(Locale.getDefault(), "%,d", blockedQueries)
        queryCountValue?.text = String.format(Locale.getDefault(), "%,d", totalQueries)
        val categoryCounts = longArrayOf(
            prefs.getLong(GuardianVpnService.KEY_DNS_AD_BLOCKED, 0L),
            prefs.getLong(GuardianVpnService.KEY_DNS_TRACKER_BLOCKED, 0L),
            prefs.getLong(GuardianVpnService.KEY_DNS_ANALYTICS_BLOCKED, 0L),
            prefs.getLong(GuardianVpnService.KEY_DNS_TELEMETRY_BLOCKED, 0L),
            prefs.getLong(GuardianVpnService.KEY_DNS_FINGERPRINTING_BLOCKED, 0L),
            prefs.getLong(GuardianVpnService.KEY_DNS_SOCIAL_BLOCKED, 0L)
        ).map { it.coerceAtLeast(0L) }.toLongArray()
        val unclassifiedCount = (blockedQueries - categoryCounts.sum()).coerceAtLeast(0L)
        val displayCounts = categoryCounts + unclassifiedCount
        dnsCategoryValueViews.forEachIndexed { index, view ->
            view.text = String.format(Locale.getDefault(), "%,d", displayCounts.getOrElse(index) { 0L })
        }
        savedDataValue?.text = estimatedSavedDataLabel(blockedQueries)
        activityChart?.update(displayCounts + prefs.getLong(GuardianVpnService.KEY_DNS_FORWARDED, 0L).coerceAtLeast(0L))
        val recentDns = prefs.getString(GuardianVpnService.KEY_DNS_RECENT, null)
        recentText?.text = recentDns ?: "아직 기록된 DNS 활동이 없습니다."
        blockedDomainSummaryText?.text = DnsActivitySummary.recentBlockedDomains(recentDns)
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
                rulesFeedback?.text = "${label}은 최대 ${formatCount(MAX_USER_RULES.toLong())}개까지 등록할 수 있습니다."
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

    private fun shouldRunAutomaticSettingsUpdateCheck(channel: String, intervalMillis: Long): Boolean {
        val lastCheck = getSharedPreferences(UPDATE_CHECK_THROTTLE_PREFS, MODE_PRIVATE)
            .getLong("last_settings_check_$channel", 0L)
        return GuardianAutoUpdateCheckPolicy.shouldCheck(
            lastCheckAtMillis = lastCheck,
            nowMillis = System.currentTimeMillis(),
            intervalMillis = intervalMillis
        )
    }

    private fun postSettingsUpdateCheck(
        channel: String,
        intervalMillis: Long,
        checkButton: Button,
        updateStatus: TextView
    ) {
        checkButton.post {
            if (!checkButton.isEnabled) return@post
            if (shouldRunAutomaticSettingsUpdateCheck(channel, intervalMillis)) {
                checkButton.performClick()
            } else {
                updateStatus.text = "최근 업데이트를 확인했습니다. 아래 버튼으로 지금 다시 확인할 수 있습니다."
            }
        }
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
        // Unchecked selection boxes must remain clearly visible on dark cards.
        toggle.buttonTintList = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(accent, Color.WHITE)
        )
    }

    private fun darkSpinnerAdapter(items: List<String>): ArrayAdapter<String> =
        object : ArrayAdapter<String>(this, android.R.layout.simple_spinner_item, items) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                return (super.getView(position, convertView, parent) as TextView).apply {
                    setTextColor(white)
                    textSize = 13f
                    setPadding(dp(12), dp(9), dp(12), dp(9))
                    background = shape(panel2, 10)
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

    private fun formatCount(value: Long): String =
        String.format(Locale.getDefault(), "%,d", value.coerceAtLeast(0L))

    private fun estimatedSavedDataLabel(blockedQueries: Long): String {
        val bytes = blockedQueries.coerceAtLeast(0L).toDouble() * 24.0 * 1024.0
        return if (bytes >= 1024.0 * 1024.0) {
            String.format(Locale.getDefault(), "약 %.2f MB", bytes / (1024.0 * 1024.0))
        } else {
            String.format(Locale.getDefault(), "약 %.0f KB", bytes / 1024.0)
        }
    }

    private inner class ActivityStatsChart : View(this@MainActivity) {
        private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = white
            textSize = dp(11).toFloat()
            typeface = Typeface.DEFAULT
        }
        private val labels = arrayOf("광고", "추적", "분석", "텔레메트리", "핑거프린팅", "소셜", "미분류·기존", "정상 전달")
        private val colors = intArrayOf(
            Color.rgb(255, 166, 94), Color.rgb(116, 167, 255), Color.rgb(113, 205, 170),
            Color.rgb(184, 150, 255), Color.rgb(238, 146, 190), Color.rgb(106, 190, 210),
            muted, muted
        )
        private var values = LongArray(labels.size)

        fun update(nextValues: LongArray) {
            values = LongArray(labels.size) { index -> nextValues.getOrElse(index) { 0L }.coerceAtLeast(0L) }
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val maxValue = values.maxOrNull()?.coerceAtLeast(1L) ?: 1L
            val labelWidth = dp(92).toFloat()
            val rightPadding = dp(38).toFloat()
            val barWidth = (width - labelWidth - rightPadding).coerceAtLeast(dp(20).toFloat())
            val rowHeight = height / values.size.toFloat()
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
        background = shape(panel2, 13)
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
        private const val MAX_USER_RULES = 1000
        private const val KEY_APP_INVENTORY_DISCLOSURE_ACCEPTED = "app_inventory_disclosure_accepted_v1"
        private const val STATE_CURRENT_TAB = "guardian.ui.current_tab"
        private const val STATE_TAB_BACK_STACK = "guardian.ui.tab_back_stack"
        private const val UI_STATE_PREFS = "guardian_ui_state"
        private const val PREF_LAST_SELECTED_TAB = "last_selected_tab"
        private const val STATE_FOCUS_LICENSE_ACTIVATION = "guardian.ui.focus_license_activation"
        private const val STATE_SCROLL_Y = "guardian.ui.scroll_y"
        private const val STATE_INLINE_RULES_EDITOR_EXPANDED = "guardian.ui.inline_rules_editor_expanded"
        private const val STATE_INLINE_BLOCK_RULES_DRAFT = "guardian.ui.inline_block_rules_draft"
        private const val STATE_INLINE_ALLOW_RULES_DRAFT = "guardian.ui.inline_allow_rules_draft"
    }
}

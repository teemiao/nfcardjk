package com.example.nfc

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class NfcHardwareState {
    UNSUPPORTED,
    DISABLED,
    READY
}

data class NfcHardwareCapabilities(
    val hasNfcHardware: Boolean = false,
    val isNfcEnabled: Boolean = false,
    val hasHceSupport: Boolean = false,
    val hasHceFelicaSupport: Boolean = false
)

/**
 * 统一管理 Android 设备的 NFC 扫描、探测、硬件状态监听与 Intent 标签解析。
 *
 * 特性：
 * - 优先使用 [NfcAdapter.enableReaderMode] 进行全协议主动轮询（ISO 14443-A/B、FeliCa、ISO 15693、Barcode），
 *   并在不支持或受限的设备上自动回退到前台调度（Foreground Dispatch）。
 * - 自动监听系统 NFC 开关状态变更广播（[NfcAdapter.ACTION_ADAPTER_STATE_CHANGED]）。
 * - 内置短时间同卡防抖机制，避免 ReaderMode 与 Intent 同时回调导致重复触发。
 * - 实现 [DefaultLifecycleObserver]，可直接绑定 Activity 生命周期自动启停扫描。
 */
class NfcManager(
    private val activity: Activity,
    private val onTagDetected: (Tag) -> Unit,
    private val onHardwareStateChanged: ((NfcHardwareState, NfcHardwareCapabilities) -> Unit)? = null
) : DefaultLifecycleObserver {

    private val appContext: Context = activity.applicationContext
    private val nfcAdapter: NfcAdapter? = NfcAdapter.getDefaultAdapter(activity)

    private val _hardwareState = MutableStateFlow(NfcHardwareState.UNSUPPORTED)
    val hardwareState: StateFlow<NfcHardwareState> = _hardwareState.asStateFlow()

    private val _capabilities = MutableStateFlow(NfcHardwareCapabilities())
    val capabilities: StateFlow<NfcHardwareCapabilities> = _capabilities.asStateFlow()

    private val _isScanningActive = MutableStateFlow(false)
    val isScanningActive: StateFlow<Boolean> = _isScanningActive.asStateFlow()

    private var isReceiverRegistered = false
    private var usingForegroundDispatchFallback = false
    private var skipNdefCheck = false

    private var lastTagUidHex: String? = null
    private var lastTagElapsedMs: Long = 0L

    private val readerCallback = NfcAdapter.ReaderCallback { tag ->
        dispatchTagIfNotDuplicate(tag)
    }

    private val adapterStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == NfcAdapter.ACTION_ADAPTER_STATE_CHANGED) {
                refreshHardwareState()
                if (_hardwareState.value == NfcHardwareState.READY) {
                    startScanning()
                } else {
                    stopScanning()
                }
            }
        }
    }

    init {
        refreshHardwareState()
    }

    override fun onResume(owner: LifecycleOwner) {
        registerStateReceiver()
        refreshHardwareState()
        if (_hardwareState.value == NfcHardwareState.READY) {
            startScanning()
        }
    }

    override fun onPause(owner: LifecycleOwner) {
        stopScanning()
        unregisterStateReceiver()
    }

    /**
     * 刷新设备 NFC 硬件与系统开关状态及 HCE 能力。
     */
    fun refreshHardwareState() {
        val pm = appContext.packageManager
        val hasNfc = nfcAdapter != null || pm.hasSystemFeature(PackageManager.FEATURE_NFC)
        val isEnabled = nfcAdapter?.isEnabled == true
        val hasHce = pm.hasSystemFeature(PackageManager.FEATURE_NFC_HOST_CARD_EMULATION)
        val hasHceF = pm.hasSystemFeature(PackageManager.FEATURE_NFC_HOST_CARD_EMULATION_NFCF)

        val caps = NfcHardwareCapabilities(
            hasNfcHardware = hasNfc,
            isNfcEnabled = isEnabled,
            hasHceSupport = hasHce,
            hasHceFelicaSupport = hasHceF
        )
        val state = when {
            !hasNfc || nfcAdapter == null -> NfcHardwareState.UNSUPPORTED
            !isEnabled -> NfcHardwareState.DISABLED
            else -> NfcHardwareState.READY
        }

        _capabilities.value = caps
        _hardwareState.value = state
        onHardwareStateChanged?.invoke(state, caps)
    }

    /**
     * 在 MIFARE 原始读写或 APDU 调试模式下开启跳过系统 NDEF 探测，降低延迟并避免干扰芯片状态。
     */
    fun setSkipNdefCheck(skip: Boolean) {
        if (skipNdefCheck == skip) return
        skipNdefCheck = skip
        if (_isScanningActive.value && !usingForegroundDispatchFallback && _hardwareState.value == NfcHardwareState.READY) {
            startScanning()
        }
    }

    /**
     * 开启 NFC 前台主动扫描（Reader Mode 优先，异常时自动降级为 Foreground Dispatch）。
     */
    fun startScanning() {
        val adapter = nfcAdapter ?: return
        if (!adapter.isEnabled) {
            _isScanningActive.value = false
            return
        }

        var readerFlags = NfcAdapter.FLAG_READER_NFC_A or
            NfcAdapter.FLAG_READER_NFC_B or
            NfcAdapter.FLAG_READER_NFC_F or
            NfcAdapter.FLAG_READER_NFC_V or
            NfcAdapter.FLAG_READER_NFC_BARCODE
        if (skipNdefCheck) {
            readerFlags = readerFlags or NfcAdapter.FLAG_READER_SKIP_NDEF_CHECK
        }

        // 适度延长在场检测间隔，避免 ISO-DEP 智能卡执行多条 APDU 时被提前断开
        val extras = Bundle().apply {
            putInt(NfcAdapter.EXTRA_READER_PRESENCE_CHECK_DELAY, PRESENCE_CHECK_DELAY_MS)
        }

        try {
            adapter.enableReaderMode(activity, readerCallback, readerFlags, extras)
            usingForegroundDispatchFallback = false
            _isScanningActive.value = true
        } catch (_: Exception) {
            enableForegroundDispatchFallback(adapter)
        }
    }

    /**
     * 停止 NFC 扫描监听，释放底层射频轮询资源。
     */
    fun stopScanning() {
        val adapter = nfcAdapter ?: return
        try {
            if (usingForegroundDispatchFallback) {
                adapter.disableForegroundDispatch(activity)
            } else {
                adapter.disableReaderMode(activity)
            }
        } catch (_: Exception) {
        } finally {
            usingForegroundDispatchFallback = false
            _isScanningActive.value = false
        }
    }

    /**
     * 解析由系统派发给 Activity（[Activity.onCreate] 或 [Activity.onNewIntent]）的 NFC Intent。
     * @return 如果成功解析并派发了有效 [Tag] 则返回 true。
     */
    fun handleIntent(intent: Intent?): Boolean {
        val action = intent?.action ?: return false
        if (action != NfcAdapter.ACTION_NDEF_DISCOVERED &&
            action != NfcAdapter.ACTION_TECH_DISCOVERED &&
            action != NfcAdapter.ACTION_TAG_DISCOVERED
        ) {
            return false
        }

        val tag: Tag? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(NfcAdapter.EXTRA_TAG, Tag::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(NfcAdapter.EXTRA_TAG)
        }

        return if (tag != null) {
            dispatchTagIfNotDuplicate(tag)
            true
        } else {
            false
        }
    }

    /**
     * 跳转到系统 NFC 设置页面，若部分厂商机型未提供独立入口则回退到系统设置首页。
     */
    fun openNfcSettings() {
        try {
            activity.startActivity(Intent(Settings.ACTION_NFC_SETTINGS))
        } catch (_: Exception) {
            try {
                activity.startActivity(Intent(Settings.ACTION_SETTINGS))
            } catch (_: Exception) {
            }
        }
    }

    private fun enableForegroundDispatchFallback(adapter: NfcAdapter) {
        try {
            val intent = Intent(activity, activity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            val pendingFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            } else {
                PendingIntent.FLAG_UPDATE_CURRENT
            }
            val pendingIntent = PendingIntent.getActivity(activity, 0, intent, pendingFlags)
            adapter.enableForegroundDispatch(activity, pendingIntent, null, null)
            usingForegroundDispatchFallback = true
            _isScanningActive.value = true
        } catch (_: Exception) {
            usingForegroundDispatchFallback = false
            _isScanningActive.value = false
        }
    }

    private fun dispatchTagIfNotDuplicate(tag: Tag) {
        val now = SystemClock.elapsedRealtime()
        val uidHex = tag.id?.let { HexUtils.toHex(it) } ?: ""

        synchronized(this) {
            if (uidHex.isNotEmpty() &&
                uidHex == lastTagUidHex &&
                (now - lastTagElapsedMs) < DUPLICATE_TAG_DEBOUNCE_MS
            ) {
                return
            }
            lastTagUidHex = uidHex
            lastTagElapsedMs = now
        }

        triggerDetectionHaptic()
        onTagDetected(tag)
    }

    private fun registerStateReceiver() {
        if (isReceiverRegistered) return
        try {
            val filter = IntentFilter(NfcAdapter.ACTION_ADAPTER_STATE_CHANGED)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                activity.registerReceiver(adapterStateReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                activity.registerReceiver(adapterStateReceiver, filter)
            }
            isReceiverRegistered = true
        } catch (_: Exception) {
            isReceiverRegistered = false
        }
    }

    private fun unregisterStateReceiver() {
        if (!isReceiverRegistered) return
        try {
            activity.unregisterReceiver(adapterStateReceiver)
        } catch (_: IllegalArgumentException) {
        } finally {
            isReceiverRegistered = false
        }
    }

    private fun triggerDetectionHaptic() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val manager = appContext.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                manager?.defaultVibrator?.vibrate(
                    VibrationEffect.createOneShot(HAPTIC_DURATION_MS, VibrationEffect.DEFAULT_AMPLITUDE)
                )
            } else {
                @Suppress("DEPRECATION")
                val vibrator = appContext.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vibrator?.vibrate(
                        VibrationEffect.createOneShot(HAPTIC_DURATION_MS, VibrationEffect.DEFAULT_AMPLITUDE)
                    )
                } else {
                    @Suppress("DEPRECATION")
                    vibrator?.vibrate(HAPTIC_DURATION_MS)
                }
            }
        } catch (_: Exception) {
        }
    }

    companion object {
        private const val PRESENCE_CHECK_DELAY_MS = 250
        private const val DUPLICATE_TAG_DEBOUNCE_MS = 650L
        private const val HAPTIC_DURATION_MS = 45L
    }
}

package app.vulora

import android.app.Application
import android.Manifest
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Intent
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.net.Uri
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.Modifier
import androidx.core.view.WindowCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.crypto.AEADBadTagException

class LedgerViewModel(app: Application) : AndroidViewModel(app) {
    private val ledger = (app as VuloraApplication).ledger
    private val prefs = (app as VuloraApplication).display
    var options by mutableStateOf(DisplayOption.entries.filter(prefs::enabled).toSet())
        private set
    fun change(option: DisplayOption, enabled: Boolean) {
        prefs.update(option, enabled)
        options = if (enabled) options + option else options - option
    }
    val payees = ledger.dao.payees()
    fun forget(rule: PayeeRule) = run("已移除收款方规则") { ledger.dao.forgetParty(rule.party) }
    var lastEdit by mutableStateOf<BatchChange?>(null)
        private set
    var celebration by mutableStateOf(0)
        private set
    fun applyBatch(change: BatchChange, done: () -> Unit) = run("已整理 " + change.before.size + " 笔", {
        lastEdit = change
        if (DisplayOption.TAIL in options) celebration++
        done()
    }) { ledger.applyBatch(change) }
    fun undoBatch() {
        val edit = lastEdit ?: return
        run("已撤销批量整理", { lastEdit = null }) { ledger.applyBatch(edit.reverse()) }
    }
    fun finishBatch() { lastEdit = null }
    val billsDao = ledger.billsDao
    val wallets = ledger.dao.wallets()
    val entries = ledger.dao.entries()
    val inbox = ledger.dao.inbox()
    val reversibleEntries = ledger.dao.reversibleEntries()
    val rules = ledger.dao.rules()
    val backups = Backups(app, ledger)
    private val appUpdates = AppUpdates(app)
    private val updatePrefs = app.getSharedPreferences("update_check", Application.MODE_PRIVATE)
    val messages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var release by mutableStateOf<AppRelease?>(null)
        private set
    var checkingUpdate by mutableStateOf(false)
        private set
    var downloadingUpdate by mutableStateOf(false)
        private set
    var updateMessage by mutableStateOf<String?>(null)
        private set

    fun checkUpdate(manual: Boolean) {
        if (checkingUpdate || downloadingUpdate || (!manual && release != null)) return
        val now = System.currentTimeMillis()
        val lastAttempt = updatePrefs.getLong("last_attempt", 0)
        if (!manual && now - lastAttempt in 0 until 6L * 60 * 60 * 1000) return
        updatePrefs.edit().putLong("last_attempt", now).apply()
        checkingUpdate = true
        updateMessage = null
        viewModelScope.launch {
            try {
                release = withContext(Dispatchers.IO) { appUpdates.check() }
                if (manual && release == null) message("已是最新版本")
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (manual) message(updateFailure(error, "检查更新失败，可点「在 GitHub 查看新版」下载。"))
            } finally {
                checkingUpdate = false
            }
        }
    }

    fun dismissUpdate() {
        if (!downloadingUpdate) {
            release = null
            updateMessage = null
        }
    }

    fun updateNotice(value: String) { updateMessage = value }

    fun downloadUpdate(launchInstaller: (Intent) -> Unit) {
        val selected = release ?: return
        if (downloadingUpdate) return
        downloadingUpdate = true
        updateMessage = null
        viewModelScope.launch {
            try {
                val installer = withContext(Dispatchers.IO) { appUpdates.prepareInstall(selected) }
                launchInstaller(installer)
                release = null
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                updateMessage = updateFailure(error, "无法打开安装程序，请重试或前往 GitHub 下载。")
            } finally {
                downloadingUpdate = false
            }
        }
    }

    private fun updateFailure(error: Exception, fallback: String) =
        error.message?.takeIf { message -> message.any { it in '\u4e00'..'\u9fff' } } ?: fallback

    fun clearError() { error = null }
    fun message(value: String) { messages.tryEmit(value) }

    fun save(wallet: Wallet, done: () -> Unit) = run("账户已保存", done) { ledger.saveWallet(wallet) }
    fun save(entry: Entry, pending: List<String>, rememberPayee: Boolean = false, done: () -> Unit) =
        run("流水已保存", done) { ledger.post(entry, pending, rememberPayee) }
    fun delete(wallet: Wallet, done: () -> Unit) = run("账户已删除", done) { ledger.deleteWallet(wallet) }
    fun delete(entry: Entry, done: () -> Unit) = run("流水已删除", done) { ledger.dao.deleteEntry(entry.id) }
    fun undoAutomatic(entry: Entry, done: () -> Unit) =
        run("已撤销入账，通知已回到待确认", done) { ledger.undoAutomatic(entry.id) }
    fun ignore(item: InboxItem, alreadyRecorded: Boolean = false) =
        run(if (alreadyRecorded) "已保留原流水，未重复入账" else "通知已忽略") { ledger.dao.handle(item.id) }
    fun save(rule: SourceRule, done: () -> Unit) = run("通知规则已保存", done) { ledger.saveRule(rule) }
    fun calibrate(wallet: Wallet, target: Long, done: () -> Unit) =
        run("余额已校准", done) { ledger.calibrate(wallet, target) }

    fun run(success: String, done: () -> Unit = {}, block: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { block() }
                done()
                message(success)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = when {
                    e is AEADBadTagException -> "密码不正确，或备份文件已损坏。"
                    e is android.database.sqlite.SQLiteConstraintException -> "账户名称已存在，或数据仍被流水使用。"
                    e.message?.any { it in '\u4e00'..'\u9fff' } == true -> e.message
                    else -> "操作未完成。请检查输入或文件格式。"
                }
            } finally {
                busy = false
            }
        }
    }
}

class MainActivity : ComponentActivity() {
    private data class BackupRequest(val importing: Boolean, val format: BackupFormat, val secret: CharArray)

    private val model: LedgerViewModel by viewModels()
    private val prefs by lazy { getSharedPreferences("vulora", MODE_PRIVATE) }
    private var darkModePreference by mutableStateOf<Boolean?>(null)
    private var foxTheme by mutableStateOf(false)
    private var locked by mutableStateOf(false)
    private var lockEnabled by mutableStateOf(false)
    private var notificationAccess by mutableStateOf(false)
    private var alertsEnabled by mutableStateOf(false)
    private val alertPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        refreshAlerts()
    }
    private val installPermission = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (packageManager.canRequestPackageInstalls()) {
            if (!lockEnabled) model.downloadUpdate(::startActivity)
            else model.updateNotice("安装权限已开启。解锁后可继续下载安装。")
        } else model.updateNotice("开启系统的「允许来自此来源」后，即可安装新版。")
    }
    private var authenticating by mutableStateOf(false)
    private var authError by mutableStateOf("")
    private var cancellation: CancellationSignal? = null
    private var backupRequest: BackupRequest? = null
    private val backupPicker = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val request = backupRequest
        backupRequest = null
        val uri = result.data?.data.takeIf { result.resultCode == RESULT_OK }
        if (request != null && uri != null && !model.busy) {
            model.run(if (request.importing) "已恢复账本" else "已导出备份") {
                try {
                    if (request.importing) model.backups.import(uri, request.format, request.secret)
                    else model.backups.export(uri, request.format, request.secret)
                } finally {
                    request.secret.fill('\u0000')
                }
            }
        } else {
            request?.secret?.fill('\u0000')
            if (uri != null) model.message("请返回设置并重新选择文件。")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        darkModePreference = if (prefs.contains("dark_mode")) prefs.getBoolean("dark_mode", false) else null
        foxTheme = prefs.getBoolean("fox_theme", false)
        lockEnabled = prefs.getBoolean("biometric", false)
        locked = lockEnabled
        updateProtection()
        setContent {
            val systemDark = isSystemInDarkTheme()
            val useDark = foxTheme || (darkModePreference ?: systemDark)
            SideEffect {
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !useDark
                    isAppearanceLightNavigationBars = !useDark
                }
            }
            ThemeReveal(useDark, systemDark, { desired ->
                darkModePreference = desired
                prefs.edit().apply {
                    if (desired == null) remove("dark_mode") else putBoolean("dark_mode", desired)
                }.apply()
            }) { requestTheme ->
                VuloraTheme(useDark, foxTheme) {
                    if (locked) {
                        LockedPage(authenticating, authError) { authenticate { locked = false } }
                    } else {
                        VuloraApp(
                            model = model,
                            notificationAccess = notificationAccess,
                            requestNotifications = {
                                runCatching { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
                                    .onFailure { model.message("无法打开系统通知权限设置。") }
                            },
                            alertsEnabled = alertsEnabled,
                            requestAlerts = ::manageAlerts,
                            lockEnabled = lockEnabled,
                            darkMode = useDark,
                            darkModePreference = darkModePreference,
                            changeTheme = requestTheme,
                            foxTheme = foxTheme,
                            changeFoxTheme = { enabled ->
                                foxTheme = enabled
                                prefs.edit().putBoolean("fox_theme", enabled).apply()
                            },
                            backup = ::requestBackup,
                            changeLock = { desired ->
                                authenticate {
                                    lockEnabled = desired
                                    prefs.edit().putBoolean("biometric", desired).apply()
                                    updateProtection()
                                    model.message(if (desired) "应用锁已开启" else "应用锁已关闭")
                                }
                            }
                        )
                        model.release?.let { update ->
                            VuloraDialog(
                                onDismissRequest = model::dismissUpdate,
                                title = "vulora ${update.version} 可更新",
                                text = {
                                    Column {
                                        Text("系统会提示覆盖安装，现有账户和记账记录会保留。")
                                        model.updateMessage?.let { Muted(it) }
                                        if (model.downloadingUpdate) LinearProgressIndicator(Modifier.fillMaxWidth())
                                    }
                                },
                                confirmButton = {
                                    MotionButton(onClick = ::requestUpdate, enabled = !model.downloadingUpdate) {
                                        Text(if (model.downloadingUpdate) "正在下载…" else "下载并安装")
                                    }
                                },
                                dismissButton = {
                                    TextButton(onClick = model::dismissUpdate, enabled = !model.downloadingUpdate) {
                                        Text("稍后")
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    private fun updateProtection() {
        if (lockEnabled) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    override fun onResume() {
        super.onResume()
        model.checkUpdate(manual = false)
        val manager = getSystemService(NotificationManager::class.java)
        notificationAccess = manager.isNotificationListenerAccessGranted(ComponentName(this, BankNotificationService::class.java))
        if (notificationAccess) BankNotificationService.reconnect(this)
        refreshAlerts()
    }

    private fun requestUpdate() {
        if (packageManager.canRequestPackageInstalls()) {
            model.downloadUpdate(::startActivity)
        } else {
            val settings = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName"))
            runCatching { installPermission.launch(settings) }
                .onFailure { model.updateNotice("无法打开安装权限设置，可在 GitHub 下载。") }
        }
    }

    private fun refreshAlerts() {
        val manager = transactionAlertChannel(this)
        alertsEnabled = manager.areNotificationsEnabled() &&
            manager.getNotificationChannel(transactionChannelId)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    private fun manageAlerts() {
        val permissionRequested = prefs.getBoolean("asked_post_notifications", false)
        if (!alertsEnabled && Build.VERSION.SDK_INT >= 33 &&
            (!permissionRequested || shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS))) {
            prefs.edit().putBoolean("asked_post_notifications", true).apply()
            alertPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        val settings = Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            .putExtra(Settings.EXTRA_CHANNEL_ID, transactionChannelId)
        val appSettings = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
        runCatching { startActivity(if (alertsEnabled) settings else appSettings) }
            .onFailure { model.message("无法打开记账提醒设置。") }
    }

    override fun onStop() {
        super.onStop()
        if (lockEnabled && !isChangingConfigurations) locked = true
    }

    override fun onDestroy() {
        cancellation?.cancel()
        backupRequest?.secret?.fill('\u0000')
        super.onDestroy()
    }

    private fun requestBackup(importing: Boolean, format: BackupFormat, secret: CharArray) {
        backupRequest?.secret?.fill('\u0000')
        backupRequest = BackupRequest(importing, format, secret)
        val intent = Intent(if (importing) Intent.ACTION_OPEN_DOCUMENT else Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType(if (importing) "*/*" else format.mime)
        if (!importing) intent.putExtra(Intent.EXTRA_TITLE, "vulora-${today()}.${format.extension}")
        runCatching { backupPicker.launch(intent) }.onFailure {
            backupRequest = null
            secret.fill('\u0000')
            model.message("无法打开系统文件选择器。")
        }
    }

    private fun authenticate(success: () -> Unit) {
        if (authenticating) return
        val authenticators = BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL
        val manager = getSystemService(BiometricManager::class.java)
        if (manager.canAuthenticate(authenticators) != BiometricManager.BIOMETRIC_SUCCESS) {
            val text = "请先在系统设置中设定屏幕锁或录入生物识别。"
            if (locked) authError = text else model.message(text)
            return
        }
        authenticating = true
        authError = ""
        val signal = CancellationSignal().also { cancellation = it }
        BiometricPrompt.Builder(this)
            .setTitle("解锁 vulora")
            .setSubtitle("使用生物识别或手机屏幕锁")
            .setAllowedAuthenticators(authenticators)
            .build()
            .authenticate(signal, mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    authenticating = false
                    cancellation = null
                    success()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    authenticating = false
                    cancellation = null
                    if (locked) authError = errString.toString()
                }
            })
    }
}

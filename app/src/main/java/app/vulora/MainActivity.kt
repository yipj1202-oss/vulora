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
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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
    val wallets = ledger.dao.wallets()
    val entries = ledger.dao.entries()
    val inbox = ledger.dao.inbox()
    val rules = ledger.dao.rules()
    val backups = Backups(app, ledger)
    val messages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    fun clearError() { error = null }
    fun message(value: String) { messages.tryEmit(value) }

    fun save(wallet: Wallet, done: () -> Unit) = run("账户已保存", done) { ledger.saveWallet(wallet) }
    fun save(entry: Entry, pending: List<String>, done: () -> Unit) =
        run("流水已保存", done) { ledger.post(entry, pending) }
    fun delete(wallet: Wallet, done: () -> Unit) = run("账户已删除", done) { ledger.deleteWallet(wallet) }
    fun delete(entry: Entry, done: () -> Unit) = run("流水已删除", done) { ledger.dao.deleteEntry(entry.id) }
    fun ignore(item: InboxItem) = run("通知已忽略") { ledger.dao.handle(item.id) }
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
    private var locked by mutableStateOf(false)
    private var lockEnabled by mutableStateOf(false)
    private var notificationAccess by mutableStateOf(false)
    private var alertsEnabled by mutableStateOf(false)
    private val alertPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        refreshAlerts()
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
        lockEnabled = prefs.getBoolean("biometric", false)
        locked = lockEnabled
        updateProtection()
        setContent {
            VuloraTheme {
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
        val manager = getSystemService(NotificationManager::class.java)
        notificationAccess = manager.isNotificationListenerAccessGranted(ComponentName(this, BankNotificationService::class.java))
        if (notificationAccess) BankNotificationService.reconnect(this)
        refreshAlerts()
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

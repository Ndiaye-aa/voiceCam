package dev.ndiaye.voicecam.system.shizuku

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.IBinder
import dev.ndiaye.voicecam.domain.log.VcLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku

/** Situação do Shizuku, para a tela de diagnóstico. */
data class ShizukuStatus(
    val binderAlive: Boolean = false,
    val permissionGranted: Boolean = false,
    val serviceBound: Boolean = false,
) {
    val ready: Boolean get() = binderAlive && permissionGranted && serviceBound
}

/**
 * [ShellExecutor] sobre o Shizuku: acompanha o binder (ouvintes de recebido/morto),
 * a permissão e o UserService [PrivilegedShellService].
 */
class ShizukuShell(private val context: Context) : ShellExecutor {

    private val _status = MutableStateFlow(ShizukuStatus())
    val status: StateFlow<ShizukuStatus> = _status.asStateFlow()

    private val _available = MutableStateFlow(false)
    override val available: StateFlow<Boolean> = _available.asStateFlow()

    @Volatile private var service: IPrivilegedShell? = null

    private val args = Shizuku.UserServiceArgs(
        ComponentName(context.packageName, PrivilegedShellService::class.java.name),
    )
        .daemon(false)
        .processNameSuffix("shell")
        .debuggable(true)
        .version(USER_SERVICE_VERSION)

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            if (binder != null && binder.pingBinder()) {
                service = IPrivilegedShell.Stub.asInterface(binder)
                VcLog.i(TAG, "UserService conectado")
            }
            update()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            service = null
            VcLog.w(TAG, "UserService desconectado")
            update()
        }
    }

    private val onBinderReceived = Shizuku.OnBinderReceivedListener {
        VcLog.i(TAG, "binder do Shizuku recebido")
        update()
        if (hasPermission()) bind()
    }

    private val onBinderDead = Shizuku.OnBinderDeadListener {
        VcLog.w(TAG, "binder do Shizuku morreu")
        service = null
        update()
    }

    private val onPermission = Shizuku.OnRequestPermissionResultListener { code, result ->
        if (code == PERMISSION_CODE && result == PackageManager.PERMISSION_GRANTED) bind()
        update()
    }

    fun start() {
        Shizuku.addBinderReceivedListenerSticky(onBinderReceived)
        Shizuku.addBinderDeadListener(onBinderDead)
        Shizuku.addRequestPermissionResultListener(onPermission)
    }

    fun stop() {
        Shizuku.removeBinderReceivedListener(onBinderReceived)
        Shizuku.removeBinderDeadListener(onBinderDead)
        Shizuku.removeRequestPermissionResultListener(onPermission)
        runCatching { if (Shizuku.pingBinder()) Shizuku.unbindUserService(args, connection, false) }
    }

    /** Pede a permissão do Shizuku (abre o diálogo do Shizuku). */
    fun requestPermission() {
        if (!Shizuku.pingBinder()) return
        if (hasPermission()) bind() else Shizuku.requestPermission(PERMISSION_CODE)
    }

    override suspend fun exec(vararg command: String): ShellResult = withContext(Dispatchers.IO) {
        val s = service ?: error("Shizuku indisponível")
        val raw = s.exec(arrayOf(*command))
        val code = raw.substringBefore('\n').toIntOrNull() ?: -1
        ShellResult(code, raw.substringAfter('\n', ""))
    }

    private fun bind() {
        runCatching { Shizuku.bindUserService(args, connection) }
            .onFailure { VcLog.e(TAG, "bindUserService falhou", it) }
    }

    private fun hasPermission(): Boolean = runCatching {
        Shizuku.pingBinder() && !Shizuku.isPreV11() &&
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)

    private fun update() {
        val alive = Shizuku.pingBinder()
        val st = ShizukuStatus(
            binderAlive = alive,
            permissionGranted = alive && hasPermission(),
            serviceBound = alive && service?.asBinder()?.pingBinder() == true,
        )
        _status.value = st
        _available.value = st.ready
    }

    private companion object {
        const val TAG = "ShizukuShell"
        const val PERMISSION_CODE = 4711
        const val USER_SERVICE_VERSION = 1
    }
}

/**
 * Marca pendente em SharedPreferences com `commit()` (síncrono e durável),
 * nunca `apply()`: a marca precisa estar em disco ANTES de desativar o microfone.
 */
class SharedPrefsPendingRestoreStore(context: Context) : PendingRestoreStore {
    private val prefs: SharedPreferences =
        context.createDeviceProtectedStorageContext().getSharedPreferences("camera_mic_gate", Context.MODE_PRIVATE)

    override fun read(): String? = prefs.getString(KEY, null)

    override fun write(originalMode: String) {
        check(prefs.edit().putString(KEY, originalMode).commit()) { "falha ao gravar a marca pendente" }
    }

    override fun clear() {
        check(prefs.edit().remove(KEY).commit()) { "falha ao apagar a marca pendente" }
    }

    private companion object {
        const val KEY = "pending_restore_original_mode"
    }
}

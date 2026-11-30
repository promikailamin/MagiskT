/**
 * ViewModel for the home screen.
 *
 * Determines the Magisk installation state (LOADING / INVALID / OUTDATED / UP_TO_DATE),
 * runs an environment check via shell, and offers actions for links, uninstall, and
 * Magisk installation navigation. The safety notice visibility is backed by [Config].
 */
package pro.magisk.ui.home

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.core.net.toUri
import androidx.databinding.Bindable
import pro.magisk.BR
import pro.magisk.R
import pro.magisk.arch.ActivityExecutor
import pro.magisk.arch.AsyncLoadViewModel
import pro.magisk.arch.ContextExecutor
import pro.magisk.arch.UIActivity
import pro.magisk.arch.ViewEvent
import pro.magisk.core.AppContext
import pro.magisk.core.BuildConfig
import pro.magisk.core.Config
import pro.magisk.core.Info
import pro.magisk.core.ktx.await
import pro.magisk.core.ktx.toast
import pro.magisk.core.update.AppUpdater
import pro.magisk.core.utils.asText
import pro.magisk.databinding.bindExtra
import pro.magisk.databinding.set
import pro.magisk.dialog.EnvFixDialog
import pro.magisk.dialog.UninstallDialog
import com.topjohnwu.superuser.Shell
import pro.magisk.core.R as CoreR

/** ViewModel for the home tab — Magisk version/status and actions. */
class HomeViewModel : AsyncLoadViewModel() {

    enum class State {
        LOADING, INVALID, OUTDATED, UP_TO_DATE
    }

    val extraBindings = bindExtra {
        it.put(BR.viewModel, this)
    }
    val magiskTitleBarrierIds =
        intArrayOf(R.id.home_magisk_icon, R.id.home_magisk_title, R.id.home_magisk_button)
    @get:Bindable
    var isNoticeVisible = Config.safetyNotice
        set(value) = set(value, field, { field = it }, BR.noticeVisible)

    @get:Bindable
    var updateAvailable = false
        private set(value) = set(value, field, { field = it }, BR.updateAvailable)

    @get:Bindable
    var updateStatus = ""
        private set(value) = set(value, field, { field = it }, BR.updateStatus)

    @get:Bindable
    var updateShortDescription = ""
        private set(value) = set(value, field, { field = it }, BR.updateShortDescription)

    val magiskState
        get() = when {
            Info.isRooted && Info.env.isUnsupported -> State.OUTDATED
            !Info.env.isActive -> State.INVALID
            Info.env.versionCode < BuildConfig.APP_VERSION_CODE -> State.OUTDATED
            // Native binaries older than the commit-hash feature report no hash.
            // They are treated as outdated so the home card offers an update.
            Info.isRooted && !Info.env.matchesCommit(BuildConfig.BUILD_COMMIT) -> State.OUTDATED
            else -> State.UP_TO_DATE
        }

    val magiskInstalledVersion
        get() = Info.env.run {
            if (isActive)
                ("$versionString ($versionCode)" + if (isDebug) " (D)" else "").asText()
            else
                CoreR.string.not_available.asText()
        }

    val magiskNativeCommit
        get() = Info.env.run {
            when {
                !isActive -> AppContext.getString(CoreR.string.not_available)
                commit.isBlank() -> AppContext.getString(CoreR.string.home_native_legacy)
                else -> commit
            }
        }

    override suspend fun doLoadWork() {
        ensureEnv()
        checkForUpdates()
    }

    fun onLinkPressed(link: String) = object : ViewEvent(), ContextExecutor {
        override fun invoke(context: Context) {
            val intent = Intent(Intent.ACTION_VIEW, link.toUri())
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                context.startActivity(intent)
            } catch (e: ActivityNotFoundException) {
                context.toast(CoreR.string.open_link_failed_toast, Toast.LENGTH_SHORT)
            }
        }
    }.publish()

    fun onDeletePressed() = UninstallDialog().show()

    fun onMagiskPressed() = withExternalRW {
        HomeFragmentDirections.actionHomeFragmentToInstallFragment().navigate()
    }

    fun hideNotice() {
        Config.safetyNotice = false
        isNoticeVisible = false
    }

    /** Checks the rolling release matching this APK's channel. */
    private suspend fun checkForUpdates() {
        val info = AppUpdater.checkForUpdate(AppContext) ?: return
        val channel = AppContext.getString(
            if (info.channel == AppUpdater.CHANNEL_TEST)
                CoreR.string.update_channel_test
            else
                CoreR.string.update_channel_main
        )
        updateStatus = AppContext.getString(
            CoreR.string.update_available_summary,
            channel,
            info.commit,
            BuildConfig.BUILD_COMMIT
        )
        updateShortDescription = info.shortDescription
        updateAvailable = true
    }

    /** Opens the full release-notes screen for the pending update. */
    fun onUpdateCardPressed() {
        HomeFragmentDirections.actionHomeFragmentToReleaseNotesFragment().navigate()
    }

    private var checkedEnv = false

    /** Runs `env_check` via shell; shows [EnvFixDialog] on non-zero exit. */
    private suspend fun ensureEnv() {
        if (magiskState == State.INVALID || checkedEnv) return
        val cmd = "env_check ${Info.env.versionString} ${Info.env.versionCode}"
        val code = Shell.cmd(cmd).await().code
        if (code != 0) {
            EnvFixDialog(this, code).show()
        }
        checkedEnv = true
    }

    val showTest = false
    fun onTestPressed() = object : ViewEvent(), ActivityExecutor {
        override fun invoke(activity: UIActivity<*>) {
            /* Entry point to trigger test events within the app */
        }
    }.publish()
}

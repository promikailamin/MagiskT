/**
 * ViewModel for the full release-notes screen.
 *
 * Fetches the newest release for the installed channel, renders its long
 * description as Markdown, and exposes the download/install state used by the
 * update button. The same screen is opened from the home update card and from
 * the settings entry, so it always reads the current release instead of relying
 * on a value passed through navigation arguments.
 */
package pro.magisk.ui.release

import android.Manifest.permission.REQUEST_INSTALL_PACKAGES
import android.annotation.SuppressLint
import android.os.Build
import android.text.Spanned
import android.text.SpannedString
import androidx.databinding.Bindable
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import pro.magisk.BR
import pro.magisk.arch.AsyncLoadViewModel
import pro.magisk.core.AppContext
import pro.magisk.core.di.ServiceLocator
import pro.magisk.core.update.AppUpdater
import pro.magisk.core.update.InstallResult
import pro.magisk.core.update.UpdateInfo
import pro.magisk.databinding.set
import pro.magisk.events.SnackbarEvent
import timber.log.Timber
import pro.magisk.core.R as CoreR

/** ViewModel backing the release-notes fragment. */
class ReleaseNotesViewModel : AsyncLoadViewModel() {

    @get:Bindable
    var loading = true
        private set(value) = set(value, field, { field = it }, BR.loading)

    @get:Bindable
    var releaseFound = false
        private set(value) = set(value, field, { field = it }, BR.releaseFound)

    @get:Bindable
    var updateAvailable = false
        private set(value) = set(value, field, { field = it }, BR.updateAvailable)

    @get:Bindable
    var isLatest = false
        private set(value) = set(value, field, { field = it }, BR.latest)

    @get:Bindable
    var shortDescription = ""
        private set(value) = set(value, field, { field = it }, BR.shortDescription)

    @get:Bindable
    var meta = ""
        private set(value) = set(value, field, { field = it }, BR.meta)

    @get:Bindable
    var releaseNotes: Spanned = SpannedString("")
        private set(value) = set(value, field, { field = it }, BR.releaseNotes)

    @get:Bindable
    var status = ""
        private set(value) = set(value, field, { field = it }, BR.status)

    @get:Bindable
    var updating = false
        private set(value) = set(value, field, { field = it }, BR.updating)

    @get:Bindable
    var updateProgress = 0
        private set(value) = set(value, field, { field = it }, BR.updateProgress)

    private var pendingUpdate: UpdateInfo? = null

    override suspend fun doLoadWork() {
        loading = true
        val release = AppUpdater.fetchRelease(AppContext)
        pendingUpdate = release
        if (release == null) {
            releaseFound = false
            updateAvailable = false
            isLatest = false
            shortDescription = ""
            meta = ""
            releaseNotes = SpannedString("")
            status = ""
            loading = false
            return
        }

        releaseFound = true
        updateAvailable = release.updateAvailable && release.canInstall
        isLatest = !release.updateAvailable
        shortDescription = release.shortDescription
        meta = buildMeta(release)
        status = when {
            updateAvailable -> AppContext.getString(CoreR.string.release_notes_update_available)
            release.updateAvailable -> AppContext.getString(CoreR.string.release_notes_no_package)
            else -> ""
        }

        val markdown = release.longDescription.ifBlank { release.shortDescription }
        releaseNotes = withContext(Dispatchers.Default) {
            runCatching { ServiceLocator.markwon.toMarkdown(markdown) }
                .getOrElse { SpannedString(markdown) }
        }
        loading = false
    }

    private fun buildMeta(release: UpdateInfo): String {
        val channel = AppContext.getString(
            if (release.channel == AppUpdater.CHANNEL_TEST)
                CoreR.string.update_channel_test
            else
                CoreR.string.update_channel_main
        )
        val base = AppContext.getString(
            CoreR.string.release_notes_meta, channel, release.commit
        )
        if (release.buildTime.isBlank()) return base
        return base + "\n" + AppContext.getString(
            CoreR.string.release_notes_build_time, release.buildTime
        )
    }

    /** Re-runs the network request when the first load failed. */
    fun retry() {
        if (loading) return
        startLoading()
    }

    /** Downloads the pending update, then installs it through `pm install` or the system installer. */
    @SuppressLint("InlinedApi")
    fun onUpdatePressed() {
        val info = pendingUpdate ?: return
        if (updating || !info.updateAvailable || info.apkUrl.isBlank()) return
        updating = true
        updateProgress = 0
        status = AppContext.getString(CoreR.string.update_downloading, 0)

        viewModelScope.launch {
            try {
                val apk = AppUpdater.download(AppContext, info) { progress ->
                    updateProgress = progress
                    status = AppContext.getString(CoreR.string.update_downloading, progress)
                }
                if (AppUpdater.canInstallSilently()) {
                    installUpdate(apk)
                } else {
                    withPermission(REQUEST_INSTALL_PACKAGES) {
                        val allowed = Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
                            AppContext.packageManager.canRequestPackageInstalls()
                        if (!allowed) {
                            updating = false
                            SnackbarEvent(CoreR.string.install_unknown_denied).publish()
                        } else {
                            viewModelScope.launch { installUpdate(apk) }
                        }
                    }
                }
            } catch (e: Exception) {
                Timber.e(e, "update download failed")
                updating = false
                status = ""
                SnackbarEvent(CoreR.string.update_download_failed).publish()
            }
        }
    }

    private suspend fun installUpdate(apk: java.io.File) {
        try {
            status = AppContext.getString(CoreR.string.update_installing)
            when (AppUpdater.install(AppContext, apk)) {
                InstallResult.INSTALLED -> {
                    status = AppContext.getString(CoreR.string.update_installed)
                    updateAvailable = false
                    isLatest = true
                    pendingUpdate = null
                }
                InstallResult.USER_ACTION_REQUIRED -> {
                    status = AppContext.getString(CoreR.string.update_install_started)
                    updateAvailable = false
                    isLatest = true
                    pendingUpdate = null
                }
                InstallResult.FAILED -> {
                    status = ""
                    SnackbarEvent(CoreR.string.update_install_failed).publish()
                }
            }
        } catch (e: Exception) {
            Timber.e(e, "update install failed")
            status = ""
            SnackbarEvent(CoreR.string.update_install_failed).publish()
        } finally {
            updating = false
        }
    }
}

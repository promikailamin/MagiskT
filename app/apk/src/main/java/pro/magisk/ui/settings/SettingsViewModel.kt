/**
 * ViewModel for the settings screen.
 *
 * Builds the dynamic list of [BaseSettingsItem] objects based on device state
 * (rooted? Zygisk enabled? theme?).
 * Also implements [BaseSettingsItem.Handler] to delegate press/action events.
 */
package pro.magisk.ui.settings

import android.view.View
import android.widget.Toast
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.Observer
import androidx.lifecycle.viewModelScope
import pro.magisk.BR
import pro.magisk.arch.BaseViewModel
import pro.magisk.core.AppContext
import pro.magisk.core.BuildConfig
import pro.magisk.core.Const
import pro.magisk.core.Info
import pro.magisk.core.R
import pro.magisk.core.ktx.activity
import pro.magisk.core.ktx.toast
import pro.magisk.core.utils.LocaleSetting
import pro.magisk.core.utils.RootUtils
import pro.magisk.core.view.qstile.TileEvents
import pro.magisk.databinding.bindExtra
import pro.magisk.events.SnackbarEvent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import com.topjohnwu.superuser.Shell
import com.topjohnwu.superuser.ShellUtils.fastCmd

/** ViewModel that builds and manages the settings item list. */
class SettingsViewModel : BaseViewModel(), BaseSettingsItem.Handler {

    init {
        // The first access to the locale manager parses the app's locale config,
        // which the item list below asks for, so start it off the main thread
        viewModelScope.launch(Dispatchers.IO) { LocaleSetting.instance.appLocale }
    }

    /**
     * The settings list, assembled and value-loaded on a background dispatcher so
     * opening the screen never blocks the main thread. The layout observes it, so
     * the list appears as soon as it is ready and each row fills in as its value
     * arrives.
     */
    private val _items = MutableLiveData<List<BaseSettingsItem>>()
    val items: LiveData<List<BaseSettingsItem>> get() = _items

    val extraBindings = bindExtra {
        it.put(BR.handler, this)
    }

    /** Completes once the list and all of its initial values have been loaded. */
    private val itemsReady = CompletableDeferred<List<BaseSettingsItem>>()

    /** Set when another refresh is requested while one is already running. */
    @Volatile
    private var refreshQueued = false

    private var refreshJob: Job? = null

    private val settingChangedObserver = Observer<Unit> { refreshItems() }

    init {
        // Tiles keep running while another screen is shown, so listen for their
        // changes for the whole lifetime of the ViewModel, not just while the
        // settings view is attached. The event is retained, so a change made
        // before this screen was opened also triggers a refresh below.
        TileEvents.settingChanged.observeForever(settingChangedObserver)

        viewModelScope.launch {
            val list = withContext(Dispatchers.IO) { createItems() }
            _items.value = list
            try {
                loadItemValues(list)
            } finally {
                itemsReady.complete(list)
            }
        }
    }

    /**
     * Loads the value of every item on its own worker thread.
     *
     * Values backed by the shell-backed settings DB or a system setting query take
     * a while to read, so the list is shown right away with placeholders and the
     * real values are filled in as each one arrives.
     */
    private suspend fun loadItemValues(items: List<BaseSettingsItem>) = coroutineScope {
        items.map { item ->
            async(Dispatchers.IO) {
                runCatching { item.loadValue() }
                    .onFailure { Timber.w(it, "failed to load %s", item::class.simpleName) }
                publishValue(item)
            }
        }.awaitAll()
    }

    /** Re-reads the values that may have changed while the screen was not shown. */
    fun refreshItems() {
        refreshQueued = true
        if (refreshJob?.isActive == true) return
        refreshJob = viewModelScope.launch {
            while (refreshQueued) {
                refreshQueued = false
                // An event can arrive while the list is still being built. Waiting
                // for the initial load makes sure it is not dropped.
                val items = itemsReady.await()
                coroutineScope {
                    items.map { item ->
                        async(Dispatchers.IO) {
                            runCatching { item.refresh() }
                                .onFailure {
                                    Timber.w(it, "failed to refresh %s", item::class.simpleName)
                                }
                            publishValue(item)
                        }
                    }.awaitAll()
                }
            }
        }
    }

    /** Hops to the main thread only when the item actually resolved a new value. */
    private suspend fun publishValue(item: BaseSettingsItem) {
        if (!item.pendingNotify) return
        withContext(Dispatchers.Main) { item.onValueLoaded() }
    }

    /** Assembles the settings list based on current device and app state. */
    private fun createItems(): List<BaseSettingsItem> {
        val context = AppContext

        val list = mutableListOf(
            Customization,
            Theme, if (LocaleSetting.useLocaleManager) LanguageSystem else Language,
            App
        )
        list.add(RandNameToggle)
        list.add(LatestRelease)

        if (Info.env.isActive) {
            list.add(Magisk)
            list.addAll(listOf(CleanRam, SystemlessHosts, AppManager))
            if (Info.env.versionCode >= BuildConfig.APP_VERSION_CODE) {
                list.add(SuperuserAccess)
            }
            if (Const.Version.atLeast_24_0()) {
                list.addAll(listOf(Zygisk, DenyList, DenyListConfig))
            }

            list.add(Developer)
            list.addAll(
                listOf(
                    DeveloperOptions, UsbDebugging, UsbSecurityBypass, PlayProtect,
                    FreeformSupport, ForceResizable
                )
            )
            list.add(MountNamespaceMode)
        }

        applyGroupStyles(list)
        return list
    }

    /** Marks each run of non-section items with its card corner treatment. */
    private fun applyGroupStyles(items: List<BaseSettingsItem>) {
        val group = mutableListOf<BaseSettingsItem>()
        fun flush() {
            if (group.isEmpty()) return
            group.first().groupStyle =
                if (group.size == 1) CardGroupStyle.SINGLE else CardGroupStyle.FIRST
            for (i in 1 until group.size - 1) group[i].groupStyle = CardGroupStyle.MIDDLE
            if (group.size > 1) group.last().groupStyle = CardGroupStyle.LAST
            group.clear()
        }
        for (item in items) {
            if (item is BaseSettingsItem.Section) flush() else group.add(item)
        }
        flush()
    }

    override fun onItemPressed(view: View, item: BaseSettingsItem, doAction: () -> Unit) {
        doAction()
    }

    override fun onItemAction(view: View, item: BaseSettingsItem) {
        when (item) {
            Theme -> SettingsFragmentDirections.actionSettingsFragmentToThemeFragment().navigate()
            LanguageSystem -> view.activity.startActivity(LocaleSetting.localeSettingsIntent)
            CleanRam -> clean_ram()
            SystemlessHosts -> createHosts()
            AppManager -> SettingsFragmentDirections.actionSettingsFragmentToAppManagerFragment().navigate()
            LatestRelease -> SettingsFragmentDirections.actionSettingsFragmentToReleaseNotesFragment().navigate()
            DenyListConfig -> SettingsFragmentDirections.actionSettingsFragmentToDenyFragment().navigate()
            Zygisk -> if (Zygisk.mismatch) SnackbarEvent(R.string.reboot_apply_change).publish()
            DenyList -> if (DenyList.mismatch) SnackbarEvent(R.string.reboot_apply_change).publish()
            else -> Unit
        }
    }

    override fun onCleared() {
        TileEvents.settingChanged.removeObserver(settingChangedObserver)
        super.onCleared()
    }

    private fun createHosts() {
        viewModelScope.launch {
            RootUtils.addSystemlessHosts()
            AppContext.toast(R.string.settings_hosts_toast, Toast.LENGTH_SHORT)
        }
    }
    
    private fun clean_ram() {
        viewModelScope.launch(Dispatchers.IO) {
            fastCmd(Shell.getShell(), "sync && echo 3 > /proc/sys/vm/drop_caches")
            withContext(Dispatchers.Main) {
                AppContext.toast("Device ram has been cleaned now!", Toast.LENGTH_SHORT)
            }
        }
    }
}

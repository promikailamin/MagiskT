/**
 * Runtime device / environment information.
 *
 * [init] queries the Magisk daemon and the `app_init` shell helper
 * to populate partition layout, root status, and daemon version.
 * Everything here is populated once at startup and is read-only
 * afterwards (private setters).
 */
package pro.magisk.core

import android.app.KeyguardManager
import android.os.Build
import androidx.lifecycle.MutableLiveData
import pro.magisk.core.ktx.getProperty
import com.topjohnwu.superuser.CallbackList
import com.topjohnwu.superuser.Shell
import com.topjohnwu.superuser.ShellUtils.fastCmd
import com.topjohnwu.superuser.ShellUtils.fastCmdResult
import kotlinx.coroutines.Runnable

object Info {

    /** Whether a rooted shell was obtained. */
    var isRooted = false
    var noDataExec = false
    var patchBootVbmeta = false

    /** Magisk daemon version envelope. */
    @JvmStatic var env = Env()
        private set
    /** System-as-root (SAR) flag. */
    @JvmStatic var isSAR = false
        private set
    var legacySAR = false
        private set
    var isAB = false
        private set
    var slot = ""
        private set
    var isVendorBoot = false
        private set
    @JvmField val isZygiskEnabled = System.getenv("ZYGISK_ENABLED") == "1"
    @JvmField val isDenylistEnforced = System.getenv("DENYLIST_ENFORCED") == "1"
    @JvmStatic val isFDE get() = crypto == "block"
    @JvmStatic var ramdisk = false
        private set
    private var crypto = ""

    /** Detects emulator environments through device property heuristics. */
    val isEmulator =
        Build.DEVICE.contains("vsoc")
            || getProperty("ro.kernel.qemu", "0") == "1"
            || getProperty("ro.boot.qemu", "0") == "1"

    val isDeviceSecure get() =
        AppContext.getSystemService(KeyguardManager::class.java).isDeviceSecure

    /** Snapshot of the running Magisk daemon version. */
    class Env(
        val versionString: String = "",
        val isDebug: Boolean = false,
        code: Int = -1,
        val commit: String = ""
    ) {
        val versionCode = when {
            code < Const.Version.MIN_VERCODE -> -1
            isRooted -> code
            else -> -1
        }
        val isUnsupported = code > 0 && code < Const.Version.MIN_VERCODE
        val isActive = versionCode > 0

        /** Native builds before the commit-hash feature report no hash. */
        val isLegacyBuild = isActive && commit.isBlank()

        /**
         * Whether this native build was produced from the same commit as [other].
         * Older native binaries have no hash, so they are never considered a match.
         */
        fun matchesCommit(other: String): Boolean {
            val native = commit.trim().lowercase()
            val target = other.trim().lowercase()
            if (native.isEmpty() || target.isEmpty()) return false
            if (native == "local" || target == "local") return native == target
            return native == target || native.startsWith(target) || target.startsWith(native)
        }
    }

    private val commitHashRegex = Regex("^[0-9a-fA-F]{7,40}$")

    /** Queries the daemon for its version, native commit hash, and partition metadata. */
    fun init(shell: Shell) {
        if (shell.isRoot) {
            val v = fastCmd(shell, "magisk -v").split(":")
            val nativeCommit = runCatching {
                fastCmd(shell, "magisk --hash")
                    .lineSequence()
                    .map { it.trim() }
                    .firstOrNull { it.matches(commitHashRegex) || it == "local" }
                    .orEmpty()
            }.getOrDefault("")
            env = Env(
                v[0], v.size >= 3 && v[2] == "D",
                runCatching { fastCmd("magisk -V").toInt() }.getOrDefault(-1),
                nativeCommit
            )
            Config.denyList = fastCmdResult(shell, "magisk --denylist status")
        }

        val map = mutableMapOf<String, String>()
        val list = object : CallbackList<String>(Runnable::run) {
            override fun onAddElement(e: String) {
                val split = e.split("=")
                if (split.size >= 2) {
                    map[split[0]] = split[1]
                }
            }
        }
        shell.newJob().add("(app_init)").to(list).exec()

        fun getVar(name: String) = map[name] ?: ""
        fun getBool(name: String) = map[name].toBoolean()

        isSAR = getBool("SYSTEM_AS_ROOT")
        ramdisk = getBool("RAMDISKEXIST")
        isAB = getBool("ISAB")
        patchBootVbmeta = getBool("PATCHVBMETAFLAG")
        crypto = getVar("CRYPTOTYPE")
        slot = getVar("SLOT")
        legacySAR = getBool("LEGACYSAR")
        isVendorBoot = getBool("VENDORBOOT")

        Config.recovery = getBool("RECOVERYMODE")
        Config.keepVerity = getBool("KEEPVERITY")
        Config.keepEnc = getBool("KEEPFORCEENCRYPT")
    }
}

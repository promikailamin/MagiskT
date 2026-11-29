/**
 * Manual service-locator (no DI framework).
 *
 * Owns long-lived singletons — shell-backed MagiskDB DAOs
 * and a pre-configured Markwon instance for rendering Markdown in-app.
 *
 * All properties are lazy so nothing is initialised before
 * it is first needed.
 */
package pro.magisk.core.di

import android.annotation.SuppressLint
import android.content.Context
import android.text.method.LinkMovementMethod
import android.util.TypedValue
import androidx.annotation.AttrRes
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import io.noties.markwon.AbstractMarkwonPlugin
import io.noties.markwon.Markwon
import io.noties.markwon.core.MarkwonTheme
import io.noties.markwon.utils.NoCopySpannableFactory
import pro.magisk.core.AppContext
import pro.magisk.core.data.magiskdb.SettingsDao
import pro.magisk.core.data.magiskdb.StringDao
import pro.magisk.core.ktx.deviceProtectedContext
import pro.magisk.core.repository.LogRepository
import timber.log.Timber

@SuppressLint("StaticFieldLeak")
object ServiceLocator {

    /** Device-protected context – survives reboots. */
    val deContext by lazy {
        Timber.d("ServiceLocator: creating deContext")
        AppContext.deviceProtectedContext
    }

    // ---- Shell-backed MagiskDB DAOs ----
    val settingsDB = SettingsDao().also { Timber.d("ServiceLocator: settingsDB created") }
    val stringDB = StringDao().also { Timber.d("ServiceLocator: stringDB created") }

    // ---- Magisk daemon logs ----
    val logRepo by lazy {
        Timber.d("ServiceLocator: creating logRepo")
        LogRepository()
    }

    // ---- Markdown renderer ----
    val markwon by lazy {
        Timber.d("ServiceLocator: creating markwon")
        createMarkwon(AppContext)
    }
}

private fun resolveThemeColor(context: Context, @AttrRes attr: Int, fallback: Int): Int {
    val value = TypedValue()
    if (!context.theme.resolveAttribute(attr, value, true)) return fallback
    return if (value.resourceId != 0) {
        ContextCompat.getColor(context, value.resourceId)
    } else {
        value.data
    }
}

private fun createMarkwon(context: Context) =
    Markwon.builder(context).usePlugin(object : AbstractMarkwonPlugin() {
        override fun configureTheme(builder: MarkwonTheme.Builder) {
            val accent = resolveThemeColor(context, android.R.attr.colorAccent, 0xFF6750A4.toInt())
            val text = resolveThemeColor(context, android.R.attr.textColorPrimary, 0xFF1C1B1F.toInt())
            val background = resolveThemeColor(context, android.R.attr.colorBackground, 0xFFFFFBFE.toInt())
            val codeBackground = ColorUtils.blendARGB(background, accent, 0.12f)
            val codeBlockBackground = ColorUtils.blendARGB(background, accent, 0.08f)
            val rule = ColorUtils.blendARGB(text, background, 0.65f)

            builder
                .linkColor(accent)
                .codeTextColor(accent)
                .codeBackgroundColor(codeBackground)
                .codeBlockTextColor(text)
                .codeBlockBackgroundColor(codeBlockBackground)
                .codeBlockMargin(12)
                .blockQuoteColor(accent)
                .blockQuoteWidth(4)
                .bulletWidth(8)
                .headingBreakColor(rule)
                .headingBreakHeight(2)
                .thematicBreakColor(rule)
                .thematicBreakHeight(2)
                .headingTextSizeMultipliers(
                    floatArrayOf(1.85f, 1.5f, 1.28f, 1.14f, 1.06f, 1f)
                )
        }
    }).textSetter { textView, spanned, bufferType, onComplete ->
        textView.apply {
            movementMethod = LinkMovementMethod.getInstance()
            setSpannableFactory(NoCopySpannableFactory.getInstance())
            setText(spanned, bufferType)
            onComplete.run()
        }
    }.build()

/**
 * Full release-notes screen.
 *
 * Opened from the compact update card on the home screen and from the settings
 * entry. It shows the short summary, build metadata, the complete Markdown
 * release notes, and an update button when the running APK is not the newest
 * build.
 */
package pro.magisk.ui.release

import pro.magisk.R
import pro.magisk.arch.BaseFragment
import pro.magisk.arch.viewModel
import pro.magisk.databinding.FragmentReleaseNotesMd2Binding
import pro.magisk.core.R as CoreR

/** Fragment that renders the latest release for the installed channel. */
class ReleaseNotesFragment : BaseFragment<FragmentReleaseNotesMd2Binding>() {

    override val layoutRes = R.layout.fragment_release_notes_md2
    override val viewModel by viewModel<ReleaseNotesViewModel>()

    override fun onStart() {
        super.onStart()
        activity?.setTitle(CoreR.string.release_notes_title)
    }
}

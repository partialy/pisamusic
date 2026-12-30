package cn.partialy.pm.ui.widget.batchselection

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.databinding.LayoutPmBatchSelectionBinding
import cn.partialy.pm.ui.insets.PmImeActions
import cn.partialy.pm.ui.navigation.ARG_HOSTED_IN_MAIN_SECONDARY
import cn.partialy.pm.ui.navigation.PmSecondaryPageFragment
import cn.partialy.pm.ui.navigation.findSecondaryPageHost
import cn.partialy.pm.ui.navigation.shouldApplySecondarySystemBarAppearance

internal abstract class PmBatchPageFragment : Fragment(), PmSecondaryPageFragment {
    private var pageBinding: LayoutPmBatchSelectionBinding? = null
    private var controller: PmBatchSelectionController? = null
    protected val binding get() = checkNotNull(pageBinding)
    protected val batchController get() = checkNotNull(controller)
    protected val hasBatchView get() = pageBinding != null && controller != null

    private var isSecondaryForeground = false
    private val secondaryHost
        get() = if (arguments?.getBoolean(ARG_HOSTED_IN_MAIN_SECONDARY) == true) {
            context?.findSecondaryPageHost()
        } else {
            null
        }

    override val suppressSecondaryMiniPlayerOnEntry: Boolean get() = true

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        pageBinding = LayoutPmBatchSelectionBinding.inflate(inflater, container, false)
        return binding.root
    }

    protected fun bindBatchController(config: PmBatchSelectionConfig) {
        controller = PmBatchSelectionController(binding, config).apply {
            attachSystemBars(requireActivity(), applyAppearance = secondaryHost == null)
            setBackListener(::closePage)
        }
    }

    override fun onResume() {
        super.onResume()
        controller?.onResume()
        if (isSecondaryForeground) applyWindowAppearance()
    }

    override fun onSecondaryBackPressed(): Boolean = controller?.closeKeyboardIfOpen() == true

    override fun onSecondaryPageForegroundChanged(isForeground: Boolean) {
        isSecondaryForeground = isForeground
        if (isForeground) {
            applyWindowAppearance()
        } else {
            controller?.dismissOperationsMenu()
            pageBinding?.searchInput?.takeIf { it.hasFocus() }?.let {
                PmImeActions.hide(it, clearFocus = true)
            }
        }
    }

    private fun applyWindowAppearance() {
        if (!shouldApplySecondarySystemBarAppearance(secondaryHost)) return
        val host = activity as? BaseActivity ?: return
        if (!host.isEmbeddedPlayerOpen()) controller?.applyWindowAppearance(host)
    }

    protected fun closePage() {
        pageBinding?.searchInput?.takeIf { it.hasFocus() }?.let {
            PmImeActions.hide(it, clearFocus = true)
        }
        val host = secondaryHost
        if (host != null) {
            host.closeSecondaryPage(this)
        } else {
            activity?.finish()
        }
    }

    override fun onDestroyView() {
        controller?.dispose()
        controller = null
        pageBinding?.batchRecyclerView?.apply {
            clearOnScrollListeners()
            adapter = null
        }
        pageBinding = null
        super.onDestroyView()
    }
}

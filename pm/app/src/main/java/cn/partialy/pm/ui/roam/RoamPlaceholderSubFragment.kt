package cn.partialy.pm.ui.roam

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import cn.partialy.pm.R
import cn.partialy.pm.databinding.FragmentRoamPlaceholderBinding

/**
 * 随听空间 Tab 1（电台）与 Tab 2（榜单）暗调占位页。
 */
class RoamPlaceholderSubFragment : Fragment() {
    enum class Type {
        RADIO,
        RANK,
    }

    private var _binding: FragmentRoamPlaceholderBinding? = null
    private val binding get() = _binding!!

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = FragmentRoamPlaceholderBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val type = arguments?.getString(ARG_TYPE)
            ?.let { raw -> Type.entries.firstOrNull { it.name == raw } }
            ?: Type.RADIO
        when (type) {
            Type.RADIO -> {
                binding.roamPlaceholderIcon.setImageResource(R.drawable.ic_roam_radio_24)
                binding.roamPlaceholderTitle.setText(R.string.roam_placeholder_radio_title)
                binding.roamPlaceholderDesc.setText(R.string.roam_placeholder_radio_desc)
            }
            Type.RANK -> {
                binding.roamPlaceholderIcon.setImageResource(R.drawable.ic_roam_rank_24)
                binding.roamPlaceholderTitle.setText(R.string.roam_placeholder_rank_title)
                binding.roamPlaceholderDesc.setText(R.string.roam_placeholder_rank_desc)
            }
        }
    }

    override fun onDestroyView() {
        _binding = null
        super.onDestroyView()
    }

    companion object {
        private const val ARG_TYPE = "roam_placeholder_type"

        fun newInstance(type: Type): RoamPlaceholderSubFragment =
            RoamPlaceholderSubFragment().apply {
                arguments = Bundle().apply {
                    putString(ARG_TYPE, type.name)
                }
            }
    }
}

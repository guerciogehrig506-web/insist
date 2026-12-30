package com.example.persistence

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.fragment.app.Fragment
import com.example.persistence.databinding.FragmentAggregateBinding
import com.example.persistence.databinding.ViewAggregateToolBinding

class AggregationFragment : Fragment() {
    private var _binding: FragmentAggregateBinding? = null
    private val binding get() = _binding!!

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = FragmentAggregateBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val tools = listOf(
            AggregateTool(
                R.string.aggregate_time,
                R.string.aggregate_time_summary,
                R.drawable.ic_tool_clock,
                TimeScreenActivity::class.java,
            ),
            AggregateTool(
                R.string.aggregate_audio,
                R.string.aggregate_audio_summary,
                R.drawable.ic_tool_audio_reverse,
                AudioReverseActivity::class.java,
            ),
            AggregateTool(
                R.string.aggregate_exchange,
                R.string.aggregate_exchange_summary,
                R.drawable.ic_tool_exchange,
                ExchangeRateActivity::class.java,
            ),
            AggregateTool(
                R.string.aggregate_marquee,
                R.string.aggregate_marquee_summary,
                R.drawable.ic_tool_marquee,
                MarqueeActivity::class.java,
            ),
            AggregateTool(
                R.string.aggregate_qrcode,
                R.string.aggregate_qrcode_summary,
                R.drawable.ic_tool_qrcode,
                QrCodeActivity::class.java,
            ),
        )
        tools.forEachIndexed { index, tool ->
            val item = ViewAggregateToolBinding.bind(binding.aggregateGrid.getChildAt(index))
            item.toolIcon.setImageResource(tool.iconRes)
            item.toolTitle.setText(tool.titleRes)
            item.toolSummary.setText(tool.summaryRes)
            item.root.contentDescription = getString(tool.titleRes)
            item.root.setOnClickListener {
                startActivity(Intent(requireContext(), tool.target))
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // 页面进入：工具网格轻微上移淡入，避免整页生硬出现
        if (_binding == null) return
        val content = binding.root.getChildAt(0) ?: return
        content.playPageEntrance()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    private data class AggregateTool(
        @StringRes val titleRes: Int,
        @StringRes val summaryRes: Int,
        @DrawableRes val iconRes: Int,
        val target: Class<*>,
    )
}

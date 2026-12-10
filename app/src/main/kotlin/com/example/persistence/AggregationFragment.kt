package com.example.persistence

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.fragment.app.Fragment
import com.example.persistence.databinding.FragmentAggregateBinding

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
        val tip = getString(R.string.aggregate_placeholder_tip)
        for (index in 0 until binding.aggregateGrid.childCount) {
            binding.aggregateGrid.getChildAt(index).setOnClickListener {
                Toast.makeText(requireContext(), tip, Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}

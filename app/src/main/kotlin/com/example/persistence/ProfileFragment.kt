package com.example.persistence

import android.app.Activity
import android.content.Intent
import android.graphics.BitmapFactory
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import com.example.persistence.databinding.FragmentProfileBinding
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

class ProfileFragment : Fragment() {
    private var _binding: FragmentProfileBinding? = null
    private val binding get() = _binding!!
    private val profilePreferences by lazy {
        requireContext().getSharedPreferences(PREFERENCES_NAME, android.content.Context.MODE_PRIVATE)
    }
    private val avatarPicker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            avatarCropLauncher.launch(
                Intent(requireContext(), AvatarCropActivity::class.java).setData(uri),
            )
        }
    }
    private val avatarCropLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val bytes = result.data?.getByteArrayExtra(AvatarCropActivity.EXTRA_AVATAR)
            if (bytes != null && _binding != null) saveAvatar(bytes)
        }
    }
    private val settingsLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (_binding == null) return@registerForActivityResult
        if (result.resultCode == Activity.RESULT_OK) {
            val data = result.data
            val navId = data?.getIntExtra(SettingsActivity.EXTRA_NAV, -1) ?: -1
            if (navId == R.id.nav_device) {
                (activity as? MainActivity)?.selectTab(R.id.nav_device)
            }
            if (data?.getBooleanExtra(SettingsActivity.EXTRA_THEME_CHANGED, false) == true) {
                requireActivity().recreate()
                return@registerForActivityResult
            }
        }
        loadProfile()
        updateOverviewStats()
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = FragmentProfileBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        setupOverview()
        setupAvatar()
        loadProfile()
        renderAvatar()
    }

    override fun onResume() {
        super.onResume()
        if (_binding != null) {
            loadProfile()
            updateOverviewStats()
            // 页面进入：资料卡与统计轻微上移淡入
            binding.profileScrollView.getChildAt(0)?.playPageEntrance()
        }
    }

    private fun setupAvatar() {
        binding.avatarCard.setOnClickListener { avatarPicker.launch("image/*") }
    }

    private fun openSettings(expand: String? = null) {
        val intent = Intent(requireContext(), SettingsActivity::class.java)
        if (expand != null) intent.putExtra(SettingsActivity.EXTRA_EXPAND, expand)
        settingsLauncher.launch(intent)
    }

    private fun setupOverview() {
        binding.settingsButton.setOnClickListener { openSettings() }
        // 核心资料直接展示在“我的”页，点击头部即可进入资料编辑入口
        binding.profileHeaderCard.setOnClickListener { openSettings(SettingsActivity.EXPAND_PROFILE) }
        binding.profileHeaderCard.contentDescription = getString(R.string.profile_edit_hint)
        updateOverviewStats()
    }

    private fun updateOverviewStats() {
        val tasks = TaskStore(requireContext()).load()
        // 与「今日」页保持一致：只统计创建时间在明天零点之前的待办，
        // 排除重复任务完成后生成的未来实例，避免显示用户看不到的虚高数字。
        val tomorrow = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            add(Calendar.DAY_OF_YEAR, 1)
        }.timeInMillis
        val visibleTasks = tasks.filter { !it.isHabit && it.createdAt < tomorrow }
        // 「待办」只统计尚未完成的待办，完成后应实时减少
        val openTasks = visibleTasks.count { !it.isCompleted }

        binding.statTasksValue.text = openTasks.toString()
        binding.statHabitsValue.text = tasks.count { it.isHabit }.toString()
        // Statistic 数值：统计所有已完成的非习惯待办，不受上方签到周期影响。
        binding.statCompletedValue.text = tasks.count { !it.isHabit && it.isCompleted }.toString()
        binding.profileBadges.text = getString(R.string.profile_tasks_status, openTasks)
    }

    private fun loadProfile() {
        val nickname = profilePreferences.getString(KEY_NICKNAME, "").orEmpty().trim()
        binding.profileName.text = nickname.ifEmpty { getString(R.string.profile_name_placeholder) }
        binding.avatarInitial.text = nickname.firstOrNull()?.uppercaseChar()?.toString()
            ?: getString(R.string.avatar_placeholder)

        val gender = profilePreferences.getString(KEY_GENDER, "").orEmpty().trim()
        val birthday = profilePreferences.getString(KEY_BIRTHDAY, "").orEmpty().trim()
        val bio = profilePreferences.getString(KEY_BIO, "").orEmpty().trim()
        binding.profileContact.text = bio.ifEmpty {
            resources.getStringArray(R.array.encouragement_quotes).random()
        }

        val meta = buildList {
            if (gender.isNotEmpty()) add(gender)
            if (birthday.isNotEmpty()) {
                add(birthday)
                ageFromBirthday(birthday)?.let { add(getString(R.string.profile_age, it)) }
            }
        }
        binding.profileMeta.text = meta.joinToString(" · ")
        binding.profileMeta.visibility = if (meta.isEmpty()) View.GONE else View.VISIBLE
    }

    /** 由 yyyy-MM-dd 生日计算周岁，格式不合法时返回 null。 */
    private fun ageFromBirthday(birthday: String): Int? {
        val date = runCatching {
            SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).apply { isLenient = false }
                .parse(birthday)
        }.getOrNull() ?: return null
        val birth = Calendar.getInstance().apply { time = date }
        val now = Calendar.getInstance()
        var age = now.get(Calendar.YEAR) - birth.get(Calendar.YEAR)
        if (now.get(Calendar.DAY_OF_YEAR) < birth.get(Calendar.DAY_OF_YEAR)) age--
        return age.takeIf { it in 0..150 }
    }

    private fun saveAvatar(bytes: ByteArray) {
        val file = File(requireContext().filesDir, AVATAR_FILE_NAME)
        runCatching {
            FileOutputStream(file).use { output -> output.write(bytes) }
        }.onSuccess {
            renderAvatar()
            AppAlert.show(binding.root, R.string.avatar_updated)
        }.onFailure {
            AppAlert.show(binding.root, R.string.avatar_update_failed)
        }
    }

    private fun renderAvatar() {
        val file = File(requireContext().filesDir, AVATAR_FILE_NAME)
        val bitmap = if (file.exists()) BitmapFactory.decodeFile(file.absolutePath) else null
        if (bitmap != null) {
            binding.avatarImage.setImageBitmap(bitmap)
            binding.avatarImage.visibility = View.VISIBLE
            binding.avatarInitial.visibility = View.GONE
        } else {
            binding.avatarImage.setImageDrawable(null)
            binding.avatarImage.visibility = View.GONE
            binding.avatarInitial.visibility = View.VISIBLE
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    private companion object {
        const val PREFERENCES_NAME = "user_profile"
        const val AVATAR_FILE_NAME = "avatar.jpg"
        const val KEY_NICKNAME = "nickname"
        const val KEY_GENDER = "gender"
        const val KEY_BIRTHDAY = "birthday"
        const val KEY_BIO = "bio"
    }
}

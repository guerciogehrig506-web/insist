package com.example.persistence

import android.app.DatePickerDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Bundle
import android.text.Html
import android.text.InputType
import android.text.SpannableString
import android.text.SpannableStringBuilder
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.core.content.edit
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import com.example.persistence.databinding.DialogApiKeyBinding
import com.example.persistence.databinding.FragmentAiBinding
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID

class AiFragment : Fragment() {

    private var _binding: FragmentAiBinding? = null
    private val binding get() = _binding!!
    private val chatStore by lazy { AiChatStore(requireContext().applicationContext) }
    private val keyStore by lazy { AiKeyStore(requireContext().applicationContext) }
    private val recordStore by lazy { RecordStore(requireContext().applicationContext) }
    private val contextFactory by lazy { AiContextFactory(requireContext().applicationContext) }
    private val preferences by lazy {
        requireContext().applicationContext.getSharedPreferences(AI_PREFERENCES, Context.MODE_PRIVATE)
    }
    private val generation by lazy { AiGenerationController(chatStore, AiApiClient()) }

    private val selectedProvider: AiProvider
        get() = AiProvider.fromId(preferences.getString(KEY_PROVIDER, null))
    private var updatingProvider = false

    private lateinit var messageAdapter: AiMessageAdapter
    private lateinit var conversationAdapter: AiConversationAdapter
    private var currentConversationId: String? = null
    private var showingChat = false
    private var messageLimit = INITIAL_MESSAGE_LIMIT
    private var updatingDraft = false
    private val scrollPositions = mutableMapOf<String, Pair<Int, Int>>()
    private val messageLimits = mutableMapOf<String, Int>()
    private var chatBackCallback: OnBackPressedCallback? = null
    private var memoTargetEnabled = false
    private var memoTargetConversationId: String? = null
    private var memoTargetId: String? = null
    private var memoSelectionStart = -1
    private var memoSelectionEnd = -1
    private var memoOriginalFullText = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        currentConversationId = savedInstanceState?.getString(STATE_CONVERSATION)
        showingChat = savedInstanceState?.getBoolean(STATE_SHOWING_CHAT) ?: false
        messageLimit = savedInstanceState?.getInt(STATE_MESSAGE_LIMIT) ?: INITIAL_MESSAGE_LIMIT
        val memoState = savedInstanceState ?: arguments
        memoTargetEnabled = memoState?.getBoolean(ARG_MEMO_TARGET_ENABLED) == true
        memoTargetConversationId = savedInstanceState?.getString(STATE_MEMO_TARGET_CONVERSATION)
        memoTargetId = memoState?.getString(ARG_MEMO_ID)
        memoSelectionStart = memoState?.getInt(ARG_MEMO_SELECTION_START, -1) ?: -1
        memoSelectionEnd = memoState?.getInt(ARG_MEMO_SELECTION_END, -1) ?: -1
        memoOriginalFullText = memoState?.getString(ARG_MEMO_FULL_TEXT).orEmpty()
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = FragmentAiBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        setupLists()
        setupHome()
        setupChat()
        generation.listener = object : AiGenerationController.Listener {
            override fun onChatChanged(conversationId: String) {
                if (_binding == null) return
                if (showingChat && currentConversationId == conversationId) {
                    val layout = binding.messageRecycler.layoutManager as LinearLayoutManager
                    val follow = !binding.messageRecycler.canScrollVertically(1) ||
                        layout.findLastVisibleItemPosition() >= messageAdapter.itemCount - 2
                    renderChat(scrollToBottom = follow)
                    markConnectionSucceeded(conversationId)
                } else {
                    refreshHome()
                }
            }
        }

        parentFragmentManager.setFragmentResultListener(
            REQUEST_OPEN_AI,
            viewLifecycleOwner,
        ) { _, request ->
            openRequestedScene(request)
        }

        val initialRequest = arguments?.takeIf {
            savedInstanceState == null && it.containsKey(ARG_SCENE)
        }
        if (initialRequest != null) {
            openRequestedScene(initialRequest)
        } else if (showingChat && currentConversationId?.let(chatStore::getConversation) != null) {
            openConversation(currentConversationId!!, restorePosition = true)
        } else {
            showHome()
        }
        // 读取会触发旧明文 Key 的加密迁移。
        runCatching { keyStore.loadKey(selectedProvider) }
        refreshStatus()
    }

    override fun onResume() {
        super.onResume()
        chatBackCallback?.isEnabled = showingChat
    }

    override fun onPause() {
        chatBackCallback?.isEnabled = false
        super.onPause()
    }

    private fun setupLists() {
        messageAdapter = AiMessageAdapter(requireContext(), ::handleMessageAction)
        binding.messageRecycler.apply {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = messageAdapter
            itemAnimator = null
        }
        conversationAdapter = AiConversationAdapter(
            onOpen = { openConversation(it.id) },
            onManage = ::showConversationMenu,
        )
        binding.recentRecycler.apply {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = conversationAdapter
            itemAnimator = null
        }
    }

    private fun setupHome() {
        binding.apiKeyButton.setOnClickListener { showApiKeyDialog() }
        binding.settingsButton.setOnClickListener { showSettings() }
        binding.newChatButton.setOnClickListener { createAndOpen(AiScene.FREE) }
        binding.modelNameButton.setOnClickListener { showModelPicker() }
        binding.modelProviderGroup.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked || updatingProvider) return@addOnButtonCheckedListener
            val provider = if (checkedId == R.id.providerGptButton) {
                AiProvider.OPENAI
            } else {
                AiProvider.DEEPSEEK
            }
            if (provider == selectedProvider) return@addOnButtonCheckedListener
            preferences.edit { putString(KEY_PROVIDER, provider.id) }
            refreshModelCard()
            refreshStatus()
            toast("已切换到 ${provider.label}")
        }
        refreshModelCard()
        val scenes = AiScene.entries
        val sceneColumns = if (resources.configuration.screenWidthDp < 360) 1 else 2
        binding.sceneGrid.columnCount = sceneColumns
        scenes.forEachIndexed { index, scene ->
            val button = MaterialButton(requireContext()).apply {
                text = "${index + 1}. ${AiScenario.title(scene)}\n${AiScenario.description(scene)}"
                contentDescription = "${AiScenario.title(scene)}。${AiScenario.description(scene)}"
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                isAllCaps = false
                minHeight = dp(92)
                setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14f)
                setPadding(dp(14), dp(10), dp(14), dp(10))
                cornerRadius = dp(20)
                strokeWidth = dp(1)
                strokeColor = android.content.res.ColorStateList.valueOf(
                    MaterialColors.getColor(
                        this,
                        com.google.android.material.R.attr.colorOutlineVariant,
                    ),
                )
                setBackgroundColor(
                    MaterialColors.getColor(
                        this,
                        com.google.android.material.R.attr.colorSurfaceContainerLow,
                    ),
                )
                setTextColor(
                    MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface),
                )
                setOnClickListener { createAndOpen(scene) }
            }
            val params = GridLayout.LayoutParams().apply {
                width = 0
                height = ViewGroup.LayoutParams.WRAP_CONTENT
                columnSpec = GridLayout.spec(index % sceneColumns, 1, 1f)
                setMargins(dp(4), dp(5), dp(4), dp(5))
            }
            binding.sceneGrid.addView(button, params)
        }
    }

    private fun setupChat() {
        chatBackCallback = object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() = showHome()
        }.also {
            requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, it)
        }
        binding.chatBackButton.setOnClickListener { showHome() }
        binding.chatManageButton.setOnClickListener {
            val id = currentConversationId ?: return@setOnClickListener
            val conversation = chatStore.getConversation(id) ?: return@setOnClickListener
            showConversationMenu(conversation, binding.chatManageButton)
        }
        binding.sendButton.setOnClickListener { sendMessage() }
        binding.stopButton.setOnClickListener {
            currentConversationId?.let(generation::stop)
        }
        binding.contextButton.setOnClickListener { showContextDialog() }
        binding.loadEarlierButton.setOnClickListener { loadEarlierMessages() }
        binding.exampleButton.setOnClickListener {
            val conversation = currentConversation() ?: return@setOnClickListener
            binding.messageInput.setText(AiScenario.example(conversation.scene))
            binding.messageInput.setSelection(binding.messageInput.text?.length ?: 0)
            binding.messageInput.requestFocus()
        }
        binding.messageInput.doAfterTextChanged {
            if (!updatingDraft) currentConversationId?.let { id ->
                chatStore.saveDraft(id, it?.toString().orEmpty())
            }
        }
        binding.messageInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                sendMessage()
                true
            } else false
        }
    }

    private fun createAndOpen(scene: AiScene) {
        val conversation = chatStore.createConversation(scene)
        openConversation(conversation.id)
    }

    private fun openRequestedScene(request: Bundle) {
        memoTargetEnabled = request.getBoolean(ARG_MEMO_TARGET_ENABLED)
        memoTargetId = request.getString(ARG_MEMO_ID)
        memoSelectionStart = request.getInt(ARG_MEMO_SELECTION_START, -1)
        memoSelectionEnd = request.getInt(ARG_MEMO_SELECTION_END, -1)
        memoOriginalFullText = request.getString(ARG_MEMO_FULL_TEXT).orEmpty()
        val conversation = chatStore.createConversation(
            scene = AiScenario.scene(request.getString(ARG_SCENE)),
            sourceText = request.getString(ARG_SOURCE_TEXT).orEmpty(),
            contextText = request.getString(ARG_CONTEXT_TEXT).orEmpty(),
        )
        memoTargetConversationId = conversation.id.takeIf { memoTargetEnabled }
        openConversation(conversation.id, restorePosition = false)
    }

    private fun openConversation(id: String, restorePosition: Boolean = true) {
        val conversation = chatStore.getConversation(id) ?: return
        saveScrollPosition()
        val previousId = currentConversationId
        currentConversationId = id
        showingChat = true
        chatBackCallback?.isEnabled = isResumed
        messageLimit = if (previousId == id && restorePosition) {
            messageLimit.coerceAtLeast(INITIAL_MESSAGE_LIMIT)
        } else {
            messageLimits[id] ?: INITIAL_MESSAGE_LIMIT
        }
        binding.homeScroll.visibility = View.GONE
        binding.chatView.visibility = View.VISIBLE
        binding.chatTitle.text = conversation.title
        binding.chatScene.text = AiScenario.title(conversation.scene)
        updatingDraft = true
        val draft = conversation.draft.ifEmpty {
            if (conversation.messages.isEmpty() && conversation.sourceText.isNotBlank()) {
                when (conversation.scene) {
                    AiScene.TASK_BREAKDOWN -> "请拆解这个任务"
                    AiScene.MEMO_POLISH -> "请润色我提供的原文"
                    else -> "请根据提供的主题开始"
                }
            } else ""
        }
        binding.messageInput.setText(draft)
        if (draft != conversation.draft) chatStore.saveDraft(id, draft)
        updatingDraft = false
        binding.messageInput.setSelection(draft.length)
        renderChat()
        updateContextButton(conversation)
        if (restorePosition) {
            val position = scrollPositions[id]
            if (position != null) {
                binding.messageRecycler.post {
                    (binding.messageRecycler.layoutManager as LinearLayoutManager)
                        .scrollToPositionWithOffset(position.first, position.second)
                }
            }
        } else if (messageAdapter.itemCount > 0) {
            binding.messageRecycler.post {
                binding.messageRecycler.scrollToPosition(messageAdapter.itemCount - 1)
            }
        }
    }

    private fun showHome() {
        saveScrollPosition()
        showingChat = false
        chatBackCallback?.isEnabled = false
        if (_binding == null) return
        binding.chatView.visibility = View.GONE
        binding.homeScroll.visibility = View.VISIBLE
        refreshHome()
    }

    private fun refreshHome() {
        if (_binding == null) return
        val conversations = chatStore.listConversations()
        conversationAdapter.submit(conversations)
        binding.recentEmpty.visibility = if (conversations.isEmpty()) View.VISIBLE else View.GONE
        refreshStatus()
    }

    private fun refreshStatus() {
        if (_binding == null) return
        val provider = selectedProvider
        val hasKey = keyStore.hasKey(provider)
        val model = modelFor(provider)
        binding.assistantStatus.text = when {
            generation.activeCount() > 0 -> "请求中 · ${generation.activeCount()} 个会话，可返回继续查看"
            !hasKey -> "未配置 ${provider.label} Key · 配置后即可开始"
            !isOnline() -> "离线 · 本地会话与草稿仍可使用"
            preferences.getBoolean(connectedKey(provider), false) ->
                "已连接 · ${provider.label} · $model"
            else -> "${provider.label} Key 已配置 · 等待首次连接"
        }
        binding.apiKeyButton.text = if (hasKey) "更换 Key" else "配置 Key"
        binding.modelNameButton.text = model
    }

    /** 同步模型卡的选中态与当前模型名称。 */
    private fun refreshModelCard() {
        if (_binding == null) return
        updatingProvider = true
        binding.modelProviderGroup.check(
            if (selectedProvider == AiProvider.OPENAI) {
                R.id.providerGptButton
            } else {
                R.id.providerDeepSeekButton
            },
        )
        updatingProvider = false
        binding.modelNameButton.text = modelFor(selectedProvider)
    }

    private fun modelFor(provider: AiProvider): String {
        val saved = preferences.getString(modelKey(provider), null)
            ?: if (provider == AiProvider.DEEPSEEK) preferences.getString(KEY_MODEL, null) else null
        return saved?.trim()?.takeIf { it.isNotEmpty() } ?: provider.defaultModel
    }

    private fun modelKey(provider: AiProvider) = "model_${provider.id}"

    private fun connectedKey(provider: AiProvider) = "connected_${provider.id}"

    /** 模型选择：内置常用模型，也支持填写自定义模型名。 */
    private fun showModelPicker() {
        val provider = selectedProvider
        val options = provider.models.toMutableList().apply { add(getString(R.string.ai_model_custom)) }
        val currentIndex = provider.models.indexOf(modelFor(provider))
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("${provider.label} 模型")
            .setSingleChoiceItems(options.toTypedArray(), currentIndex) { dialog, which ->
                if (which >= provider.models.size) {
                    dialog.dismiss()
                    showCustomModelDialog(provider)
                } else {
                    saveModel(provider, provider.models[which])
                    dialog.dismiss()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showCustomModelDialog(provider: AiProvider) {
        val input = EditText(requireContext()).apply {
            hint = getString(R.string.ai_model_custom_title)
            setText(modelFor(provider))
            setSelection(text.length)
            maxLines = 1
            setPadding(dp(20), dp(8), dp(20), dp(8))
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("${provider.label} 自定义模型")
            .setView(input)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.save) { _, _ ->
                val name = input.text.toString().trim()
                if (name.isEmpty() || name.length > 80) {
                    toast("请输入有效模型名称")
                } else {
                    saveModel(provider, name)
                }
            }
            .show()
    }

    private fun saveModel(provider: AiProvider, model: String) {
        preferences.edit {
            putString(modelKey(provider), model)
            remove(connectedKey(provider))
        }
        refreshModelCard()
        refreshStatus()
        toast("已切换到 $model")
    }

    private fun renderChat(scrollToBottom: Boolean = false) {
        val conversation = currentConversation() ?: return
        binding.chatTitle.text = conversation.title
        binding.chatScene.text = AiScenario.title(conversation.scene)
        val visibleMessages = conversation.messages.takeLast(messageLimit)
        messageAdapter.submit(visibleMessages, conversation.scene)
        binding.loadEarlierButton.visibility =
            if (conversation.messages.size > visibleMessages.size) View.VISIBLE else View.GONE
        binding.exampleButton.visibility = if (conversation.messages.isEmpty()) View.VISIBLE else View.GONE
        binding.exampleButton.text = "示例：${AiScenario.example(conversation.scene)}"
        val active = generation.isActive(conversation.id)
        binding.sendButton.visibility = if (active) View.GONE else View.VISIBLE
        binding.stopButton.visibility = if (active) View.VISIBLE else View.GONE
        binding.messageInput.hint = if (active) "可继续编辑草稿，生成结束后发送" else "输入消息…"
        if (scrollToBottom && visibleMessages.isNotEmpty()) {
            binding.messageRecycler.post {
                if (_binding != null && messageAdapter.itemCount > 0) {
                    binding.messageRecycler.scrollToPosition(messageAdapter.itemCount - 1)
                }
            }
        }
    }

    private fun sendMessage() {
        val conversation = currentConversation() ?: return
        if (generation.isActive(conversation.id)) return
        val text = binding.messageInput.text?.toString()?.trim().orEmpty()
        if (text.isEmpty()) {
            toast("请输入内容")
            return
        }
        val apiKey = loadApiKeyOrShow() ?: return
        runCatching { contextFactory.build(conversation.contextOptions) }.getOrElse {
            toast(it.message ?: "上下文日期范围无效")
            showContextDialog()
            return
        }
        if (conversation.scene == AiScene.MEMO_POLISH && conversation.sourceText.isBlank()) {
            chatStore.setSourceTextIfBlank(conversation.id, text)
        }
        val request = chatStore.beginRequest(conversation.id, text) ?: return
        updatingDraft = true
        binding.messageInput.setText("")
        updatingDraft = false
        messageLimit = INITIAL_MESSAGE_LIMIT
        val updated = currentConversation() ?: return
        val messages = buildApiMessages(updated, request.second.id)
        val settings = loadModelSettings()
        val provider = selectedProvider
        generation.start(
            conversationId = updated.id,
            userId = request.first.id,
            assistantId = request.second.id,
            messages = messages,
            endpoint = provider.endpoint,
            serviceName = provider.label,
            model = settings.model,
            temperature = settings.temperature,
            maxTokens = settings.maxTokens,
            apiKey = apiKey,
        )
        renderChat(scrollToBottom = true)
    }

    private fun retryMessage(message: AiChatMessage) {
        val conversation = currentConversation() ?: return
        if (generation.isActive(conversation.id)) return
        val apiKey = loadApiKeyOrShow() ?: return
        val user = if (message.role == "user") message else {
            conversation.messages.firstOrNull { it.id == message.parentId && it.role == "user" }
        }
        if (user == null) {
            toast("找不到原始输入，请重新发送")
            return
        }
        val assistant = if (message.role == "assistant") message else {
            conversation.messages.firstOrNull { it.parentId == user.id && it.role == "assistant" }
        }
        val request = chatStore.prepareRetry(conversation.id, user.id, assistant?.id) ?: return
        val updated = currentConversation() ?: return
        val settings = loadModelSettings()
        val provider = selectedProvider
        generation.start(
            conversationId = conversation.id,
            userId = request.first.id,
            assistantId = request.second.id,
            messages = buildApiMessages(updated, request.second.id),
            endpoint = provider.endpoint,
            serviceName = provider.label,
            model = settings.model,
            temperature = settings.temperature,
            maxTokens = settings.maxTokens,
            apiKey = apiKey,
        )
        renderChat(scrollToBottom = true)
    }

    private fun buildApiMessages(
        conversation: AiConversation,
        excludeAssistantId: String,
    ): List<AiApiMessage> {
        val system = StringBuilder(AiScenario.systemPrompt(conversation.scene))
        if (conversation.sourceText.isNotBlank()) {
            system.append("\n\n用户明确提供的原文或任务主题：\n").append(conversation.sourceText)
        }
        if (conversation.providedContext.isNotBlank()) {
            system.append("\n\n用户明确提供的附加上下文：\n").append(conversation.providedContext)
        }
        val local = contextFactory.build(conversation.contextOptions)
        if (local.text.isNotBlank()) system.append("\n\n").append(local.text)
        if (conversation.sourceText.isBlank() && conversation.providedContext.isBlank() && local.count == 0) {
            system.append("\n\n本次未附带本地任务、习惯、备忘或总结，只能根据用户描述回答。")
            if (conversation.scene == AiScene.TODAY_PLAN) system.append("明确说明仅根据描述规划。")
        }
        val history = conversation.messages.filter {
            it.id != excludeAssistantId && it.content.isNotBlank() &&
                it.status != AiMessageStatus.FAILED &&
                (it.role == "user" || it.role == "assistant")
        }.takeLast(MAX_HISTORY_MESSAGES).map { AiApiMessage(it.role, it.content) }
        return listOf(AiApiMessage("system", system.toString())) + history
    }

    private fun handleMessageAction(message: AiChatMessage, action: AiMessageAction) {
        when (action) {
            AiMessageAction.COPY -> copyText("AI 消息", message.content)
            AiMessageAction.COPY_CODE -> {
                val code = extractCodeBlocks(message.content)
                if (code.isBlank()) toast("未找到完整代码块") else copyText("代码", code)
            }
            AiMessageAction.SHARE -> shareText(message.content)
            AiMessageAction.RETRY -> retryMessage(message)
            AiMessageAction.DELETE -> {
                val id = currentConversationId ?: return
                if (generation.isActive(id)) generation.stop(id)
                chatStore.deleteMessage(id, message.id)
                renderChat()
            }
            AiMessageAction.TO_MEMO -> showMemoPreview(message.content)
            AiMessageAction.PREVIEW -> when (currentConversation()?.scene) {
                AiScene.TODAY_PLAN, AiScene.TASK_BREAKDOWN -> showTaskPreview(message)
                AiScene.MEMO_POLISH -> showPolishPreview(message)
                AiScene.REVIEW, AiScene.WEEKLY_REPORT -> showReviewPreview(message)
                else -> Unit
            }
        }
    }

    private fun showConversationMenu(conversation: AiConversation, anchor: View) {
        PopupMenu(requireContext(), anchor).apply {
            menu.add("重命名").setOnMenuItemClickListener {
                showRenameDialog(conversation)
                true
            }
            menu.add(if (conversation.pinned) "取消置顶" else "置顶").setOnMenuItemClickListener {
                chatStore.setPinned(conversation.id, !conversation.pinned)
                if (showingChat) renderChat() else refreshHome()
                true
            }
            menu.add("删除会话").setOnMenuItemClickListener {
                confirmDeleteConversation(conversation)
                true
            }
            show()
        }
    }

    private fun showRenameDialog(conversation: AiConversation) {
        val input = EditText(requireContext()).apply {
            setText(conversation.title)
            setSelection(text.length)
            hint = "会话标题"
            maxLines = 1
            setPadding(dp(20), 0, dp(20), 0)
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("重命名会话")
            .setView(input)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.save) { _, _ ->
                val title = input.text.toString().trim()
                if (title.isEmpty()) toast("标题不能为空") else {
                    chatStore.renameConversation(conversation.id, title)
                    if (showingChat) renderChat() else refreshHome()
                }
            }
            .show()
    }

    private fun confirmDeleteConversation(conversation: AiConversation) {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("删除会话？")
            .setMessage("将删除“${conversation.title}”及其全部 AI 消息，不会影响任务、备忘或总结。此操作不可撤销。")
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton("删除") { _, _ ->
                if (generation.isActive(conversation.id)) generation.stop(conversation.id)
                chatStore.deleteConversation(conversation.id)
                if (currentConversationId == conversation.id) {
                    currentConversationId = null
                    showHome()
                } else refreshHome()
                toast("会话已删除")
            }
            .show()
    }

    private fun loadEarlierMessages() {
        val oldCount = messageAdapter.itemCount
        messageLimit += MESSAGE_PAGE_SIZE
        renderChat()
        val added = messageAdapter.itemCount - oldCount
        if (added > 0) binding.messageRecycler.post {
            binding.messageRecycler.scrollToPosition(added)
        }
    }

    private fun saveScrollPosition() {
        val currentBinding = _binding ?: return
        if (!showingChat) return
        val id = currentConversationId ?: return
        val layout = currentBinding.messageRecycler.layoutManager as? LinearLayoutManager ?: return
        val position = layout.findFirstVisibleItemPosition()
        if (position < 0) return
        val first = layout.findViewByPosition(position)
        scrollPositions[id] = position to
            ((first?.top ?: 0) - currentBinding.messageRecycler.paddingTop)
        messageLimits[id] = messageLimit
    }

    private fun currentConversation(): AiConversation? =
        currentConversationId?.let(chatStore::getConversation)

    private fun updateContextButton(conversation: AiConversation) {
        val local = runCatching { contextFactory.build(conversation.contextOptions) }.getOrNull()
        val provided = if (conversation.providedContext.isBlank()) 0 else 1
        val count = (local?.count ?: 0) + provided
        binding.contextButton.text = if (count == 0) {
            getString(R.string.ai_context_none)
        } else {
            val labels = buildList {
                if (provided > 0) add("外部上下文 1")
                local?.labels?.let(::addAll)
            }
            "本次附带 $count 项 · ${labels.joinToString("、")}（点击修改）"
        }
    }

    private fun showContextDialog() {
        val conversation = currentConversation() ?: return
        val old = conversation.contextOptions
        val today = LocalDate.now()
        val defaultStart = if (conversation.scene == AiScene.WEEKLY_REPORT) today.minusDays(6) else today
        val root = verticalContainer()
        val todayTasks = CheckBox(requireContext()).apply {
            text = "附带今日待办（仅未完成且已到期）"
            isChecked = old.todayTasks
        }
        val todayHabits = CheckBox(requireContext()).apply {
            text = "附带今日未完成习惯"
            isChecked = old.todayHabits
        }
        val range = CheckBox(requireContext()).apply {
            text = "附带日期范围内的完成任务、习惯打卡、总结与心情"
            isChecked = old.rangeEnabled
        }
        val start = dateInput("开始日期", old.rangeStart.ifBlank { defaultStart.toString() })
        val end = dateInput("结束日期", old.rangeEnd.ifBlank { today.toString() })
        val count = TextView(requireContext()).apply {
            setTextColor(MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurfaceVariant))
            setPadding(0, dp(12), 0, 0)
        }
        root.addView(todayTasks)
        root.addView(todayHabits)
        root.addView(range)
        root.addView(start)
        root.addView(end)
        root.addView(count)
        fun options() = AiContextOptions(
            todayTasks = todayTasks.isChecked,
            todayHabits = todayHabits.isChecked,
            rangeEnabled = range.isChecked,
            rangeStart = start.text.toString(),
            rangeEnd = end.text.toString(),
        )
        fun updateCount() {
            count.text = runCatching { contextFactory.build(options()) }.fold(
                onSuccess = { "当前将附带 ${it.count} 项；未勾选的数据不会发送。" },
                onFailure = { it.message ?: "请检查日期范围" },
            )
        }
        listOf(todayTasks, todayHabits, range).forEach {
            it.setOnCheckedChangeListener { _, _ -> updateCount() }
        }
        start.doAfterTextChanged { updateCount() }
        end.doAfterTextChanged { updateCount() }
        updateCount()
        val scroll = ScrollView(requireContext()).apply { addView(root) }
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle("选择发送给 DeepSeek 的上下文")
            .setView(scroll)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton("确认范围", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val selected = options()
                if (selected.rangeEnabled && !validRange(selected.rangeStart, selected.rangeEnd)) {
                    end.error = "请输入有效日期，且开始日期不能晚于结束日期"
                    return@setOnClickListener
                }
                chatStore.updateContextOptions(conversation.id, selected)
                currentConversation()?.let(::updateContextButton)
                toast("上下文范围已更新")
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    private fun dateInput(hint: String, value: String): EditText = EditText(requireContext()).apply {
        this.hint = hint
        setText(value)
        inputType = InputType.TYPE_NULL
        isFocusable = false
        setOnClickListener {
            val date = runCatching { LocalDate.parse(text.toString()) }.getOrDefault(LocalDate.now())
            DatePickerDialog(
                requireContext(),
                { _, year, month, day ->
                    setText(LocalDate.of(year, month + 1, day).toString())
                    clearFocus()
                },
                date.year,
                date.monthValue - 1,
                date.dayOfMonth,
            ).show()
        }
    }

    private fun validRange(start: String, end: String): Boolean {
        val from = runCatching { LocalDate.parse(start) }.getOrNull() ?: return false
        val to = runCatching { LocalDate.parse(end) }.getOrNull() ?: return false
        return from <= to
    }

    private fun showApiKeyDialog() {
        val provider = selectedProvider
        val hasKey = keyStore.hasKey(provider)
        val dialogBinding = DialogApiKeyBinding.inflate(layoutInflater)
        dialogBinding.apiKeyInputLayout.hint = if (hasKey) {
            "输入新的 ${provider.label} API Key"
        } else {
            "${provider.label} API Key"
        }
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(getString(R.string.ai_api_key_title) + " · " + provider.label)
            .setView(dialogBinding.root)
            .setNegativeButton(android.R.string.cancel, null)
            .setNeutralButton("清除 Key", null)
            .setPositiveButton(R.string.save, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val key = dialogBinding.apiKeyInput.text?.toString()?.trim().orEmpty()
                if (key.isEmpty()) {
                    dialogBinding.apiKeyInputLayout.error = "请输入新 Key；如需移除请点“清除 Key”"
                    return@setOnClickListener
                }
                runCatching { keyStore.saveKey(provider, key) }.onSuccess {
                    preferences.edit { remove(connectedKey(provider)) }
                    dialog.dismiss()
                    refreshStatus()
                    toast(R.string.ai_api_key_saved)
                }.onFailure {
                    dialogBinding.apiKeyInputLayout.error = "安全保存失败，请检查系统锁屏与密钥功能"
                }
            }
            dialog.getButton(android.app.AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                keyStore.clearKey(provider)
                preferences.edit { remove(connectedKey(provider)) }
                dialog.dismiss()
                refreshStatus()
                toast("${provider.label} API Key 与加密密文均已清除")
            }
        }
        dialog.show()
    }

    private fun showSettings() {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("AI 设置")
            .setItems(arrayOf("模型与 API Key", "模型参数", "隐私说明", "清空全部会话")) { _, which ->
                when (which) {
                    0 -> showApiKeyDialog()
                    1 -> showModelDialog()
                    2 -> showPrivacyDialog()
                    3 -> confirmClearChats()
                }
            }
            .show()
    }

    private fun showModelDialog() {
        val provider = selectedProvider
        val settings = loadModelSettings()
        val root = verticalContainer()
        val model = plainInput("模型（默认 ${provider.defaultModel}）", settings.model)
        val temperature = plainInput("温度 0.0–2.0", settings.temperature.toString()).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        }
        val maxTokens = plainInput("最大输出 Token（256–8192）", settings.maxTokens.toString()).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        root.addView(model)
        root.addView(temperature)
        root.addView(maxTokens)
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle("${provider.label} 模型参数")
            .setView(root)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.save, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val modelName = model.text.toString().trim()
                val temp = temperature.text.toString().toDoubleOrNull()
                val tokens = maxTokens.text.toString().toIntOrNull()
                when {
                    modelName.isEmpty() || modelName.length > 80 -> model.error = "请输入有效模型名称"
                    temp == null || temp !in 0.0..2.0 -> temperature.error = "温度应在 0.0–2.0 之间"
                    tokens == null || tokens !in 256..8192 -> maxTokens.error = "Token 应在 256–8192 之间"
                    else -> {
                        preferences.edit {
                            putString(modelKey(provider), modelName)
                            putFloat(KEY_TEMPERATURE, temp.toFloat())
                            putInt(KEY_MAX_TOKENS, tokens)
                            remove(connectedKey(provider))
                        }
                        dialog.dismiss()
                        refreshModelCard()
                        refreshStatus()
                        toast("模型参数已保存")
                    }
                }
            }
        }
        dialog.show()
    }

    private fun showPrivacyDialog() {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("AI 隐私说明")
            .setMessage(
                "服务商：DeepSeek 或 GPT（当前为 ${selectedProvider.label}），可在模型设置中切换。\n\n" +
                    "发送内容：你的消息、当前场景 Prompt，以及你明确选择的任务、习惯、日期范围总结或外部上下文。默认不附带任何本地数据；输入区会显示附带条数。加密备忘不会被自动读取。\n\n" +
                    "本地存储：会话、草稿与场景选择以 JSON 保存在应用私有目录。API Key 使用 Android Keystore AES/GCM 加密，不进入 AI 备份。\n\n" +
                    "清除方式：可删除单条消息或会话，也可在 AI 设置中清空全部会话；API Key 弹窗可单独清除 Key。\n\n" +
                    "模型回答可能不准确。任务、备忘与总结只有经过你的预览和明确确认后才会写入。",
            )
            .setPositiveButton("知道了", null)
            .show()
    }

    private fun confirmClearChats() {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("清空全部 AI 会话？")
            .setMessage("所有 AI 会话与草稿将被删除，API Key、任务、备忘和总结不受影响。此操作不可撤销。")
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton("全部清空") { _, _ ->
                chatStore.listConversations().forEach {
                    if (generation.isActive(it.id)) generation.stop(it.id)
                }
                chatStore.clear()
                currentConversationId = null
                showHome()
                toast("AI 会话已清空")
            }
            .show()
    }

    private data class AiModelSettings(
        val model: String,
        val temperature: Double,
        val maxTokens: Int,
    )

    private fun loadModelSettings() = AiModelSettings(
        model = modelFor(selectedProvider),
        temperature = preferences.getFloat(KEY_TEMPERATURE, DEFAULT_TEMPERATURE).toDouble()
            .coerceIn(0.0, 2.0),
        maxTokens = preferences.getInt(KEY_MAX_TOKENS, DEFAULT_MAX_TOKENS).coerceIn(256, 8192),
    )

    private fun loadApiKeyOrShow(): String? {
        val result = runCatching { keyStore.loadKey(selectedProvider) }
        val key = result.getOrNull().orEmpty()
        if (result.isFailure) toast("无法读取加密 Key，请清除后重新配置")
        if (key.isEmpty()) {
            toast("请先填写 ${selectedProvider.label} API Key")
            showApiKeyDialog()
            return null
        }
        return key
    }

    private fun markConnectionSucceeded(conversationId: String) {
        val provider = selectedProvider
        if (preferences.getBoolean(connectedKey(provider), false)) return
        val succeeded = chatStore.getConversation(conversationId)?.messages?.any {
            it.role == "assistant" && it.status == AiMessageStatus.DONE && it.content.isNotBlank()
        } == true
        if (succeeded) preferences.edit { putBoolean(connectedKey(provider), true) }
    }

    private fun isOnline(): Boolean {
        val manager = requireContext().getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val capabilities = manager.getNetworkCapabilities(manager.activeNetwork) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private class TaskEditor(
        val card: View,
        val checked: CheckBox,
        val title: EditText,
        val subtasks: EditText,
        val category: Spinner,
        val priority: Spinner,
        val due: EditText,
        val reminder: EditText,
        var removed: Boolean = false,
    )

    private fun showTaskPreview(message: AiChatMessage) {
        val conversation = currentConversation() ?: return
        val parsed = AiScenario.parseTasks(message.content, conversation.scene)
        if (parsed.tasks.isEmpty()) {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle("暂无可导入任务")
                .setMessage(parsed.warnings.joinToString("\n"))
                .setPositiveButton("知道了", null)
                .show()
            return
        }
        val root = verticalContainer()
        val notices = buildList {
            add("请逐条勾选、编辑或删除。确认前不会修改现有任务；原任务不会被覆盖。")
            if (parsed.droppedEmptyTitles > 0) add("已丢弃 ${parsed.droppedEmptyTitles} 条空标题结果。")
            addAll(parsed.warnings)
        }
        root.addView(TextView(requireContext()).apply { text = notices.joinToString("\n") })
        val editors = mutableListOf<TaskEditor>()
        parsed.tasks.forEach { draft ->
            val card = verticalContainer().apply {
                setBackgroundResource(R.drawable.bg_ai_card)
                setPadding(dp(12), dp(8), dp(12), dp(12))
            }
            val checked = CheckBox(requireContext()).apply {
                text = "导入此任务"
                isChecked = draft.selected
            }
            val title = plainInput("任务标题", draft.title)
            val subtasks = plainInput("子任务（每行一条，可编辑）", draft.subtasks.joinToString("\n")).apply {
                minLines = 2
                gravity = Gravity.TOP
            }
            val category = spinner("分类", listOf("学习", "工作", "生活"), draft.category.ordinal)
            val priority = spinner("优先级", listOf("高", "中", "低"), draft.priority.ordinal)
            val due = plainInput("截止时间（yyyy-MM-dd 或 yyyy-MM-dd HH:mm）", AiScenario.formatDateTime(draft.dueAt))
            val reminder = plainInput("提醒时间（可留空）", AiScenario.formatDateTime(draft.reminderAt))
            val delete = MaterialButton(requireContext()).apply {
                text = "从预览删除"
                setOnClickListener {
                    val editor = editors.firstOrNull { it.card === card } ?: return@setOnClickListener
                    editor.removed = true
                    card.visibility = View.GONE
                }
            }
            listOf<View>(checked, title, subtasks, category, priority, due, reminder, delete)
                .forEach(card::addView)
            root.addView(card)
            editors += TaskEditor(card, checked, title, subtasks, category, priority, due, reminder)
        }
        val scroll = ScrollView(requireContext()).apply { addView(root) }
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle("预览并导入任务")
            .setView(scroll)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton("确认导入", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val now = System.currentTimeMillis()
                var dropped = parsed.droppedEmptyTitles
                var invalidDates = 0
                var invalidBreakdown = false
                val imported = mutableListOf<TaskItem>()
                editors.filter { !it.removed && it.checked.isChecked }.forEach { editor ->
                    val title = editor.title.text.toString().trim().take(120)
                    if (title.isEmpty()) {
                        dropped++
                        return@forEach
                    }
                    val subtaskTitles = editor.subtasks.text.toString().lines().map { it.trim() }
                        .filter { it.isNotEmpty() }
                    if (conversation.scene == AiScene.TASK_BREAKDOWN &&
                        subtaskTitles.size !in 2..8
                    ) {
                        editor.subtasks.error = "任务拆解需保留 2–8 条子任务"
                        invalidBreakdown = true
                        return@forEach
                    }
                    val dueText = editor.due.text.toString().trim()
                    val reminderText = editor.reminder.text.toString().trim()
                    val due = if (dueText.isEmpty()) null else AiScenario.parseDate(dueText, true)
                    val reminder = if (reminderText.isEmpty()) null else AiScenario.parseDate(reminderText)
                    if (dueText.isNotEmpty() && due == null) invalidDates++
                    if (reminderText.isNotEmpty() && reminder == null) invalidDates++
                    val subtasks = subtaskTitles.take(12).map {
                        SubTask(UUID.randomUUID().toString(), it.take(120))
                    }
                    imported += TaskItem(
                        id = UUID.randomUUID().toString(),
                        title = title,
                        createdAt = now + imported.size,
                        reminderAt = reminder,
                        priority = TaskPriority.entries[editor.priority.selectedItemPosition],
                        category = TaskCategory.entries[editor.category.selectedItemPosition],
                        dueAt = due,
                        subtasks = subtasks,
                    )
                }
                if (invalidBreakdown) {
                    toast("请将每个拆解任务的子任务调整为 2–8 条，尚未写入")
                    return@setOnClickListener
                }
                if (imported.isEmpty()) {
                    toast("没有可导入的有效任务，空标题已丢弃")
                    return@setOnClickListener
                }
                val taskStore = TaskStore(requireContext().applicationContext)
                val existing = taskStore.load()
                existing.addAll(imported)
                taskStore.save(existing)
                imported.filter { it.reminderAt != null }.forEach {
                    runCatching { ReminderScheduler.schedule(requireContext(), it) }
                }
                dialog.dismiss()
                val resultMessage = buildString {
                    append("成功导入 ${imported.size} 项任务")
                    if (dropped > 0) append("，丢弃 $dropped 条空标题")
                    if (invalidDates > 0) append("，忽略 $invalidDates 个非法日期")
                }
                val importedIds = imported.mapTo(mutableSetOf()) { it.id }
                val appContext = requireContext().applicationContext
                AppAlert.show(binding.root, resultMessage, R.string.undo) {
                    importedIds.forEach { ReminderScheduler.cancel(appContext, it) }
                    taskStore.save(taskStore.load().filterNot { it.id in importedIds })
                    toast("已撤销本次 AI 任务导入")
                }
            }
        }
        dialog.show()
    }

    private fun showPolishPreview(message: AiChatMessage) {
        val conversation = currentConversation() ?: return
        val original = conversation.sourceText.ifBlank {
            conversation.messages.lastOrNull { it.role == "user" && it.createdAt <= message.createdAt }
                ?.content.orEmpty()
        }
        val root = verticalContainer()
        root.addView(TextView(requireContext()).apply {
            text = "原文（处理范围：${if (conversation.sourceText.isBlank()) "当前用户输入" else "明确提供的全文"}）"
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })
        root.addView(TextView(requireContext()).apply {
            text = original.ifBlank { "无单独原文，本次结果按当前消息生成。" }
            setTextIsSelectable(true)
            setPadding(0, dp(8), 0, dp(16))
        })
        root.addView(TextView(requireContext()).apply { text = "AI 结果（可编辑）" })
        val result = plainInput("AI 结果", message.content).apply {
            minLines = 8
            gravity = Gravity.TOP
        }
        root.addView(result)
        if (memoTargetEnabled && memoTargetConversationId == conversation.id) {
            root.addView(actionView("替换记录备注") {
                updateMemoDraft(result.text.toString(), append = false)
            })
            root.addView(actionView("追加到记录备注") {
                updateMemoDraft(result.text.toString(), append = true)
            })
        }
        val copy = actionView("复制结果") { copyText("润色结果", result.text.toString()) }
        val append = actionView("原文 + 结果追加另存") {
            val combined = listOf(original.trim(), result.text.toString().trim())
                .filter { it.isNotEmpty() }.joinToString("\n\n")
            if (combined.isNotEmpty()) {
                saveMemo(combined, "追加内容已另存为新备忘，原文未被覆盖")
            }
        }
        val memo = actionView("结果转为新备忘") {
            val content = result.text.toString().trim()
            if (content.isEmpty()) toast("内容不能为空") else {
                saveMemo(content)
            }
        }
        root.addView(copy)
        root.addView(append)
        root.addView(memo)
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("原文 / AI 结果预览")
            .setView(ScrollView(requireContext()).apply { addView(root) })
            .setNegativeButton("关闭", null)
            .show()
    }

    private fun updateMemoDraft(rawResult: String, append: Boolean) {
        val result = rawResult.trim()
        if (result.isEmpty()) {
            toast("AI 结果不能为空")
            return
        }
        val targetId = memoTargetId ?: run {
            toast("未找到目标记录")
            return
        }
        val memos = recordStore.loadMemos()
        val memo = memos.firstOrNull { it.id == targetId } ?: run {
            toast("目标记录已删除")
            return
        }
        val previous = memo.content
        memo.content = if (append) {
            listOf(previous.trim(), result).filter { it.isNotEmpty() }.joinToString("\n\n")
        } else {
            result
        }
        memo.updatedAt = System.currentTimeMillis()
        recordStore.saveMemos(memos)
        AppAlert.show(binding.root, "已更新记录备注", R.string.undo) {
            val current = recordStore.loadMemos()
            current.firstOrNull { it.id == targetId }?.let {
                it.content = previous
                recordStore.saveMemos(current)
            }
            toast("已撤销备注修改")
        }
    }

    private fun showReviewPreview(message: AiChatMessage) {
        val conversation = currentConversation() ?: return
        val root = verticalContainer()
        root.addView(TextView(requireContext()).apply {
            text = "保存前可编辑。保存为总结时若日期已有内容，会再次请求确认，不会自动覆盖。"
        })
        val result = plainInput("复盘 / 报告正文", message.content).apply {
            minLines = 10
            gravity = Gravity.TOP
        }
        val defaultDate = conversation.contextOptions.rangeEnd.takeIf {
            runCatching { LocalDate.parse(it) }.isSuccess
        } ?: LocalDate.now().toString()
        val date = plainInput("总结日期（yyyy-MM-dd）", defaultDate)
        root.addView(result)
        root.addView(date)
        root.addView(actionView("复制草稿") { copyText("复盘草稿", result.text.toString()) })
        root.addView(actionView("保存为新备忘") {
            val content = result.text.toString().trim()
            if (content.isEmpty()) toast("内容不能为空") else {
                saveMemo(content)
            }
        })
        root.addView(actionView("保存为每日总结") {
            val dateKey = date.text.toString().trim()
            if (runCatching { LocalDate.parse(dateKey, DateTimeFormatter.ISO_LOCAL_DATE) }.isFailure) {
                date.error = "日期无效，未保存"
                return@actionView
            }
            val content = result.text.toString().trim()
            if (content.isEmpty()) {
                result.error = "内容不能为空"
                return@actionView
            }
            val existing = recordStore.findSummary(dateKey)
            if (existing == null) {
                recordStore.saveSummary(dateKey, content)
                toast("已保存为 $dateKey 的每日总结")
            } else {
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle("该日期已有总结")
                    .setMessage("继续将用当前编辑内容替换 $dateKey 的原总结；也可以取消并保存为新备忘。")
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton("确认替换") { _, _ ->
                        recordStore.saveSummary(dateKey, content, existing.mood)
                        toast("已按确认更新 $dateKey 的总结")
                    }
                    .show()
            }
        })
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(if (conversation.scene == AiScene.REVIEW) "编辑并保存复盘" else "编辑并保存周报")
            .setView(ScrollView(requireContext()).apply { addView(root) })
            .setNegativeButton("关闭", null)
            .show()
    }

    private fun showMemoPreview(content: String) {
        val input = plainInput("备忘正文（保存前可编辑）", content).apply {
            minLines = 8
            gravity = Gravity.TOP
        }
        val root = verticalContainer().apply { addView(input) }
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle("转为新备忘")
            .setView(ScrollView(requireContext()).apply { addView(root) })
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton("保存备忘", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val edited = input.text.toString().trim()
                if (edited.isEmpty()) {
                    input.error = "备忘内容不能为空"
                } else {
                    saveMemo(edited)
                    dialog.dismiss()
                }
            }
        }
        dialog.show()
    }

    private fun saveMemo(content: String, message: String = "已保存为新备忘") {
        val now = System.currentTimeMillis()
        val memo = MemoItem(
            UUID.randomUUID().toString(),
            content.trim(),
            now,
            now,
            title = content.trim().lineSequence().firstOrNull()?.take(40).orEmpty(),
        )
        val memos = recordStore.loadMemos()
        memos.add(0, memo)
        recordStore.saveMemos(memos)
        AppAlert.show(binding.root, message, R.string.undo) {
            val current = recordStore.loadMemos()
            current.removeAll { it.id == memo.id }
            recordStore.saveMemos(current)
            toast("已撤销新建备忘")
        }
    }

    private fun copyText(label: String, content: String) {
        val clipboard = requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(label, content))
        toast("${label}已复制")
    }

    private fun shareText(content: String) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, content)
            putExtra(Intent.EXTRA_SUBJECT, "insist AI 对话")
        }
        startActivity(Intent.createChooser(intent, "分享 AI 消息"))
    }

    private fun verticalContainer() = LinearLayout(requireContext()).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(22), dp(12), dp(22), dp(12))
    }

    private fun plainInput(hint: String, value: String = "") = EditText(requireContext()).apply {
        this.hint = hint
        setText(value)
        setPadding(0, dp(12), 0, dp(12))
        setSelection(text.length)
    }

    private fun spinner(label: String, values: List<String>, selected: Int): Spinner =
        Spinner(requireContext()).apply {
            adapter = ArrayAdapter(requireContext(), android.R.layout.simple_spinner_dropdown_item, values)
            setSelection(selected.coerceIn(values.indices))
            contentDescription = label
        }

    private fun actionView(label: String, action: () -> Unit): View =
        MaterialButton(requireContext()).apply {
            text = label
            isAllCaps = false
            setOnClickListener { action() }
        }

    private fun toast(message: CharSequence) {
        if (_binding != null) AppAlert.show(binding.root, message)
    }

    private fun toast(messageRes: Int) {
        if (_binding != null) AppAlert.show(binding.root, messageRes)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        saveScrollPosition()
        outState.putString(STATE_CONVERSATION, currentConversationId)
        outState.putBoolean(STATE_SHOWING_CHAT, showingChat)
        outState.putInt(STATE_MESSAGE_LIMIT, messageLimit)
        outState.putBoolean(ARG_MEMO_TARGET_ENABLED, memoTargetEnabled)
        outState.putString(STATE_MEMO_TARGET_CONVERSATION, memoTargetConversationId)
        outState.putString(ARG_MEMO_ID, memoTargetId)
        outState.putInt(ARG_MEMO_SELECTION_START, memoSelectionStart)
        outState.putInt(ARG_MEMO_SELECTION_END, memoSelectionEnd)
        outState.putString(ARG_MEMO_FULL_TEXT, memoOriginalFullText)
    }

    override fun onDestroyView() {
        saveScrollPosition()
        generation.listener = null
        super.onDestroyView()
        _binding = null
    }

    override fun onDestroy() {
        generation.close()
        super.onDestroy()
    }

    companion object {
        const val REQUEST_OPEN_AI = "com.example.persistence.action.OPEN_AI"

        fun openRequest(
            scene: AiScene,
            sourceText: String = "",
            contextText: String = "",
            memoTargetEnabled: Boolean = false,
            memoId: String? = null,
            selectionStart: Int = -1,
            selectionEnd: Int = -1,
            memoFullText: String = "",
        ): Bundle = Bundle().apply {
            putString(ARG_SCENE, scene.name)
            putString(ARG_SOURCE_TEXT, sourceText)
            putString(ARG_CONTEXT_TEXT, contextText)
            putBoolean(ARG_MEMO_TARGET_ENABLED, memoTargetEnabled)
            putString(ARG_MEMO_ID, memoId)
            putInt(ARG_MEMO_SELECTION_START, selectionStart)
            putInt(ARG_MEMO_SELECTION_END, selectionEnd)
            putString(ARG_MEMO_FULL_TEXT, memoFullText)
        }

        private const val ARG_SCENE = "ai_scene"
        private const val ARG_SOURCE_TEXT = "ai_source_text"
        private const val ARG_CONTEXT_TEXT = "ai_context_text"
        private const val ARG_MEMO_TARGET_ENABLED = "ai_memo_target_enabled"
        private const val ARG_MEMO_ID = "ai_memo_id"
        private const val ARG_MEMO_SELECTION_START = "ai_memo_selection_start"
        private const val ARG_MEMO_SELECTION_END = "ai_memo_selection_end"
        private const val ARG_MEMO_FULL_TEXT = "ai_memo_full_text"
        private const val STATE_CONVERSATION = "ai_current_conversation"
        private const val STATE_SHOWING_CHAT = "ai_showing_chat"
        private const val STATE_MESSAGE_LIMIT = "ai_message_limit"
        private const val STATE_MEMO_TARGET_CONVERSATION = "ai_memo_target_conversation"
        private const val AI_PREFERENCES = "ai_settings"
        private const val KEY_PROVIDER = "model_provider"
        private const val KEY_MODEL = "model"
        private const val KEY_TEMPERATURE = "temperature"
        private const val KEY_MAX_TOKENS = "max_tokens"
        private const val DEFAULT_TEMPERATURE = 0.7f
        private const val DEFAULT_MAX_TOKENS = 2048
        private const val INITIAL_MESSAGE_LIMIT = 50
        private const val MESSAGE_PAGE_SIZE = 50
        private const val MAX_HISTORY_MESSAGES = 40
    }
}

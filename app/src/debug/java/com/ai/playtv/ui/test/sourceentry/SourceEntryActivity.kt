package com.ai.playtv.ui.test.sourceentry

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.widget.ArrayAdapter
import androidx.lifecycle.ViewModelProvider
import androidx.activity.OnBackPressedCallback
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.ai.playtv.R
import com.ai.playtv.SourcePreviewApplication
import com.ai.playtv.base.ui.loading.OperationLoadingController
import com.ai.playtv.base.ui.KeyboardController
import com.ai.playtv.base.ui.message.MessageController
import com.ai.playtv.databinding.ActivitySourceEntryBinding
import com.ai.playtv.databinding.ViewLibraryShelfBinding
import com.ai.playtv.di.viewModelFactory
import com.ai.playtv.model.bean.domain.library.LibraryCategory
import com.ai.playtv.model.contract.sourceentry.*
import com.ai.playtv.service.homecontent.HomeContentActions
import com.ai.playtv.service.homecontent.HomeContentLibrary
import com.ai.playtv.ui.BaseMviActivity
import com.ai.playtv.ui.test.embybrowse.EmbyBrowseActivity
import com.ai.playtv.ui.test.sourcebrowse.SourceBrowseActivity
import com.ai.playtv.ui.test.tvplayback.TvPlaybackActivity
import com.ai.playtv.ui.test.sourcesearch.SourceSearchActivity
import com.ai.playtv.view.loading.createOperationLoadingController
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter

/**
 * Debug home: top tabs "片库" (library) and "添加来源" (add source), plus search.
 * See docs/feature/source-library.md. The library shows a "by source" row and automatic
 * category shelves; the add-source page takes a repository link (typed, or sent from a phone over
 * the LAN) or an Emby server. The LAN receiver runs only while the repository-link form is visible.
 */
class SourceEntryActivity : BaseMviActivity<ActivitySourceEntryBinding, SourceEntryState, SourceEntryEvent,
    SourceEntryEffect, SourceEntryViewModel>(ActivitySourceEntryBinding::inflate) {
    private enum class HomeTab { LIBRARY, ADD }
    private enum class AddKind { REPOSITORY, EMBY }
    private companion object {
        const val SAVED_TAB = "source_home_tab"
        const val SAVED_KIND = "source_home_add_kind"
        const val SAVED_SOURCE_FOCUS = "source_home_source_focus"
        const val QR_SIZE_PX = 320
    }
    override val viewModelClass = SourceEntryViewModel::class.java
    override fun createViewModelFactory(): ViewModelProvider.Factory = viewModelFactory(viewModelClass) {
        val app = application as SourcePreviewApplication
        SourceEntryViewModel(app.discoveryOwner, app.sourceHistory, app.embyServers, app.embyRepository,
            HomeContentLibrary(app.sourceHistory, app.playbackProgress))
    }
    private lateinit var loading: OperationLoadingController
    private lateinit var messages: MessageController
    private lateinit var keyboard: KeyboardController
    private var imeVisible = false
    private var handledKey: Int? = null
    private var selectedTab = HomeTab.LIBRARY
    private var addKind = AddKind.REPOSITORY
    private var updatingTab = false
    private var resumed = false
    private var lastSourceFocus: String? = null
    private var renderedFirstSource: String? = null
    private val covers: LibraryCoverLoader by lazy { LibraryCoverLoader((application as SourcePreviewApplication).libraryCovers) }
    private var renderedQrUrl: String? = null
    /** The local HTTP address the form is waiting to have confirmed; editing the address resets it. */
    private var embyConfirmFor: String? = null
    private val lanPage: String by lazy { assets.open("lan_source_form.html").bufferedReader().use { it.readText() } }
    private val sourceAdapter = SourceHistoryAdapter(
        onSelect = { card ->
            when (card) {
                is LibrarySourceCard.Repository -> viewModel.onEvent(SourceEntryEvent.OpenHistory(card.row.id))
                is LibrarySourceCard.Emby -> viewModel.onEvent(SourceEntryEvent.OpenEmby(card.row.id))
            }
        },
        onFocused = { lastSourceFocus = it },
    )
    private lateinit var shelves: Map<LibraryCategory, Pair<ViewLibraryShelfBinding, LibraryItemAdapter>>
    private lateinit var repositoryAdapter: ArrayAdapter<String>
    private var repositorySuggestions = emptyList<String>()
    /**
     * Back on the home page (merged from the remote "refine back navigation" change, adapted to the
     * top-tab layout): close the address suggestions, then the keyboard; from the content move focus
     * to the current tab; on the top bar leave the page as usual.
     */
    private val homeBack = object : OnBackPressedCallback(true) {
        override fun handleOnBackPressed() {
            when {
                binding.sourceUrl.isPopupShowing -> binding.sourceUrl.dismissDropDown()
                imeVisible -> keyboard.hide()
                topBarHasFocus() -> {
                    isEnabled = false
                    try { onBackPressedDispatcher.onBackPressed() } finally { isEnabled = true }
                }
                else -> currentTabView().requestFocus()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        selectedTab = if (savedInstanceState?.getString(SAVED_TAB) == HomeTab.ADD.name) HomeTab.ADD else HomeTab.LIBRARY
        addKind = if (savedInstanceState?.getString(SAVED_KIND) == AddKind.EMBY.name) AddKind.EMBY else AddKind.REPOSITORY
        lastSourceFocus = savedInstanceState?.getString(SAVED_SOURCE_FOCUS)
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null && !openSharedSource(intent)) openHomeContentAction(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (!openSharedSource(intent)) openHomeContentAction(intent)
    }

    private fun openSharedSource(intent: Intent?): Boolean {
        if (intent?.action != ShareSourceHandoff.ACTION) return false
        val url = ShareSourceHandoff.consume(intent.getStringExtra(ShareSourceHandoff.EXTRA_TOKEN))
        if (url == null) {
            messages.show(getString(R.string.s_tv_import_failed))
        } else {
            selectTab(HomeTab.ADD)
            selectKind(AddKind.REPOSITORY)
            binding.sourceUrl.setText(url)
            viewModel.onEvent(SourceEntryEvent.Submit(url))
        }
        return true
    }

    private fun openHomeContentAction(intent: Intent?) {
        if (intent?.action != Intent.ACTION_VIEW) return
        when (val action = intent.getStringExtra(HomeContentActions.EXTRA)) {
            // Older hosts cannot route this shortcut to the host-owned share-code UI.
            HomeContentActions.SHARE_CODE -> messages.show(getString(R.string.s_home_share_code_use_desktop))
            HomeContentActions.HISTORY -> {
                selectTab(HomeTab.LIBRARY)
                binding.historyTab.requestFocus()
            }
            HomeContentActions.SEARCH -> startActivity(Intent(this, SourceSearchActivity::class.java))
            HomeContentActions.CONTINUE_WATCHING, HomeContentActions.RECENT_CHANNEL, HomeContentActions.RECENT_SOURCE -> {
                selectTab(HomeTab.LIBRARY)
                viewModel.onEvent(SourceEntryEvent.OpenDesktopCard(action))
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(SAVED_TAB, selectedTab.name)
        outState.putString(SAVED_KIND, addKind.name)
        outState.putString(SAVED_SOURCE_FOCUS, lastSourceFocus)
        super.onSaveInstanceState(outState)
    }

    override fun initView() {
        loading = createOperationLoadingController(this)
        messages = MessageController(this)
        keyboard = KeyboardController(binding.sourceUrl)
        repositoryAdapter = ArrayAdapter(this, R.layout.item_source_preset, mutableListOf<String>())
        binding.sourceUrl.setAdapter(repositoryAdapter)
        onBackPressedDispatcher.addCallback(this, homeBack)
        // Moving through the field with the remote must not raise the keyboard over the page; OK on the
        // field (or on the "repository link" switch) opens it, leaving focus brings it down.
        binding.sourceUrl.setOnFocusChangeListener { _, focused ->
            if (!focused) keyboard.hide()
        }
        binding.sourceUrl.setOnClickListener { keyboard.showAfterLayout(requestFocus = false) }
        // The IME may consume Back itself; observe its insets without replacing the root's system-bar listener.
        ViewCompat.setOnApplyWindowInsetsListener(binding.sourceUrl) { _, insets ->
            imeVisible = insets.isVisible(WindowInsetsCompat.Type.ime())
            insets
        }
        binding.sourceRow.adapter = sourceAdapter
        shelves = mapOf(
            LibraryCategory.MOVIE to binding.shelfMovie, LibraryCategory.SERIES to binding.shelfSeries,
            LibraryCategory.LIVE to binding.shelfLive, LibraryCategory.OTHER to binding.shelfOther,
        ).mapValues { (category, shelf) ->
            shelf.shelfTitle.setText(when (category) {
                LibraryCategory.MOVIE -> R.string.s_library_movie
                LibraryCategory.SERIES -> R.string.s_library_series
                LibraryCategory.LIVE -> R.string.s_library_live
                LibraryCategory.OTHER -> R.string.s_library_other
            })
            val kicker = getString(when (category) {
                LibraryCategory.MOVIE -> R.string.s_cover_kicker_movie
                LibraryCategory.SERIES -> R.string.s_cover_kicker_series
                else -> R.string.s_cover_kicker_other
            })
            val adapter = LibraryItemAdapter(covers, live = category == LibraryCategory.LIVE, kicker = kicker) {
                viewModel.onEvent(SourceEntryEvent.OpenItem(it.historyId, it.itemId))
            }
            shelf.shelfRow.adapter = adapter
            shelf to adapter
        }
        binding.historyTab.setOnFocusChangeListener { _, focused -> if (focused && !updatingTab) selectTab(HomeTab.LIBRARY) }
        binding.sourceTab.setOnFocusChangeListener { _, focused -> if (focused && !updatingTab) selectTab(HomeTab.ADD) }
        binding.historyTab.setOnClickListener { selectTab(HomeTab.LIBRARY); binding.historyTab.requestFocusFromTouch() }
        binding.sourceTab.setOnClickListener { selectTab(HomeTab.ADD); binding.sourceTab.requestFocusFromTouch() }
        binding.searchTab.setOnClickListener { startActivity(Intent(this, SourceSearchActivity::class.java)) }
        binding.addSource.setOnClickListener { selectTab(HomeTab.ADD); focusAddKind() }
        binding.kindRepo.setOnFocusChangeListener { _, focused -> if (focused) selectKind(AddKind.REPOSITORY) }
        binding.kindEmby.setOnFocusChangeListener { _, focused -> if (focused) selectKind(AddKind.EMBY) }
        binding.kindRepo.setOnClickListener { selectKind(AddKind.REPOSITORY); keyboard.showAfterLayout(requestFocus = true) }
        binding.kindEmby.setOnClickListener { selectKind(AddKind.EMBY); binding.embyAddress.requestFocus() }
        binding.submit.setOnClickListener { viewModel.onEvent(SourceEntryEvent.Submit(binding.sourceUrl.text.toString())) }
        binding.lanRetry.setOnClickListener { updateLanReceiver(restart = true) }
        binding.embyConnect.setOnClickListener {
            val address = binding.embyAddress.text.toString()
            viewModel.onEvent(SourceEntryEvent.ConnectEmby(address, binding.embyUser.text.toString(),
                binding.embyPassword.text.toString(), confirmedLocalHttp = embyConfirmFor == address.trim()))
        }
        selectKind(addKind)
        selectTab(selectedTab)
        currentTabView().requestFocus()
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        updateLanReceiver()
    }

    override fun onPause() {
        resumed = false
        updateLanReceiver()
        super.onPause()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (!::keyboard.isInitialized) return super.dispatchKeyEvent(event)
        if (event.action == KeyEvent.ACTION_UP && handledKey == event.keyCode) {
            handledKey = null
            return true
        }
        if (event.action != KeyEvent.ACTION_DOWN || binding.sourceUrl.isPopupShowing) return super.dispatchKeyEvent(event)
        val current = currentFocus
        if (current === binding.sourceUrl && imeVisible) return super.dispatchKeyEvent(event)
        // Top bar: tabs and search sit in one row; Down enters the selected tab's content.
        if (current === binding.historyTab || current === binding.sourceTab || current === binding.searchTab) {
            val target: View? = when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> when (current) {
                    binding.sourceTab -> binding.historyTab
                    binding.searchTab -> currentTabView()
                    else -> current
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> when (current) {
                    binding.historyTab -> binding.sourceTab
                    binding.sourceTab -> binding.searchTab
                    else -> current
                }
                KeyEvent.KEYCODE_DPAD_UP -> current
                KeyEvent.KEYCODE_DPAD_DOWN -> null
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER ->
                    if (current === binding.searchTab) return super.dispatchKeyEvent(event) else null
                else -> return super.dispatchKeyEvent(event)
            }
            if (event.repeatCount == 0) {
                if (target == null) enterSelectedTab() else if (target !== current) target.requestFocus()
            }
            handledKey = event.keyCode
            return true
        } else if (isInside(current, binding.content) && event.keyCode == KeyEvent.KEYCODE_DPAD_UP && returnsToTabs(current)) {
            if (event.repeatCount == 0) currentTabView().requestFocus()
            handledKey = event.keyCode
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private fun selectTab(tab: HomeTab) {
        updatingTab = true
        try {
            selectedTab = tab
            binding.historyTab.isSelected = tab == HomeTab.LIBRARY
            binding.sourceTab.isSelected = tab == HomeTab.ADD
            binding.historyPanel.visibility = if (tab == HomeTab.LIBRARY) View.VISIBLE else View.GONE
            binding.sourcePanel.visibility = if (tab == HomeTab.ADD) View.VISIBLE else View.GONE
        } finally {
            updatingTab = false
        }
        updateLanReceiver()
    }

    private fun selectKind(kind: AddKind) {
        addKind = kind
        binding.kindRepo.isSelected = kind == AddKind.REPOSITORY
        binding.kindEmby.isSelected = kind == AddKind.EMBY
        binding.repoSection.visibility = if (kind == AddKind.REPOSITORY) View.VISIBLE else View.GONE
        binding.embySection.visibility = if (kind == AddKind.EMBY) View.VISIBLE else View.GONE
        updateLanReceiver()
    }

    /** The LAN receiver runs only while the repository-link form is on screen and the page is resumed. */
    private fun updateLanReceiver(restart: Boolean = false) {
        if (!::shelves.isInitialized) return
        val wanted = resumed && selectedTab == HomeTab.ADD && addKind == AddKind.REPOSITORY
        if (!wanted || restart) viewModel.onEvent(SourceEntryEvent.StopLanReceiver)
        if (wanted) viewModel.onEvent(SourceEntryEvent.StartLanReceiver(lanPage))
    }

    /** Source count beside the "by source" heading. */
    private fun renderSourceCount() {
        val count = sourceAdapter.currentList.size
        binding.sourceCount.text = if (count > 0) resources.getQuantityString(R.plurals.s_library_count, count, count) else ""
    }

    /** Content entry is allowed from any top-bar control, not only the library tab itself. */
    private fun topBarHasFocus(): Boolean =
        binding.historyTab.hasFocus() || binding.sourceTab.hasFocus() || binding.searchTab.hasFocus()

    private fun currentTabView(): View = if (selectedTab == HomeTab.LIBRARY) binding.historyTab else binding.sourceTab

    private fun focusAddKind() { (if (addKind == AddKind.EMBY) binding.kindEmby else binding.kindRepo).requestFocus() }

    private fun enterSelectedTab() {
        when {
            selectedTab == HomeTab.ADD -> focusAddKind()
            binding.historyEmpty.visibility == View.VISIBLE -> binding.addSource.requestFocus()
            sourceAdapter.currentList.isNotEmpty() -> {
                val index = sourceAdapter.currentList.indexOfFirst { it.key == lastSourceFocus }.coerceAtLeast(0)
                binding.sourceRow.setSelectedPosition(index)
                binding.sourceRow.post {
                    if (!isFinishing && !isDestroyed && selectedTab == HomeTab.LIBRARY && topBarHasFocus()) {
                        val item = binding.sourceRow.findViewHolderForAdapterPosition(index)?.itemView
                        if (item == null || !item.requestFocus()) binding.sourceRow.requestFocus()
                    }
                }
            }
        }
    }

    /** Up from the content's top edge goes back to the tabs. */
    private fun returnsToTabs(view: View?): Boolean = when {
        view == null -> false
        view === binding.kindRepo || view === binding.kindEmby || view === binding.addSource -> true
        selectedTab == HomeTab.LIBRARY -> isInside(view, binding.sourceRow) ||
            (binding.sourceSection.visibility != View.VISIBLE && firstVisibleShelf()?.let { isInside(view, it) } == true)
        else -> false
    }

    private fun firstVisibleShelf(): View? = LibraryCategory.values()
        .map { shelves.getValue(it).first.root }.firstOrNull { it.visibility == View.VISIBLE }

    private fun isInside(view: View?, ancestor: View): Boolean {
        var current = view
        while (current != null) {
            if (current === ancestor) return true
            current = current.parent as? View
        }
        return false
    }

    private fun restoreInput() {
        keyboard.hide(clearFocus = true)
        if (!binding.submit.requestFocus()) currentTabView().requestFocus()
        viewModel.onEvent(SourceEntryEvent.ClearError)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (::keyboard.isInitialized && event.actionMasked == MotionEvent.ACTION_DOWN && binding.sourceUrl.hasFocus()) {
            val bounds = Rect()
            if (binding.sourceUrl.getGlobalVisibleRect(bounds) && !bounds.contains(event.rawX.toInt(), event.rawY.toInt())) {
                restoreInput()
            }
        }
        return super.dispatchTouchEvent(event)
    }

    override fun onDestroy() {
        ViewCompat.setOnApplyWindowInsetsListener(binding.sourceUrl, null)
        binding.sourceUrl.dismissDropDown()
        if (::keyboard.isInitialized) keyboard.close()
        binding.sourceRow.adapter = null
        if (::shelves.isInitialized) shelves.values.forEach { it.first.shelfRow.adapter = null }
        covers.close()
        super.onDestroy()
    }

    override fun render(state: SourceEntryState) {
        if (repositorySuggestions != state.repositorySuggestions) {
            repositorySuggestions = state.repositorySuggestions
            repositoryAdapter.clear()
            repositoryAdapter.addAll(repositorySuggestions)
        }
        renderLibrary(state)
        renderLan(state)
        renderEmby(state.emby)
        loading.render(state.loadingId, getString(R.string.s_tv_import_loading), true) { viewModel.onEvent(SourceEntryEvent.Cancel(it)) }
        binding.status.text = when (state.error) {
            "EMPTY" -> getString(R.string.s_tv_import_empty)
            "PARTIAL_EMPTY" -> getString(R.string.s_tv_import_partial_empty)
            "CLOUD" -> getString(R.string.s_tv_import_cloud)
            "WEBSITE" -> getString(R.string.s_tv_import_website)
            "RATE_LIMIT" -> getString(R.string.s_tv_import_rate_limit)
            "HTTP_403" -> getString(R.string.s_tv_http_forbidden)
            "REQUIRED" -> getString(R.string.s_tv_import_required)
            "HISTORY_FAILED" -> getString(R.string.s_tv_history_failed)
            "FAILED" -> getString(R.string.s_tv_import_failed)
            "DESKTOP_GONE" -> getString(R.string.s_home_card_unavailable)
            else -> ""
        }
    }

    private fun renderLibrary(state: SourceEntryState) {
        if (state.historyLoading) binding.historyLoading.showLoading(getString(R.string.s_tv_history_loading))
        else binding.historyLoading.hide()
        if (state.historyLoading) return
        val cards = state.history.map { LibrarySourceCard.Repository(it) } + state.embyServers.map { LibrarySourceCard.Emby(it) }
        val firstKey = cards.firstOrNull()?.key
        sourceAdapter.submitList(cards) {
            renderSourceCount()
            // A newly used source moves to the front. The grid keeps its old selection in view, which
            // would leave the new first card half off-screen, so show the row from its start unless
            // the user is moving through it right now.
            if (firstKey != renderedFirstSource && !binding.sourceRow.hasFocus()) binding.sourceRow.selectedPosition = 0
            renderedFirstSource = firstKey
        }
        val empty = !state.historyFailed && cards.isEmpty()
        binding.historyEmpty.visibility = if (empty) View.VISIBLE else View.GONE
        binding.libraryScroll.visibility = if (empty) View.GONE else View.VISIBLE
        binding.sourceSection.visibility = if (cards.isNotEmpty()) View.VISIBLE else View.GONE
        binding.historyMessage.text = if (state.historyFailed) getString(R.string.s_tv_history_failed) else ""
        binding.historyMessage.visibility = if (state.historyFailed) View.VISIBLE else View.GONE
        val byCategory = state.shelves.associateBy { it.category }
        shelves.forEach { (category, pair) ->
            val items = byCategory[category]?.items.orEmpty()
            pair.second.submitList(items)
            pair.first.root.visibility = if (items.isNotEmpty()) View.VISIBLE else View.GONE
        }
    }

    private fun renderLan(state: SourceEntryState) {
        val url = state.lanUrl
        binding.lanAddress.text = url?.removePrefix("http://") ?: ""
        binding.lanWaiting.setText(when {
            url != null -> R.string.s_add_waiting
            state.lanUnavailable -> R.string.s_add_lan_unavailable
            else -> R.string.s_add_lan_starting
        })
        binding.lanRetry.visibility = if (url == null && state.lanUnavailable) View.VISIBLE else View.GONE
        binding.lanMethods.alpha = if (url != null) 1f else 0.45f
        if (url != renderedQrUrl) {
            renderedQrUrl = url
            binding.lanQr.setImageBitmap(url?.let(::qrCode))
        }
    }

    private fun renderEmby(form: EmbyFormState) {
        embyConfirmFor = form.confirmHttpFor
        // Stay enabled while connecting: disabling the focused button would drop focus to the top bar.
        // The ViewModel ignores repeated presses until the attempt finishes.
        binding.embyConnect.alpha = if (form.connecting) 0.6f else 1f
        binding.embyConnect.setText(when {
            form.connecting -> R.string.s_emby_connecting
            form.confirmHttpFor != null -> R.string.s_emby_connect_http
            else -> R.string.s_emby_connect
        })
        binding.embyStatus.setTextColor(getColor(if (form.connectedName != null) R.color.tv_preview_positive else R.color.tv_preview_error))
        binding.embyStatus.text = when {
            form.connectedName != null -> getString(R.string.s_emby_connected, form.connectedName)
            form.error == "REQUIRED" -> getString(R.string.s_emby_error_required)
            form.error == "INVALID_ADDRESS" -> getString(R.string.s_emby_error_address)
            form.error == "HTTP_CONFIRM" -> getString(R.string.s_emby_confirm_http)
            form.error == "HTTP_PUBLIC" -> getString(R.string.s_emby_error_http)
            form.error == "UNREACHABLE" -> getString(R.string.s_emby_error_unreachable)
            form.error == "CREDENTIALS" -> getString(R.string.s_emby_error_credentials)
            form.error == "STORAGE" -> getString(R.string.s_emby_error_storage)
            form.error != null -> getString(R.string.s_emby_error_response)
            else -> ""
        }
    }

    /** Black-on-white QR of the LAN page address; the white tile around it is the quiet zone. */
    private fun qrCode(value: String): Bitmap? = runCatching {
        val bits = QRCodeWriter().encode(value, BarcodeFormat.QR_CODE, QR_SIZE_PX, QR_SIZE_PX)
        val pixels = IntArray(bits.width * bits.height) { index ->
            if (bits.get(index % bits.width, index / bits.width)) Color.BLACK else Color.WHITE
        }
        Bitmap.createBitmap(pixels, bits.width, bits.height, Bitmap.Config.RGB_565)
    }.getOrNull()

    override fun handleEffect(effect: SourceEntryEffect) {
        when (effect) {
            SourceEntryEffect.ServerForbidden -> messages.show(getString(R.string.s_tv_http_forbidden))
            is SourceEntryEffect.OpenHistory -> startActivity(Intent(this, SourceBrowseActivity::class.java)
                .putExtra(SourceBrowseActivity.EXTRA_HISTORY_ID, effect.id))
            is SourceEntryEffect.OpenPlayer -> startActivity(Intent(this, TvPlaybackActivity::class.java)
                .putExtra(TvPlaybackActivity.EXTRA_SESSION_ID, effect.sessionId))
            is SourceEntryEffect.OpenItem -> startActivity(Intent(this, TvPlaybackActivity::class.java)
                .putExtra(TvPlaybackActivity.EXTRA_HISTORY_ID, effect.historyId)
                .putExtra(TvPlaybackActivity.EXTRA_ITEM_ID, effect.itemId)
                .apply { if (effect.startMs > 0) putExtra(TvPlaybackActivity.EXTRA_START_MS, effect.startMs) })
            is SourceEntryEffect.LanReceived -> {
                binding.sourceUrl.setText(effect.url)
                messages.show(getString(R.string.s_add_received))
            }
            is SourceEntryEffect.OpenEmby -> startActivity(Intent(this, EmbyBrowseActivity::class.java)
                .putExtra(EmbyBrowseActivity.EXTRA_SERVER_ID, effect.id))
        }
    }
}

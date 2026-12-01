package com.ai.playtv.ui.test.smb

import android.view.SurfaceHolder
import android.view.View
import android.widget.ArrayAdapter
import androidx.activity.OnBackPressedCallback
import androidx.lifecycle.ViewModelProvider
import com.ai.playtv.R
import com.ai.playtv.databinding.ActivitySmbBrowserBinding
import com.ai.playtv.di.viewModelFactory
import com.ai.playtv.model.contract.smb.*
import com.ai.playtv.ui.BaseMviActivity
import com.ai.playtv.ui.smb.SmbBrowserViewModel

class SmbBrowserActivity : BaseMviActivity<ActivitySmbBrowserBinding, SmbBrowserState, SmbBrowserEvent,
    SmbBrowserEffect, SmbBrowserViewModel>(ActivitySmbBrowserBinding::inflate), SurfaceHolder.Callback {
    override val viewModelClass = SmbBrowserViewModel::class.java
    override fun createViewModelFactory(): ViewModelProvider.Factory =
        viewModelFactory(viewModelClass) { SmbBrowserViewModel(applicationContext) }
    private lateinit var adapter: ArrayAdapter<String>
    private var rows: List<SmbBrowserRow> = emptyList()
    private var playbackVisible = false

    override fun initView() {
        adapter = ArrayAdapter(this, R.layout.item_smb_file, android.R.id.text1, mutableListOf())
        binding.files.adapter = adapter
        binding.video.holder.addCallback(this)
        binding.connect.setOnClickListener {
            viewModel.onEvent(SmbBrowserEvent.Connect(binding.host.text.toString(), binding.share.text.toString(),
                binding.user.text.toString(), binding.password.text.toString()))
            binding.user.text.clear()
            binding.password.text.clear()
        }
        binding.connectGuest.setOnClickListener {
            viewModel.onEvent(SmbBrowserEvent.ConnectGuest(binding.host.text.toString(), binding.share.text.toString()))
            binding.user.text.clear()
            binding.password.text.clear()
        }
        binding.files.setOnItemClickListener { _, _, position, _ -> rows.getOrNull(position)?.let {
            viewModel.onEvent(SmbBrowserEvent.Open(it))
        } }
        binding.toggle.setOnClickListener { viewModel.onEvent(SmbBrowserEvent.Toggle) }
        binding.backward.setOnClickListener { viewModel.onEvent(SmbBrowserEvent.SeekBy(-10_000)) }
        binding.forward.setOnClickListener { viewModel.onEvent(SmbBrowserEvent.SeekBy(10_000)) }
        binding.stop.setOnClickListener { viewModel.onEvent(SmbBrowserEvent.Stop) }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { viewModel.onEvent(SmbBrowserEvent.Up) }
        })
    }

    override fun render(state: SmbBrowserState) {
        if (rows != state.rows) {
            rows = state.rows
            adapter.clear()
            adapter.addAll(rows.map { if (it.directory) getString(R.string.s_smb_directory, it.name) else it.name })
            adapter.notifyDataSetChanged()
        }
        binding.connect.isEnabled = !state.busy && !state.playing
        binding.connectGuest.isEnabled = !state.busy && !state.playing
        binding.files.isEnabled = !state.busy
        if (state.busy) binding.loading.showLoading(getString(R.string.s_smb_loading)) else binding.loading.hide()
        val status = when (state.status) {
            "HOST_REQUIRED" -> R.string.s_smb_host_required
            "ACCESS_DENIED" -> R.string.s_smb_access_denied
            "AUTH_REJECTED" -> R.string.s_smb_auth_rejected
            "CREDENTIAL_STORE_FAILED" -> R.string.s_smb_credential_store_failed
            "TIMEOUT" -> R.string.s_smb_timeout
            "PLAYER_FAILED", "PLAY_FAILED" -> R.string.s_smb_player_failed
            "CONNECT_FAILED" -> R.string.s_smb_failed
            else -> null
        }
        binding.status.text = status?.let(::getString) ?: if (!state.busy && state.host.isNotEmpty() && rows.isEmpty())
            getString(R.string.s_smb_empty) else ""
        val dialect = when (state.dialect) {
            0x0202 -> "2.02"; 0x0210 -> "2.10"; 0x0300 -> "3.0"; 0x0302 -> "3.02"; 0x0311 -> "3.1.1"
            else -> "–"
        }
        binding.location.text = getString(R.string.s_smb_location, state.host, state.share.orEmpty(), state.path, dialect)
        binding.playbackStatus.text = getString(R.string.s_smb_playback, state.phase, state.positionMs / 1000,
            (state.durationMs ?: 0) / 1000)
        binding.backward.isEnabled = state.seekable
        binding.forward.isEnabled = state.seekable
        if (playbackVisible != state.playing) {
            playbackVisible = state.playing
            binding.playerPanel.visibility = if (state.playing) View.VISIBLE else View.GONE
            if (state.playing) binding.toggle.requestFocus() else binding.files.requestFocus()
        }
    }

    override fun handleEffect(effect: SmbBrowserEffect) {
        if (effect == SmbBrowserEffect.Exit) finish()
    }
    override fun surfaceCreated(holder: SurfaceHolder) { viewModel.surface(holder.surface) }
    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) { viewModel.surface(holder.surface) }
    override fun surfaceDestroyed(holder: SurfaceHolder) { viewModel.surface(null) }
    override fun onStop() {
        if (playbackVisible) viewModel.onEvent(SmbBrowserEvent.Stop)
        super.onStop()
    }
    override fun onDestroy() {
        binding.video.holder.removeCallback(this)
        binding.files.adapter = null
        super.onDestroy()
    }
}

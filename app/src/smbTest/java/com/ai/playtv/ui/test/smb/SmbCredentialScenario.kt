package com.ai.playtv.ui.test.smb

import com.ai.playtv.ui.smb.SmbBrowserViewModel

import android.content.Context
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import com.ai.playtv.di.viewModelFactory
import com.ai.playtv.model.bean.domain.smb.SmbLogin
import com.ai.playtv.model.contract.smb.SmbBrowserEvent
import com.ai.playtv.model.contract.smb.SmbBrowserState
import com.ai.playtv.model.storage.smb.SmbCredentialStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

/** Exercises the business navigation and credential store through the same events as the page. */
class SmbCredentialScenario(private val context: Context, private val stage: (String) -> Unit) {
    suspend fun run(config: JSONObject) {
        val name = config.getString("businessScenario")
        val host = config.getString("host")
        val share = config.getString("share")
        val password = config.getString("password")
        val username = config.getString("user")
        val login = SmbLogin(username, password)
        val other = SmbLogin("playtv_acl2", "$password-second")
        val changed = SmbLogin("playtv_acl2", "$password-changed")
        val store = SmbCredentialStore(context)
        if (name == "auth_bad") {
            val invalid = SmbLogin(username, "$password-invalid")
            store.remember(host, share, "restricted", invalid)
            store.remember(host, share, "restricted/nested", invalid)
        }
        if (name == "device_bad") store.remember(host, share, "", SmbLogin(username, "$password-invalid"))

        val owner = ViewModelStore()
        val model = ViewModelProvider(owner, viewModelFactory(SmbBrowserViewModel::class.java) {
            SmbBrowserViewModel(context.applicationContext)
        })[SmbBrowserViewModel::class.java]
        try {
            if (name.startsWith("device_")) {
                val event = if (name == "device_setup")
                    SmbBrowserEvent.Connect(host, share, username, password)
                else SmbBrowserEvent.Connect(host, share, "", "")
                checkLocation(step(model, event, "device_connect"), share, "")
                checkLocation(open(model, "4K"), share, "4K")
                check(store.candidates(host, share, "4K").first() == login)
                checkLocation(step(model, SmbBrowserEvent.Up, "device_parent"), share, "")
                if (name == "device_bad") {
                    check(store.candidates(host, share, "").none { it.password == "$password-invalid" })
                }
                return
            }

            val connect = if (name == "auth_setup") SmbBrowserEvent.ConnectGuest(host, share)
                else SmbBrowserEvent.Connect(host, share, "", "")
            checkLocation(step(model, connect, "guest_root"), share, "")
            if (name == "public_setup") {
                checkLocation(open(model, "changing"), share, "changing")
                check(store.candidates(host, share, "changing").first().isGuest)
                return
            }
            if (name == "public_secure") {
                check(step(model, row(model, "changing"), "changed_permission").status == "ACCESS_DENIED")
                check(store.candidates(host, share, "changing").first().isGuest)
                check(store.exact(host, "", "") == login)
                checkLocation(step(model, SmbBrowserEvent.Connect(host, share, changed.username, changed.password),
                    "permission_login"), share, "changing")
                check(store.candidates(host, share, "changing").first() == changed)
                check(store.exact(host, "", "") == login)
                return
            }
            if (name == "public_reopen") {
                checkLocation(open(model, "changing"), share, "changing")
                check(store.candidates(host, share, "changing").first() == changed)
                return
            }
            if (name == "auth_changed") {
                val denied = step(model, row(model, "second"), "changed_password")
                check(denied.status == "AUTH_REJECTED" && denied.path.isEmpty())
                check(!store.candidates(host, share, "second").contains(other))
                check(store.candidates(host, share, "restricted").contains(login))
                check(store.exact(host, "", "") == login)
                checkLocation(step(model, SmbBrowserEvent.Connect(host, share, changed.username, changed.password),
                    "changed_password_login"), share, "second")
                check(store.candidates(host, share, "second").first() == changed)
                return
            }
            if (name == "auth_changed_reopen") {
                checkLocation(open(model, "second"), share, "second")
                check(store.candidates(host, share, "second").first() == changed)
                return
            }
            if (name == "auth_child") {
                checkLocation(open(model, "restricted"), share, "restricted")
                check(store.exact(host, share, "restricted") == login)
                val denied = step(model, row(model, "different_identity"), "child_denied")
                check(denied.status == "ACCESS_DENIED" && denied.path == "restricted")
                check(store.exact(host, share, "restricted") == login)
                check(store.exact(host, "", "") == login)
                checkLocation(step(model, SmbBrowserEvent.Connect(host, share, other.username, other.password),
                    "child_login"), share, "restricted/different_identity")
                check(store.exact(host, share, "restricted") == login)
                check(store.exact(host, share, "restricted/different_identity") == other)
                checkLocation(step(model, SmbBrowserEvent.Up, "child_parent"), share, "restricted")
                check(store.exact(host, share, "restricted") == login)
                checkLocation(open(model, "different_identity"), share, "restricted/different_identity")
                return
            }
            if (name == "auth_child_reopen") {
                checkLocation(open(model, "restricted"), share, "restricted")
                check(store.exact(host, share, "restricted") == login)
                checkLocation(open(model, "different_identity"), share, "restricted/different_identity")
                check(store.exact(host, share, "restricted/different_identity") == other)
                checkLocation(step(model, SmbBrowserEvent.Up, "reopen_child_parent"), share, "restricted")
                check(store.exact(host, share, "restricted") == login)
                return
            }
            if (name == "auth_setup") {
                checkLocation(open(model, "public"), share, "public")
                checkLocation(step(model, SmbBrowserEvent.Up, "public_parent"), share, "")
                check(step(model, row(model, "restricted"), "restricted_denied").status == "ACCESS_DENIED")
                checkLocation(step(model, SmbBrowserEvent.Connect(host, share, username, password), "first_login"),
                    share, "restricted")
                checkLocation(open(model, "nested"), share, "restricted/nested")
                checkLocation(step(model, SmbBrowserEvent.Up, "nested_parent"), share, "restricted")
                checkLocation(step(model, SmbBrowserEvent.Up, "first_parent"), share, "")
                check(store.exact(host, "", "") == login)
                check(step(model, row(model, "second"), "second_denied").status == "ACCESS_DENIED")
                check(store.exact(host, "", "") == login)
                checkLocation(step(model, SmbBrowserEvent.Connect(host, share, other.username, other.password), "second_login"),
                    share, "second")
                checkLocation(step(model, SmbBrowserEvent.Up, "second_parent"), share, "")
            }
            if (name == "auth_bad") {
                checkLocation(step(model, row(model, "restricted"), "rejected_saved_login"), share, "restricted")
                check(store.exact(host, "", "") == login)
                check(store.exact(host, share, "restricted") == login)
                check(store.exact(host, share, "restricted/nested")?.password == "$password-invalid")
                checkLocation(open(model, "nested"), share, "restricted/nested")
                check(store.exact(host, share, "restricted/nested") == login)
                check(store.exact(host, "", "") == login)
                check(store.candidates(host, share, "second").contains(other))
                return
            }
            if (name == "auth_recover") {
                checkLocation(open(model, "restricted"), share, "restricted")
            } else {
                checkLocation(open(model, "restricted"), share, "restricted")
            }
            checkLocation(open(model, "nested"), share, "restricted/nested")
            check(store.candidates(host, share, "restricted/nested").first() == login)
            checkLocation(step(model, SmbBrowserEvent.Up, "return_restricted"), share, "restricted")
            checkLocation(step(model, SmbBrowserEvent.Up, "return_root"), share, "")
            checkLocation(open(model, "second"), share, "second")
            check(store.candidates(host, share, "second").first() == other)
        } finally {
            owner.clear()
        }
    }

    private suspend fun open(model: SmbBrowserViewModel, name: String): SmbBrowserState =
        step(model, row(model, name), "open_$name")

    private fun row(model: SmbBrowserViewModel, name: String): SmbBrowserEvent.Open =
        SmbBrowserEvent.Open(model.uiState.value.rows.first { it.directory && it.name == name })

    private suspend fun step(model: SmbBrowserViewModel, event: SmbBrowserEvent, label: String): SmbBrowserState {
        stage(label)
        model.onEvent(event)
        return withTimeout(30_000) { model.uiState.first { !it.busy } }
    }

    private fun checkLocation(state: SmbBrowserState, share: String, path: String) {
        check(state.status == null && state.share == share && state.path == path)
    }
}

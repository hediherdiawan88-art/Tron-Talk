package com.example

import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.example.domain.AppTab
import com.example.ui.TronTalkApp

class MainActivity : ComponentActivity() {
    private val radio get() = (application as TronTalkApplication).radioViewModel
    private var hardwareHeld: Int? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { TronTalkApp(viewModel = radio) }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        if (hardwareHeld == code && event.action == KeyEvent.ACTION_UP) {
            releaseHardwarePtt(); return true
        }
        // Android normally reserves volume keys outside the foreground Activity.
        // Opt-in, focused Radio tab only; normal volume control everywhere else.
        val state = radio.uiState.value
        if (!state.hybrid.volumePtt || state.currentTab != AppTab.RADIO || !hasWindowFocus()) return super.dispatchKeyEvent(event)
        if (code != KeyEvent.KEYCODE_VOLUME_UP && code != KeyEvent.KEYCODE_HEADSETHOOK &&
            code != KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) return super.dispatchKeyEvent(event)
        if (event.action == KeyEvent.ACTION_DOWN) {
            if (event.repeatCount == 0 && hardwareHeld == null) {
                hardwareHeld = code
                radio.pressPtt()
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private fun releaseHardwarePtt() {
        if (hardwareHeld != null) {
            hardwareHeld = null
            radio.releasePtt()
        }
    }
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) releaseHardwarePtt()
    }
    override fun onPause() { releaseHardwarePtt(); radio.onAppPaused(); super.onPause() }
    override fun onDestroy() {
        if (isFinishing && !radio.uiState.value.hybrid.backgroundActive) radio.stopAllConnections()
        super.onDestroy()
    }
}

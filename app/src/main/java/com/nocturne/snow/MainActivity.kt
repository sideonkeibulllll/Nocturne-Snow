package com.nocturne.snow

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.content.IntentCompat
import com.nocturne.snow.data.Vault
import com.nocturne.snow.ui.NocturneRoot

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val vault = (application as NocturneApp).vault
        handleShareIntent(intent, vault)
        setContent { NocturneRoot(vault) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShareIntent(intent, (application as NocturneApp).vault)
    }

    /**
     * 外部分享进来的图片（ACTION_SEND / ACTION_SEND_MULTIPLE）：交给 Vault 记成待发送分享，
     * 由界面弹出「发给谁」。处理完把 intent 上的分享载荷清掉，避免 Activity 重建时重复弹出。
     */
    private fun handleShareIntent(intent: Intent?, vault: Vault) {
        if (intent == null) return
        val uri = extractShareUri(intent) ?: return
        intent.action = Intent.ACTION_MAIN
        intent.removeExtra(Intent.EXTRA_STREAM)
        intent.clipData = null
        vault.setPendingShare(uri)
    }

    private fun extractShareUri(intent: Intent?): Uri? {
        if (intent == null) return null
        val action = intent.action ?: return null
        if (action != Intent.ACTION_SEND && action != Intent.ACTION_SEND_MULTIPLE) return null
        val type = intent.type
        if (type != null && !type.startsWith("image/")) return null
        if (action == Intent.ACTION_SEND) {
            return IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
                ?: intent.data
        }
        return IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.firstOrNull()
            ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
            ?: intent.data
    }
}

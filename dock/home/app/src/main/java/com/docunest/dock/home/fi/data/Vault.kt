package com.docunest.dock.home.fi.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** The filmai.in login and the Kino token, encrypted with a key that never leaves this device's Android Keystore. */
class Vault(context: Context) {
    private val sp = context.getSharedPreferences("vault", Context.MODE_PRIVATE)

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey("fi", null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder("fi", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
    private fun put(name: String, text: String?) {
        if (text == null) { sp.edit().remove(name).apply(); return }
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        sp.edit().putString(name, Base64.encodeToString(c.iv + c.doFinal(text.toByteArray()), Base64.NO_WRAP)).apply()
    }
    private fun get(name: String): String? = runCatching {
        val b = Base64.decode(sp.getString(name, null) ?: return null, Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, b, 0, 12)) }
        c.doFinal(b, 12, b.size - 12).toString(Charsets.UTF_8)
    }.getOrNull()

    var login: Login?
        get() = get("login")?.let { JSONObject(it) }?.let { Login(it.str("server"), it.str("username"), it.str("password"), it.str("addon").ifEmpty { null }) }
        set(v) = put("login", v?.let { JSONObject().put("server", it.server).put("username", it.username).put("password", it.password).put("addon", it.addon).toString() })
    var token: String?
        get() = get("token")
        set(v) = put("token", v)
}

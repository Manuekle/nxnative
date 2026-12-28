package io.github.nxnative.pad.model

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The Macs this phone is paired with (dm/joypad/README.md, "Pairing"), and the games it has seen on each. A Mac is known by the ID
 * its games advertise (TXT `mac`). All of it lives in one preferences file that no backup takes (res/xml/backup.xml): a second phone
 * restored from it would be the same player. Each Mac's key is sealed by the phone's Keystore.
 */
class PairStore(context: Context) {
    /** [id] is the title ID, or the name for a game that advertises none. */
    data class Game(val id: String, val title: String, val lastSeen: Long)
    data class Mac(val id: Long, val name: String, val paired: Long, val games: List<Game> = emptyList())

    var macs by mutableStateOf(emptyList<Mac>())
        private set

    private val prefs = context.getSharedPreferences("pairing", Context.MODE_PRIVATE)

    /** A random number kept across launches: the phone's ID to every Mac (its pairing, and its player when it comes back). */
    val clientID: Long = prefs.getLong("clientID", 0).takeIf { it != 0L } ?: run {
        var id = 0L
        while (id == 0L) id = SecureRandom().nextLong()
        prefs.edit { putLong("clientID", id) }
        id
    }

    init {
        val list = runCatching { JSONArray(prefs.getString("macs", "[]")).objects().map(::mac) }.getOrDefault(emptyList())
        macs = list.filter { loadKey(it.id) != null }   // one whose key went missing has to pair again
    }

    fun mac(id: Long) = macs.firstOrNull { it.id == id }

    fun key(id: Long): ByteArray? = if (mac(id) == null) null else loadKey(id)

    fun add(id: Long, name: String, key: ByteArray) {
        saveKey(id, key)
        val now = System.currentTimeMillis()
        val old = mac(id)
        macs = if (old != null) macs.map { if (it.id == id) it.copy(name = name.ifEmpty { it.name }, paired = now) else it }
        else macs + Mac(id, name.ifEmpty { "Mac" }, now)
        save()
    }

    fun forget(id: Long) {
        prefs.edit { remove(account(id)) }
        macs = macs.filter { it.id != id }
        save()
    }

    /** A game seen open on a paired Mac: remembered, newest first. */
    fun saw(gameID: String, title: String, on: Long, macName: String?) {
        val mac = mac(on) ?: return
        val now = System.currentTimeMillis()
        val name = macName?.ifEmpty { null } ?: mac.name
        val old = mac.games.firstOrNull { it.id == gameID }
        // Written at most once a minute: every browse result would otherwise rewrite the file
        if (old != null && old.title == title && name == mac.name && now - old.lastSeen < 60_000) return
        val games = (mac.games.filter { it.id != gameID } + Game(gameID, title, now)).sortedByDescending { it.lastSeen }
        macs = macs.map { if (it.id == on) it.copy(name = name, games = games) else it }
        save()
    }

    /** Off the list; it comes back when it opens again. Its profile stays. */
    fun removeGame(gameID: String, on: Long) {
        macs = macs.map { if (it.id == on) it.copy(games = it.games.filter { g -> g.id != gameID }) else it }
        save()
    }

    private fun save() = prefs.edit { putString("macs", JSONArray(macs.map(::json)).toString()) }

    private fun mac(o: JSONObject) = Mac(java.lang.Long.parseUnsignedLong(o.getString("id"), 16), o.getString("name"), o.getLong("paired"),
        o.getJSONArray("games").objects().map { Game(it.getString("id"), it.getString("title"), it.getLong("lastSeen")) })

    private fun json(m: Mac) = JSONObject().put("id", java.lang.Long.toUnsignedString(m.id, 16)).put("name", m.name).put("paired", m.paired)
        .put("games", JSONArray(m.games.map { JSONObject().put("id", it.id).put("title", it.title).put("lastSeen", it.lastSeen) }))

    // Keys

    private fun account(id: Long) = "key.%016x".format(id)

    private fun loadKey(id: Long): ByteArray? {
        val data = prefs.getString(account(id), null)?.let { runCatching { Base64.decode(it, Base64.NO_WRAP) }.getOrNull() } ?: return null
        val key = if (data.size == 32) data else runCatching { open(data) }.getOrNull()
        return key?.takeIf { it.size == 32 }
    }

    private fun saveKey(id: Long, key: ByteArray) {
        // A phone whose Keystore refuses (a few do) keeps the key as it is, in the app's own storage
        val data = runCatching { seal(key) }.getOrDefault(key)
        prefs.edit { putString(account(id), Base64.encodeToString(data, Base64.NO_WRAP)) }
    }

    private fun sealer(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(SEALER, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(SEALER, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            generateKey()
        }
    }

    private fun seal(key: ByteArray) = Cipher.getInstance(AES).run {
        init(Cipher.ENCRYPT_MODE, sealer())
        iv + doFinal(key)
    }

    private fun open(data: ByteArray) = Cipher.getInstance(AES).run {
        init(Cipher.DECRYPT_MODE, sealer(), GCMParameterSpec(128, data, 0, 12))
        doFinal(data, 12, data.size - 12)
    }

    private companion object {
        const val SEALER = "nxpad.pairing"
        const val AES = "AES/GCM/NoPadding"
    }
}

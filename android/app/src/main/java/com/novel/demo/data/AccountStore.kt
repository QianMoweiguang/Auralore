package com.novel.demo.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.novel.demo.github.GitHubUser
import com.novel.demo.github.TokenGrant
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * 登录令牌与账号资料的本地存储。
 *
 * 令牌用 Android 密钥库里的 AES-GCM 密钥加密后存进应用私有目录的 SharedPreferences：
 * 密钥本身不出设备，卸载应用即随之销毁。解密失败（密钥被系统作废、密文损坏）时
 * 一律当作未登录处理并清掉残留，避免带着坏令牌反复请求。
 */
class AccountStore(context: Context) {

  private val prefs = context.getSharedPreferences("auralore-account", Context.MODE_PRIVATE)

  /** 已登录的账号资料；未登录时为 null */
  var user: GitHubUser? by mutableStateOf(readUser())
    private set

  /** 上一次成功备份的时间；0 表示从未备份过 */
  var lastBackupAt: Long by mutableStateOf(prefs.getLong(KEY_LAST_BACKUP, 0L))
    private set

  /** 自动备份开关；登录之后默认打开 */
  var autoBackupEnabled: Boolean by mutableStateOf(prefs.getBoolean(KEY_AUTO_BACKUP, true))
    private set

  /** 上一次备份上去的内容指纹；用来判断内容有没有变，避免重复上传 */
  var lastBackupDigest: String by mutableStateOf(prefs.getString(KEY_LAST_DIGEST, null).orEmpty())
    private set

  /** 上一次备份是往哪个账号的仓库写的；换账号之后指纹不能继续用 */
  var lastBackupLogin: String by mutableStateOf(prefs.getString(KEY_LAST_LOGIN, null).orEmpty())
    private set

  /** 备份仓库是否已经建好（建好后不必每次再查） */
  var repoReady: Boolean by mutableStateOf(prefs.getBoolean(KEY_REPO_READY, false))
    private set

  // ---------- 令牌 ----------

  val accessToken: String? get() = decrypt(KEY_ACCESS_TOKEN)
  val refreshToken: String? get() = decrypt(KEY_REFRESH_TOKEN)
  val expiresAt: Long get() = prefs.getLong(KEY_EXPIRES_AT, 0L)

  val loggedIn: Boolean get() = !accessToken.isNullOrEmpty() && user != null

  fun saveGrant(grant: TokenGrant) {
    prefs.edit()
      .putString(KEY_ACCESS_TOKEN, encrypt(grant.accessToken))
      .putString(KEY_REFRESH_TOKEN, grant.refreshToken?.let(::encrypt))
      .putLong(KEY_EXPIRES_AT, grant.expiresAt)
      .putString(KEY_SCOPE, grant.scope)
      .apply()
  }

  fun saveUser(value: GitHubUser) {
    user = value
    prefs.edit().putString(KEY_USER, AppJson.encodeToString(GitHubUser.serializer(), value)).apply()
  }

  fun markRepoReady() {
    repoReady = true
    prefs.edit().putBoolean(KEY_REPO_READY, true).apply()
  }

  /** 记下这次备份的内容指纹与目标账号 */
  fun markBackedUp(at: Long, digest: String, login: String) {
    lastBackupAt = at
    lastBackupDigest = digest
    lastBackupLogin = login
    prefs.edit()
      .putLong(KEY_LAST_BACKUP, at)
      .putString(KEY_LAST_DIGEST, digest)
      .putString(KEY_LAST_LOGIN, login)
      .apply()
  }

  fun updateAutoBackupEnabled(value: Boolean) {
    autoBackupEnabled = value
    prefs.edit().putBoolean(KEY_AUTO_BACKUP, value).apply()
  }

  /** 退出登录：清掉令牌与账号资料，保留「上次备份时间」方便重新登录后参考 */
  fun clear() {
    user = null
    repoReady = false
    lastBackupDigest = ""
    lastBackupLogin = ""
    prefs.edit()
      .remove(KEY_ACCESS_TOKEN)
      .remove(KEY_REFRESH_TOKEN)
      .remove(KEY_EXPIRES_AT)
      .remove(KEY_SCOPE)
      .remove(KEY_USER)
      .remove(KEY_REPO_READY)
      .remove(KEY_LAST_DIGEST)
      .remove(KEY_LAST_LOGIN)
      .apply()
  }

  private fun readUser(): GitHubUser? {
    val raw = prefs.getString(KEY_USER, null) ?: return null
    return runCatching { AppJson.decodeFromString(GitHubUser.serializer(), raw) }.getOrNull()
  }

  // ---------- 加解密 ----------

  private fun secretKey(): SecretKey {
    val store = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
    (store.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
    val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
    generator.init(
      KeyGenParameterSpec.Builder(
        KEY_ALIAS,
        KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
      )
        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
        .setKeySize(256)
        .build(),
    )
    return generator.generateKey()
  }

  private fun encrypt(value: String): String? = runCatching {
    val cipher = Cipher.getInstance(TRANSFORMATION)
    cipher.init(Cipher.ENCRYPT_MODE, secretKey())
    val iv = cipher.iv
    val bytes = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
    val packed = ByteArray(1 + iv.size + bytes.size)
    packed[0] = iv.size.toByte()
    System.arraycopy(iv, 0, packed, 1, iv.size)
    System.arraycopy(bytes, 0, packed, 1 + iv.size, bytes.size)
    Base64.encodeToString(packed, Base64.NO_WRAP)
  }.onFailure { Log.w(TAG, "加密令牌失败", it) }.getOrNull()

  private fun decrypt(key: String): String? {
    val stored = prefs.getString(key, null) ?: return null
    return runCatching {
      val packed = Base64.decode(stored, Base64.NO_WRAP)
      val ivSize = packed[0].toInt() and 0xFF
      require(ivSize in 1..32 && packed.size > 1 + ivSize) { "密文长度不对" }
      val iv = packed.copyOfRange(1, 1 + ivSize)
      val body = packed.copyOfRange(1 + ivSize, packed.size)
      val cipher = Cipher.getInstance(TRANSFORMATION)
      cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, iv))
      String(cipher.doFinal(body), Charsets.UTF_8)
    }.onFailure {
      // 密钥被系统作废或密文损坏：当作没有登录，清掉这条坏数据
      Log.w(TAG, "解密令牌失败，按未登录处理", it)
      prefs.edit().remove(key).apply()
    }.getOrNull()
  }

  private companion object {
    const val TAG = "AccountStore"
    const val ANDROID_KEYSTORE = "AndroidKeyStore"
    const val KEY_ALIAS = "auralore-token"
    const val TRANSFORMATION = "AES/GCM/NoPadding"

    const val KEY_ACCESS_TOKEN = "access-token"
    const val KEY_REFRESH_TOKEN = "refresh-token"
    const val KEY_EXPIRES_AT = "expires-at"
    const val KEY_SCOPE = "scope"
    const val KEY_USER = "user"
    const val KEY_REPO_READY = "repo-ready"
    const val KEY_LAST_BACKUP = "last-backup"
    const val KEY_AUTO_BACKUP = "auto-backup"
    const val KEY_LAST_DIGEST = "last-backup-digest"
    const val KEY_LAST_LOGIN = "last-backup-login"
  }
}

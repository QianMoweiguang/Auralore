package com.novel.demo.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString

/** 模型接口协议：OpenAI 兼容的 /chat/completions，或 Anthropic 兼容的 /v1/messages */
@Serializable
enum class ApiProtocol(val value: String) {
  @SerialName("openai")
  OPENAI("openai"),

  @SerialName("anthropic")
  ANTHROPIC("anthropic");

  companion object {
    fun from(value: String?): ApiProtocol = if (value == ANTHROPIC.value) ANTHROPIC else OPENAI
  }
}

enum class Locale(val value: String) {
  ZH("zh-CN"),
  EN("en-US");

  companion object {
    fun from(value: String?): Locale = if (value == EN.value) EN else ZH
  }
}

enum class ThemePreference(val value: String) {
  LIGHT("light"),
  DARK("dark"),
  SYSTEM("system");

  companion object {
    fun from(value: String?): ThemePreference = when (value) {
      LIGHT.value -> LIGHT
      DARK.value -> DARK
      else -> SYSTEM
    }
  }
}

/** 上下文上限兜底值：多数自建服务默认 32k，模型侧返回上限时以模型侧为准 */
const val DEFAULT_CONTEXT_LIMIT = 32768

/**
 * 本机设置：模型地址、协议、密钥、模型名、上下文上限、语言、主题。
 * 用 SharedPreferences 落盘，字段语义与 Web 端 src/services/settings.ts 一致。
 */
class SettingsRepository(context: Context) {

  private val prefs = context.getSharedPreferences("novel-settings", Context.MODE_PRIVATE)

  var baseUrl by mutableStateOf(prefs.getString(KEY_BASE_URL, null) ?: "https://api.deepseek.com")
    private set

  var protocol by mutableStateOf(ApiProtocol.from(prefs.getString(KEY_PROTOCOL, null)))
    private set

  /** 关闭后请求不带鉴权头，用于本地或内网免密钥服务 */
  var useApiKey by mutableStateOf(prefs.getString(KEY_USE_API_KEY, null) != "false")
    private set

  var apiKey by mutableStateOf(prefs.getString(KEY_API_KEY, null))
    private set

  var model by mutableStateOf(prefs.getString(KEY_MODEL, null) ?: "deepseek-chat")
    private set

  /** 模型列表里声明的上下文上限；模型侧没有返回时为 null */
  var modelContextLimit by mutableStateOf(readInt(KEY_MODEL_CONTEXT_LIMIT))
    private set

  /** 模型侧没有返回上下文上限时使用的兜底值 */
  var contextLimit by mutableStateOf(readInt(KEY_CONTEXT_LIMIT) ?: DEFAULT_CONTEXT_LIMIT)
    private set

  var locale by mutableStateOf(Locale.from(prefs.getString(KEY_LOCALE, null)))
    private set

  var themePreference by mutableStateOf(ThemePreference.from(prefs.getString(KEY_THEME, null)))
    private set

  /** 已保存的模型供应商，可以随时切换到其中一家 */
  var providers by mutableStateOf(readProviders())
    private set

  /** 当前正在用的那一家；为空表示还在用上面那套直接填的地址 */
  var activeProviderId by mutableStateOf(prefs.getString(KEY_ACTIVE_PROVIDER, null) ?: "")
    private set

  /** 是否允许模型调用工具查询项目数据（人物位置与状态、日历日期、世界观与道具、日记与历史记录） */
  var toolsEnabled by mutableStateOf(prefs.getString(KEY_TOOLS_ENABLED, null) != "false")
    private set

  /** 采样温度；null 表示不向服务端传 temperature，使用模型默认值 */
  var temperature by mutableStateOf(prefs.getString(KEY_TEMPERATURE, null)?.toDoubleOrNull())
    private set

  /** 主页背景图的文件名；null 表示没有设置 */
  var homeBackground by mutableStateOf(prefs.getString(KEY_HOME_BACKGROUND, null))
    private set

  private fun readInt(key: String): Int? =
    prefs.getString(key, null)?.toIntOrNull()?.takeIf { it > 0 }
  private fun readProviders(): List<Provider> {
    val raw = prefs.getString(KEY_PROVIDERS, null) ?: return emptyList()
    return runCatching { AppJson.decodeFromString<List<Provider>>(raw) }.getOrDefault(emptyList())
  }

  private fun persistProviders() {
    prefs.edit().putString(KEY_PROVIDERS, AppJson.encodeToString(providers)).apply()
  }

  /** 把改动同步给当前正在用的那家，改了地址切回去还在 */
  private fun syncActiveProvider(transform: (Provider) -> Provider) {
    if (activeProviderId.isEmpty()) {
      return
    }
    val current = activeProvider(providers, activeProviderId) ?: return
    val updated = upsertProvider(providers, transform(current))
    if (updated != providers) {
      providers = updated
      persistProviders()
    }
  }

  fun updateBaseUrl(value: String) {
    baseUrl = value
    prefs.edit().putString(KEY_BASE_URL, value).apply()
    syncActiveProvider { it.copy(baseUrl = value) }
  }

  fun updateProtocol(value: ApiProtocol) {
    protocol = value
    prefs.edit().putString(KEY_PROTOCOL, value.value).apply()
    syncActiveProvider { it.copy(protocol = value) }
  }

  fun updateUseApiKey(value: Boolean) {
    useApiKey = value
    prefs.edit().putString(KEY_USE_API_KEY, value.toString()).apply()
  }

  fun updateApiKey(value: String?) {
    apiKey = value
    prefs.edit().putString(KEY_API_KEY, value).apply()
  }

  fun updateModel(value: String, contextLimit: Int? = null) {
    model = value
    modelContextLimit = contextLimit
    prefs.edit()
      .putString(KEY_MODEL, value)
      .putString(KEY_MODEL_CONTEXT_LIMIT, contextLimit?.takeIf { it > 0 }?.toString())
      .apply()
    syncActiveProvider { it.copy(model = value) }
  }

  fun updateContextLimit(value: Int) {
    val normalized = if (value > 0) value else DEFAULT_CONTEXT_LIMIT
    contextLimit = normalized
    prefs.edit().putString(KEY_CONTEXT_LIMIT, normalized.toString()).apply()
  }

  fun updateLocale(value: Locale) {
    locale = value
    prefs.edit().putString(KEY_LOCALE, value.value).apply()
  }

  fun updateThemePreference(value: ThemePreference) {
    themePreference = value
    prefs.edit().putString(KEY_THEME, value.value).apply()
  }

  fun updateToolsEnabled(value: Boolean) {
    toolsEnabled = value
    prefs.edit().putString(KEY_TOOLS_ENABLED, value.toString()).apply()
  }

  fun updateTemperature(value: Double?) {
    val normalized = value?.let { (kotlin.math.round(it * 10.0) / 10.0).coerceIn(0.0, 2.0) }
    temperature = normalized
    prefs.edit().apply {
      if (normalized == null) remove(KEY_TEMPERATURE) else putString(KEY_TEMPERATURE, normalized.toString())
    }.apply()
  }

  /** 换一张主页背景图；传 null 就是清掉 */
  fun updateHomeBackground(value: String?) {
    homeBackground = value
    prefs.edit().apply {
      if (value == null) remove(KEY_HOME_BACKGROUND) else putString(KEY_HOME_BACKGROUND, value)
    }.apply()
  }

  // ---------- 备份与恢复 ----------

  /**
   * 备份用的设置快照：除了密钥，什么都带上。
   *
   * 密钥（全局密钥与每家供应商的专属密钥）绝不进备份：备份落在仓库里，
   * 哪怕是私有仓库，也不该再多一份密钥的副本。
   */
  fun snapshot(): SettingsSnapshot = SettingsSnapshot(
    baseUrl = baseUrl,
    protocol = protocol.value,
    useApiKey = useApiKey,
    model = model,
    modelContextLimit = modelContextLimit,
    contextLimit = contextLimit,
    locale = locale.value,
    theme = themePreference.value,
    providers = providers.map { provider ->
      ProviderSnapshot(
        id = provider.id,
        name = provider.name,
        baseUrl = provider.baseUrl,
        protocol = provider.protocol.value,
        model = provider.model,
      )
    },
    activeProviderId = activeProviderId,
    toolsEnabled = toolsEnabled,
    temperature = temperature,
    homeBackground = homeBackground,
  )

  /**
   * 把云端备份里的设置写回本机；本机的密钥一律保留。
   *
   * 供应商按 id 对上：同 id 的沿用本机那家自己的密钥，云端新出现的供应商密钥为空，
   * 需要用户自己补一次。
   */
  fun applySnapshot(value: SettingsSnapshot) {
    // 先把供应商列表合并好、定下当前用的是哪家，再套用地址、协议与模型：
    // 反过来的话，这些设置会先写进本机「正在用的那家」，把本机独有的供应商配置改掉
    providers = mergeProvidersKeepingKeys(providers, value.providers)
    persistProviders()
    val active = value.activeProviderId.takeIf { id -> providers.any { it.id == id } }.orEmpty()
    activeProviderId = active
    prefs.edit().putString(KEY_ACTIVE_PROVIDER, active).apply()
    updateBaseUrl(value.baseUrl)
    updateProtocol(ApiProtocol.from(value.protocol))
    updateUseApiKey(value.useApiKey)
    updateModel(value.model, value.modelContextLimit)
    updateContextLimit(value.contextLimit)
    updateLocale(Locale.from(value.locale))
    updateThemePreference(ThemePreference.from(value.theme))
    updateToolsEnabled(value.toolsEnabled)
    updateTemperature(value.temperature)
    updateHomeBackground(value.homeBackground)
  }

  /** 从磁盘把设置重新读一遍；云端恢复直接改了存储，界面上的状态要跟着刷新 */
  fun reload() {
    baseUrl = prefs.getString(KEY_BASE_URL, null) ?: "https://api.deepseek.com"
    protocol = ApiProtocol.from(prefs.getString(KEY_PROTOCOL, null))
    useApiKey = prefs.getString(KEY_USE_API_KEY, null) != "false"
    apiKey = prefs.getString(KEY_API_KEY, null)
    model = prefs.getString(KEY_MODEL, null) ?: "deepseek-chat"
    modelContextLimit = readInt(KEY_MODEL_CONTEXT_LIMIT)
    contextLimit = readInt(KEY_CONTEXT_LIMIT) ?: DEFAULT_CONTEXT_LIMIT
    locale = Locale.from(prefs.getString(KEY_LOCALE, null))
    themePreference = ThemePreference.from(prefs.getString(KEY_THEME, null))
    providers = readProviders()
    activeProviderId = prefs.getString(KEY_ACTIVE_PROVIDER, null) ?: ""
    toolsEnabled = prefs.getString(KEY_TOOLS_ENABLED, null) != "false"
    temperature = prefs.getString(KEY_TEMPERATURE, null)?.toDoubleOrNull()
    homeBackground = prefs.getString(KEY_HOME_BACKGROUND, null)
  }

  /** 当前生效的鉴权密钥：关闭密钥开关时不带任何鉴权头；活跃供应商配了专属密钥时优先使用 */
  fun effectiveApiKey(): String? {
    if (!useApiKey) return null
    val providerKey = activeProvider(providers, activeProviderId)?.apiKey?.trim()?.takeIf { it.isNotEmpty() }
    return providerKey ?: apiKey?.trim()?.takeIf { it.isNotEmpty() }
  }

  /** 新增或修改一家供应商；改的正好是在用的那家时，当前的地址与模型也跟着变 */
  fun saveProvider(provider: Provider) {
    providers = upsertProvider(providers, provider)
    persistProviders()
    if (provider.id == activeProviderId) {
      applyToCurrent(provider)
    }
  }

  /** 切到另一家供应商：地址、协议、模型立刻换成那家的 */
  fun selectProvider(id: String) {
    val provider = activeProvider(providers, id) ?: return
    activeProviderId = id
    prefs.edit().putString(KEY_ACTIVE_PROVIDER, id).apply()
    applyToCurrent(provider)
  }

  /** 删掉一家供应商；删的是在用的那家时保留当前地址，避免应用立刻连不上 */
  fun deleteProvider(id: String) {
    providers = removeProvider(providers, id)
    persistProviders()
    if (activeProviderId == id) {
      activeProviderId = ""
      prefs.edit().putString(KEY_ACTIVE_PROVIDER, "").apply()
    }
  }

  private fun applyToCurrent(provider: Provider) {
    baseUrl = provider.baseUrl
    protocol = provider.protocol
    model = provider.model
    // 上下文上限是模型自己的，换一家要重新获取，不能留着上一家的
    modelContextLimit = null
    prefs.edit()
      .putString(KEY_BASE_URL, provider.baseUrl)
      .putString(KEY_PROTOCOL, provider.protocol.value)
      .putString(KEY_MODEL, provider.model)
      .remove(KEY_MODEL_CONTEXT_LIMIT)
      .apply()
  }

  private companion object {
    const val KEY_BASE_URL = "novel:base-url"
    const val KEY_PROTOCOL = "novel:protocol"
    const val KEY_USE_API_KEY = "novel:use-api-key"
    const val KEY_API_KEY = "novel:api-key"
    const val KEY_MODEL = "novel:model"
    const val KEY_MODEL_CONTEXT_LIMIT = "novel:model-context-limit"
    const val KEY_CONTEXT_LIMIT = "novel:context-limit"
    const val KEY_LOCALE = "novel:locale"
    const val KEY_THEME = "novel:theme-preference"
    const val KEY_PROVIDERS = "novel:providers"
    const val KEY_ACTIVE_PROVIDER = "novel:active-provider"
    const val KEY_TOOLS_ENABLED = "novel:tools-enabled"
    const val KEY_TEMPERATURE = "novel:temperature"
    const val KEY_HOME_BACKGROUND = "novel:home-background"
  }
}

package com.novel.demo.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import android.net.Uri
import com.novel.demo.app.NovelViewModel
import com.novel.demo.data.ApiProtocol
import com.novel.demo.data.Locale
import com.novel.demo.data.Provider
import com.novel.demo.data.ThemePreference
import com.novel.demo.data.newProviderId
import com.novel.demo.llm.ModelInfo
import java.util.Locale as JavaLocale
import kotlinx.coroutines.launch

@Composable
fun SettingsDialog(
  vm: NovelViewModel,
  onDismiss: () -> Unit,
  onExport: () -> Unit,
  onImport: () -> Unit,
) {
  val s = LocalStrings.current
  val settings = vm.settings
  val scope = rememberCoroutineScope()

  var baseUrl by remember { mutableStateOf(settings.baseUrl) }
  var modelName by remember { mutableStateOf(settings.model) }
  var apiKey by remember { mutableStateOf(settings.apiKey.orEmpty()) }
  var showApiKey by remember { mutableStateOf(false) }
  var contextLimitText by remember { mutableStateOf(settings.contextLimit.toString()) }
  var models by remember { mutableStateOf<List<ModelInfo>>(emptyList()) }
  var loadingModels by remember { mutableStateOf(false) }
  var modelError by remember { mutableStateOf<String?>(null) }
  var editingProvider by remember { mutableStateOf<Provider?>(null) }
  var removingProvider by remember { mutableStateOf<Provider?>(null) }

  // 主页背景图：选一张图片复制进应用目录
  val homeWallpaperPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
    if (uri != null) {
      vm.setHomeBackground(uri)
    }
  }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(s["settings.title"]) },
    text = {
      Column(
        modifier = Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Text(s["settings.model"], style = MaterialTheme.typography.titleSmall)

        // 模型供应商：可以保存多家，随时切换，每家可配独立密钥
        Text(s["settings.providers"], style = MaterialTheme.typography.labelMedium)
        Text(
          text = s["settings.providers.hint"],
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (settings.providers.isEmpty()) {
          Text(
            text = s["settings.providers.empty"],
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        settings.providers.forEach { provider ->
          Column(
            modifier = Modifier
              .fillMaxWidth()
              .padding(vertical = 4.dp),
          ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = provider.name.ifBlank { provider.baseUrl },
                  style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                  text = provider.summary,
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
              if (provider.id == settings.activeProviderId) {
                Text(
                  text = s["settings.provider.active"],
                  style = MaterialTheme.typography.labelMedium,
                  color = MaterialTheme.colorScheme.primary,
                )
              } else {
                TextButton(onClick = {
                  settings.selectProvider(provider.id)
                  baseUrl = provider.baseUrl
                  modelName = provider.model
                  models = emptyList()
                  modelError = null
                }) { Text(s["settings.provider.use"]) }
              }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
              TextButton(onClick = { editingProvider = provider }) { Text(s["settings.provider.edit"]) }
              TextButton(onClick = { removingProvider = provider }) { Text(s["settings.provider.delete"]) }
            }
          }
        }
        OutlinedButton(onClick = {
          editingProvider = Provider(
            id = newProviderId(),
            name = "",
            baseUrl = settings.baseUrl,
            protocol = settings.protocol,
            model = settings.model,
          )
        }) { Text(s["settings.provider.add"]) }

        OutlinedTextField(
          value = baseUrl,
          onValueChange = {
            baseUrl = it
            settings.updateBaseUrl(it)
          },
          label = { Text(s["settings.baseUrl"]) },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
        Text(s["settings.protocol"], style = MaterialTheme.typography.labelMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          FilterChip(
            selected = settings.protocol == ApiProtocol.OPENAI,
            onClick = { settings.updateProtocol(ApiProtocol.OPENAI) },
            label = { Text(s["settings.protocol.openai"]) },
          )
          FilterChip(
            selected = settings.protocol == ApiProtocol.ANTHROPIC,
            onClick = { settings.updateProtocol(ApiProtocol.ANTHROPIC) },
            label = { Text(s["settings.protocol.anthropic"]) },
          )
        }
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Text(s["settings.useApiKey"], style = MaterialTheme.typography.bodyMedium)
          Switch(
            checked = settings.useApiKey,
            onCheckedChange = { settings.updateUseApiKey(it) },
          )
        }
        Text(
          text = s["settings.useApiKey.hint"],
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (settings.useApiKey) {
          OutlinedTextField(
            value = apiKey,
            onValueChange = {
              apiKey = it
              settings.updateApiKey(it.ifBlank { null })
            },
            label = { Text(s["settings.apiKey"]) },
            singleLine = true,
            visualTransformation = if (showApiKey) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = {
              IconButton(onClick = { showApiKey = !showApiKey }) {
                Icon(
                  imageVector = if (showApiKey) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                  contentDescription = null,
                  modifier = Modifier.size(18.dp),
                )
              }
            },
            modifier = Modifier.fillMaxWidth(),
          )
        }
        OutlinedTextField(
          value = modelName,
          onValueChange = {
            modelName = it
            settings.updateModel(it, settings.modelContextLimit)
          },
          label = { Text(s["settings.modelName"]) },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          OutlinedButton(
            onClick = {
              loadingModels = true
              modelError = null
              scope.launch {
                runCatching { vm.fetchModels() }
                  .onSuccess { models = it }
                  .onFailure { modelError = it.message ?: it.toString() }
                loadingModels = false
              }
            },
            enabled = !loadingModels,
          ) {
            Text(if (loadingModels) s["settings.modelList.loading"] else s["settings.modelList"])
          }
          if (loadingModels) {
            CircularProgressIndicator(modifier = Modifier.padding(start = 4.dp).size(20.dp), strokeWidth = 2.dp)
          }
        }
        modelError?.let { error ->
          Text(error, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
        }
        if (models.isNotEmpty()) {
          Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            models.forEach { info ->
              Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
              ) {
                TextButton(onClick = {
                  modelName = info.id
                  settings.updateModel(info.id, info.contextLimit)
                }) { Text(info.id) }
                Text(
                  text = info.contextLimit?.toString() ?: "—",
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
            }
          }
        }
        OutlinedTextField(
          value = contextLimitText,
          onValueChange = {
            contextLimitText = it
            it.toIntOrNull()?.takeIf { value -> value > 0 }?.let { value -> settings.updateContextLimit(value) }
          },
          label = { Text(s["settings.contextLimit"]) },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
        Text(
          text = s["settings.contextLimit.hint"],
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        // 创作采样温度
        val temp = settings.temperature
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Text(s["settings.temperature"], style = MaterialTheme.typography.bodyMedium)
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
              text = temp?.let { String.format(JavaLocale.US, "%.1f", it) } ?: s["settings.temperature.default"],
              style = MaterialTheme.typography.labelMedium,
              color = MaterialTheme.colorScheme.primary,
            )
            if (temp != null) {
              TextButton(onClick = { settings.updateTemperature(null) }) {
                Text(s["common.reset"], style = MaterialTheme.typography.labelSmall)
              }
            }
          }
        }
        Slider(
          value = (temp ?: 0.8).toFloat(),
          onValueChange = { settings.updateTemperature(it.toDouble()) },
          valueRange = 0.1f..1.5f,
          steps = 13,
        )
        Text(
          text = s["settings.temperature.hint"],
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Text(s["settings.tools"], style = MaterialTheme.typography.bodyMedium)
          Switch(
            checked = settings.toolsEnabled,
            onCheckedChange = { settings.updateToolsEnabled(it) },
          )
        }
        Text(
          text = s["settings.tools.hint"],
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Text(s["settings.language"], style = MaterialTheme.typography.titleSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          FilterChip(
            selected = settings.locale == Locale.ZH,
            onClick = { settings.updateLocale(Locale.ZH) },
            label = { Text("中文") },
          )
          FilterChip(
            selected = settings.locale == Locale.EN,
            onClick = { settings.updateLocale(Locale.EN) },
            label = { Text("English") },
          )
        }

        Text(s["settings.theme"], style = MaterialTheme.typography.titleSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          FilterChip(
            selected = settings.themePreference == ThemePreference.LIGHT,
            onClick = { settings.updateThemePreference(ThemePreference.LIGHT) },
            label = { Text(s["settings.theme.light"]) },
          )
          FilterChip(
            selected = settings.themePreference == ThemePreference.DARK,
            onClick = { settings.updateThemePreference(ThemePreference.DARK) },
            label = { Text(s["settings.theme.dark"]) },
          )
          FilterChip(
            selected = settings.themePreference == ThemePreference.SYSTEM,
            onClick = { settings.updateThemePreference(ThemePreference.SYSTEM) },
            label = { Text(s["settings.theme.system"]) },
          )
        }

        Text(s["wallpaper.title"], style = MaterialTheme.typography.titleSmall)
        Text(s["wallpaper.home"], style = MaterialTheme.typography.bodyMedium)
        Text(
          text = s["wallpaper.home.hint"],
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedButton(onClick = { homeWallpaperPicker.launch("image/*") }) { Text(s["wallpaper.pick"]) }
          if (settings.homeBackground != null) {
            TextButton(onClick = { vm.setHomeBackground(null) }) { Text(s["wallpaper.clear"]) }
          }
        }

        Text(s["settings.data"], style = MaterialTheme.typography.titleSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          Button(onClick = onExport) { Text(s["settings.export"]) }
          OutlinedButton(onClick = onImport) { Text(s["settings.import"]) }
        }
      }
    },
    confirmButton = {
      TextButton(onClick = onDismiss) { Text(s["common.close"]) }
    },
  )

  editingProvider?.let { provider ->
    ProviderEditorDialog(
      provider = provider,
      isNew = provider.name.isBlank() && settings.providers.none { it.id == provider.id },
      onDismiss = { editingProvider = null },
      onSave = { updated ->
        settings.saveProvider(updated)
        if (updated.id == settings.activeProviderId) {
          baseUrl = updated.baseUrl
          modelName = updated.model
        }
        editingProvider = null
      },
    )
  }

  removingProvider?.let { provider ->
    AlertDialog(
      onDismissRequest = { removingProvider = null },
      title = { Text(s["settings.provider.delete"]) },
      text = { Text(s["settings.provider.delete.confirm"]) },
      confirmButton = {
        TextButton(onClick = {
          settings.deleteProvider(provider.id)
          removingProvider = null
        }) { Text(s["settings.provider.delete"]) }
      },
      dismissButton = {
        TextButton(onClick = { removingProvider = null }) { Text(s["common.cancel"]) }
      },
    )
  }
}

/** 供应商编辑：名称、地址、协议、默认模型与可选专属密钥 */
@Composable
private fun ProviderEditorDialog(
  provider: Provider,
  isNew: Boolean,
  onDismiss: () -> Unit,
  onSave: (Provider) -> Unit,
) {
  val s = LocalStrings.current
  var name by remember { mutableStateOf(provider.name) }
  var url by remember { mutableStateOf(provider.baseUrl) }
  var model by remember { mutableStateOf(provider.model) }
  var protocol by remember { mutableStateOf(provider.protocol) }
  var key by remember { mutableStateOf(provider.apiKey.orEmpty()) }
  var showKey by remember { mutableStateOf(false) }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(if (isNew) s["settings.provider.title.add"] else s["settings.provider.title.edit"]) },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
          value = name,
          onValueChange = { name = it },
          label = { Text(s["settings.provider.name"]) },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
          value = url,
          onValueChange = { url = it },
          label = { Text(s["settings.provider.baseUrl"]) },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
        Text(s["settings.protocol"], style = MaterialTheme.typography.labelMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          FilterChip(
            selected = protocol == ApiProtocol.OPENAI,
            onClick = { protocol = ApiProtocol.OPENAI },
            label = { Text(s["settings.protocol.openai"]) },
          )
          FilterChip(
            selected = protocol == ApiProtocol.ANTHROPIC,
            onClick = { protocol = ApiProtocol.ANTHROPIC },
            label = { Text(s["settings.protocol.anthropic"]) },
          )
        }
        OutlinedTextField(
          value = model,
          onValueChange = { model = it },
          label = { Text(s["settings.provider.model"]) },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
          value = key,
          onValueChange = { key = it },
          label = { Text(s["settings.provider.apiKey"]) },
          singleLine = true,
          visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
          trailingIcon = {
            IconButton(onClick = { showKey = !showKey }) {
              Icon(
                imageVector = if (showKey) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
              )
            }
          },
          modifier = Modifier.fillMaxWidth(),
        )
      }
    },
    confirmButton = {
      TextButton(onClick = {
        onSave(
          provider.copy(
            name = name.trim(),
            baseUrl = url.trim(),
            protocol = protocol,
            model = model.trim(),
            apiKey = key.trim().ifEmpty { null },
          )
        )
      }) { Text(s["common.save"]) }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) { Text(s["common.cancel"]) }
    },
  )
}

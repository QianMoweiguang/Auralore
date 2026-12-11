package com.novel.demo.ui

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.novel.demo.data.ThemePreference

/**
 * 配色取自 chat-demo 的 design token：
 * 品牌蓝 #3964FE、气泡 #EDF3FE、中性字色 #0F1115 / #61666B、细边框 rgba(0,0,0,0.1)。
 */
private val LightColors = lightColorScheme(
  primary = Color(0xFF3964FE),
  onPrimary = Color.White,
  primaryContainer = Color(0xFFEDF3FE),
  onPrimaryContainer = Color(0xFF0F1115),
  secondary = Color(0xFF61666B),
  onSecondary = Color.White,
  secondaryContainer = Color(0xFFF1F3F5),
  onSecondaryContainer = Color(0xFF0F1115),
  background = Color(0xFFFFFFFF),
  onBackground = Color(0xFF0F1115),
  surface = Color(0xFFFFFFFF),
  onSurface = Color(0xFF0F1115),
  surfaceVariant = Color(0xFFF9FAFB),
  onSurfaceVariant = Color(0xFF61666B),
  surfaceContainerLowest = Color(0xFFFFFFFF),
  surfaceContainerLow = Color(0xFFF9FAFB),
  surfaceContainer = Color(0xFFF9FAFB),
  surfaceContainerHigh = Color(0xFFF1F3F5),
  surfaceContainerHighest = Color(0xFFEBEEF2),
  outline = Color(0x1A000000),
  outlineVariant = Color(0x0D000000),
  error = Color(0xFFEC1313),
  onError = Color.White,
  errorContainer = Color(0x0DEC1313),
  onErrorContainer = Color(0xFFEC1313),
)

private val DarkColors = darkColorScheme(
  primary = Color(0xFF5686FE),
  onPrimary = Color(0xFF0F1115),
  primaryContainer = Color(0xFF2C2C2E),
  onPrimaryContainer = Color(0xFFF9FAFB),
  secondary = Color(0xFFCFD3D6),
  onSecondary = Color(0xFF151517),
  secondaryContainer = Color(0xFF1B1B1C),
  onSecondaryContainer = Color(0xFFF9FAFB),
  background = Color(0xFF151517),
  onBackground = Color(0xFFF9FAFB),
  surface = Color(0xFF151517),
  onSurface = Color(0xFFF9FAFB),
  surfaceVariant = Color(0xFF1B1B1C),
  onSurfaceVariant = Color(0xFFCFD3D6),
  surfaceContainerLowest = Color(0xFF0F1115),
  surfaceContainerLow = Color(0xFF151517),
  surfaceContainer = Color(0xFF1B1B1C),
  surfaceContainerHigh = Color(0xFF2C2C2E),
  surfaceContainerHighest = Color(0xFF353638),
  outline = Color(0x1FFFFFFF),
  outlineVariant = Color(0x14FFFFFF),
  error = Color(0xFFF25A5A),
  onError = Color(0xFF151517),
  errorContainer = Color(0x26F25A5A),
  onErrorContainer = Color(0xFFF25A5A),
)

/** 排版贴近 chat-demo：正文 15/28，引导气泡 14/22，说明文字 12~13。 */
private val NovelTypography = Typography(
  titleLarge = TextStyle(fontSize = 20.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold),
  titleMedium = TextStyle(fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold),
  titleSmall = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold),
  bodyLarge = TextStyle(fontSize = 15.sp, lineHeight = 28.sp),
  bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 22.sp),
  bodySmall = TextStyle(fontSize = 13.sp, lineHeight = 20.sp),
  labelLarge = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium),
  labelMedium = TextStyle(fontSize = 12.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium),
  labelSmall = TextStyle(fontSize = 11.sp, lineHeight = 16.sp),
)

@Composable
fun NovelTheme(preference: ThemePreference, content: @Composable () -> Unit) {
  val dark = when (preference) {
    ThemePreference.LIGHT -> false
    ThemePreference.DARK -> true
    ThemePreference.SYSTEM -> isSystemInDarkTheme()
  }
  val view = LocalView.current
  if (!view.isInEditMode) {
    SideEffect {
      val window = (view.context as? Activity)?.window ?: return@SideEffect
      val controller = WindowCompat.getInsetsController(window, view)
      // 状态栏与导航栏图标跟随主题深浅，避免浅色背景上出现白色图标
      controller.isAppearanceLightStatusBars = !dark
      controller.isAppearanceLightNavigationBars = !dark
    }
  }
  MaterialTheme(
    colorScheme = if (dark) DarkColors else LightColors,
    typography = NovelTypography,
    content = content,
  )
}

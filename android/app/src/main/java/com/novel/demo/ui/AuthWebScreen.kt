package com.novel.demo.ui

import android.annotation.SuppressLint
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView

/**
 * 应用内授权页：设备码登录时把 GitHub 的授权页直接开在应用里。
 *
 * 用户在这个页面里输入登录码并确认，宿主那边的轮询拿到令牌后
 * [com.novel.demo.app.AuthStage] 就不再是 Waiting，这个页面随之自己关掉，
 * 用户不用手动切回应用。
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun AuthWebScreen(
  userCode: String,
  verificationUri: String,
  remainingSeconds: Int,
  onCopyCode: () -> Unit,
  onClose: () -> Unit,
) {
  val s = LocalStrings.current
  val context = LocalContext.current
  val webView = remember {
    WebView(context).apply {
      settings.javaScriptEnabled = true
      settings.domStorageEnabled = true
      settings.userAgentString = settings.userAgentString + " Auralore"
      webViewClient = WebViewClient()
      loadUrl(verificationUri)
    }
  }
  DisposableEffect(webView) {
    onDispose { webView.destroy() }
  }

  // 返回键先让网页后退，网页没得退了才关掉这个页面
  BackHandler(enabled = true) {
    if (webView.canGoBack()) webView.goBack() else onClose()
  }

  Column(
    modifier = Modifier
      .fillMaxSize()
      .background(MaterialTheme.colorScheme.background)
      .statusBarsPadding()
      .navigationBarsPadding(),
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(start = 16.dp, end = 4.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = s["auth.page.title"],
          style = MaterialTheme.typography.titleMedium,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Text(
          text = s["auth.page.code"].replace("%s", userCode),
          style = MaterialTheme.typography.labelLarge,
          fontWeight = FontWeight.SemiBold,
          color = MaterialTheme.colorScheme.primary,
        )
      }
      Text(
        text = s["profile.code.remain"].replace("%d", remainingSeconds.toString()),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Spacer(Modifier.width(4.dp))
      IconButton(onClick = onCopyCode) {
        Icon(Icons.Default.ContentCopy, contentDescription = s["profile.copy"], modifier = Modifier.size(20.dp))
      }
      IconButton(onClick = onClose) {
        Icon(Icons.Default.Close, contentDescription = s["common.close"], modifier = Modifier.size(20.dp))
      }
    }
    Text(
      text = s["auth.page.hint"],
      style = MaterialTheme.typography.labelSmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.padding(horizontal = 16.dp),
    )
    Spacer(Modifier.height(6.dp))
    AndroidView(
      factory = { webView },
      modifier = Modifier
        .fillMaxWidth()
        .weight(1f),
    )
  }
}

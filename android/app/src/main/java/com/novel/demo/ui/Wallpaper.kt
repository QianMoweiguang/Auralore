package com.novel.demo.ui

import android.graphics.BitmapFactory
import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.novel.demo.data.WallpaperStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 背景图铺在最底层，上面盖一层半透明的底色，保证文字还看得清。
 *
 * 背景图可能是**界面截图**：不处理的话，等于两层界面叠在一起，正文读起来全是重影。
 * 所以先把图磨糊（Android 12 起能真模糊），糊过之后只剩一层颜色，底下是什么已经不重要了；
 * 更老的系统磨不了，就靠底色压得重一点。
 *
 * 图片在后台线程解码，没设背景图或者文件不在时什么都不画。
 */
@Composable
internal fun WallpaperBackground(
  fileName: String?,
  modifier: Modifier = Modifier,
  scrim: Float = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) 0.66f else 0.82f,
) {
  val context = LocalContext.current
  val bitmap = produceState<ImageBitmap?>(initialValue = null, fileName) {
    value = withContext(Dispatchers.IO) {
      WallpaperStore.fileOf(context, fileName)?.let { file ->
        runCatching { BitmapFactory.decodeFile(file.absolutePath)?.asImageBitmap() }.getOrNull()
      }
    }
  }.value
  if (bitmap == null) {
    return
  }
  val blur = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Modifier.blur(30.dp) else Modifier
  Box(modifier = modifier) {
    Image(
      bitmap = bitmap,
      contentDescription = null,
      contentScale = ContentScale.Crop,
      modifier = Modifier
        .fillMaxSize()
        .then(blur),
    )
    Box(
      modifier = Modifier
        .fillMaxSize()
        .background(MaterialTheme.colorScheme.background.copy(alpha = scrim)),
    )
  }
}

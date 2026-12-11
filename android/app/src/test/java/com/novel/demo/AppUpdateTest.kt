package com.novel.demo

import com.novel.demo.github.UpdateManifest
import com.novel.demo.github.UpdatePolicy
import com.novel.demo.github.UpdateSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 应用更新：判断与校验的规矩。
 *
 * 更新源是固定的公开仓，app 从那儿读一份清单，按清单下载新的安装包。
 * 这里盖住的是那些"错了就装错应用"的地方：版本号比较、清单解析、校验值。
 */
class AppUpdateTest {

  // ---------- 版本号比较 ----------

  @Test
  fun `远端版本更大才算有更新`() {
    assertTrue(UpdatePolicy.isNewer(4, 3))
    assertTrue(UpdatePolicy.isNewer(10, 9))
  }

  @Test
  fun `版本一样或者更小就没有更新`() {
    assertFalse(UpdatePolicy.isNewer(3, 3))
    assertFalse(UpdatePolicy.isNewer(2, 3))
  }

  @Test
  fun `清单里没有版本号就不算更新`() {
    assertFalse(UpdatePolicy.isNewer(0, 3))
    assertFalse(UpdatePolicy.isNewer(-1, 3))
  }

  // ---------- 清单能不能用 ----------

  @Test
  fun `清单要版本号和安装包路径都在`() {
    assertFalse(UpdatePolicy.isUsable(null))
    assertFalse(UpdatePolicy.isUsable(UpdateManifest(versionCode = 0)))
    assertFalse(UpdatePolicy.isUsable(UpdateManifest(versionCode = 4, apkPath = "  ")))
    assertTrue(UpdatePolicy.isUsable(UpdateManifest(versionCode = 4, apkPath = "auralore/apk/auralore.apk")))
  }

  // ---------- 清单解析 ----------

  @Test
  fun `清单能读出版本号说明与校验值`() {
    val text = """
      {"versionCode": 4, "versionName": "V4", "notes": "讨论模式修好了", "sha256": "abc123", "size": 20007298}
    """.trimIndent()
    val manifest = UpdatePolicy.parseManifest(text)
    assertNotNull(manifest)
    assertEquals(4, manifest!!.versionCode)
    assertEquals("V4", manifest.versionName)
    assertEquals("讨论模式修好了", manifest.notes)
    assertEquals("abc123", manifest.sha256)
    assertEquals(20007298L, manifest.size)
    // 没写安装包路径时用默认那个
    assertEquals(UpdateSource.APK_PATH, manifest.apkPath)
  }

  @Test
  fun `清单里多余的字段不影响解析`() {
    val text = """{"versionCode": 5, "versionName": "V5", "以后新加的字段": {"随便": 1}}"""
    val manifest = UpdatePolicy.parseManifest(text)
    assertNotNull(manifest)
    assertEquals(5, manifest!!.versionCode)
  }

  @Test
  fun `清单坏了就当没有更新`() {
    assertNull(UpdatePolicy.parseManifest("这不是 JSON"))
    assertNull(UpdatePolicy.parseManifest(""))
    // 版本号不是数字也读不出来
    assertNull(UpdatePolicy.parseManifest("""{"versionCode": "四"}"""))
  }

  // ---------- 校验值 ----------

  @Test
  fun `校验值算得对`() {
    assertEquals(
      "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
      UpdatePolicy.sha256Of("abc".toByteArray()),
    )
    assertEquals(
      "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
      UpdatePolicy.sha256Of(ByteArray(0)),
    )
  }

  @Test
  fun `校验值是十六进制不会写成负数`() {
    val hex = UpdatePolicy.sha256Of(byteArrayOf(0xff.toByte(), 0x01))
    assertEquals(64, hex.length)
    assertTrue(hex.all { it in "0123456789abcdef" })
  }

  @Test
  fun `校验值对不上就拦下来`() {
    assertTrue(UpdatePolicy.matchesSha256("ABC123", "abc123"))
    assertTrue(UpdatePolicy.matchesSha256(" abc123 ", "abc123"))
    assertFalse(UpdatePolicy.matchesSha256("abc123", "def456"))
  }

  @Test
  fun `清单没写校验值就跳过这一步`() {
    assertTrue(UpdatePolicy.matchesSha256("", "随便什么"))
    assertTrue(UpdatePolicy.matchesSha256("   ", "随便什么"))
  }

  // ---------- 大小与进度 ----------

  @Test
  fun `大小写成人看的样子`() {
    assertEquals("", UpdatePolicy.formatSize(0))
    assertEquals("512 B", UpdatePolicy.formatSize(512))
    assertEquals("2.0 KB", UpdatePolicy.formatSize(2048))
    assertEquals("5.0 MB", UpdatePolicy.formatSize(5L * 1024 * 1024))
  }

  @Test
  fun `进度按百分比算`() {
    assertEquals(0, UpdatePolicy.percent(0, 0))
    assertEquals(50, UpdatePolicy.percent(50, 100))
    assertEquals(100, UpdatePolicy.percent(200, 100))
    assertEquals(0, UpdatePolicy.percent(10, 0))
  }

  // ---------- 更新源 ----------

  @Test
  fun `更新源指向固定的公开仓`() {
    assertEquals("QianMoweiguang", UpdateSource.OWNER)
    assertEquals("Auralore", UpdateSource.REPO)
    assertEquals(
      "https://raw.githubusercontent.com/QianMoweiguang/Auralore/main/auralore/latest.json",
      UpdateSource.manifestUrl(),
    )
    assertEquals(
      "https://raw.githubusercontent.com/QianMoweiguang/Auralore/main/auralore/apk/auralore.apk",
      UpdateSource.apkUrl(UpdateSource.APK_PATH),
    )
    assertEquals(
      "https://api.github.com/repos/QianMoweiguang/Auralore/contents/auralore/latest.json",
      UpdateSource.apiUrl(UpdateSource.MANIFEST_PATH),
    )
  }
}

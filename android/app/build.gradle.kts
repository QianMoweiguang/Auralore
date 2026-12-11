plugins {
  id("com.android.application")
  id("org.jetbrains.kotlin.android")
  id("org.jetbrains.kotlin.plugin.compose")
  id("org.jetbrains.kotlin.plugin.serialization")
}

android {
  namespace = "com.novel.demo"
  compileSdk = 35

  defaultConfig {
    applicationId = "com.novel.demo"
    minSdk = 26
    targetSdk = 35
    // 版本号：默认是这个仓库里的发布版本；临时构建别的一版可以加
    // -Pnovel.versionCode=6 -Pnovel.versionName=V6（发布脚本会以安装包里的真值为准）
    versionCode = (project.findProperty("novel.versionCode") as String?)?.toIntOrNull() ?: 5
    versionName = (project.findProperty("novel.versionName") as String?) ?: "V5"
  }

  buildTypes {
    release {
      isMinifyEnabled = false
    }
  }

  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }

  kotlinOptions {
    jvmTarget = "17"
  }

  buildFeatures {
    compose = true
  }

  packaging {
    resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
  }

  testOptions {
    unitTests.isReturnDefaultValues = true
    // -Pnovel.exportPath=... 时，单元测试会把安卓端导出的 JSON 写到该路径，供 Web 端解析器交叉校验
    unitTests.all { test ->
      test.systemProperty("novel.exportPath", (project.findProperty("novel.exportPath") as String?) ?: "")
    }
  }
}

dependencies {
  val composeBom = platform("androidx.compose:compose-bom:2024.10.01")
  implementation(composeBom)
  implementation("androidx.core:core-ktx:1.13.1")
  implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
  implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
  implementation("androidx.activity:activity-compose:1.9.3")
  implementation("androidx.compose.ui:ui")
  implementation("androidx.compose.ui:ui-graphics")
  implementation("androidx.compose.ui:ui-tooling-preview")
  implementation("androidx.compose.material3:material3")
  implementation("androidx.compose.material:material-icons-extended")
  implementation("com.squareup.okhttp3:okhttp:4.12.0")
  implementation("io.coil-kt:coil-compose:2.7.0")
  implementation("org.mozilla:rhino:1.7.15")
  implementation("org.luaj:luaj-jse:3.0.1")
  implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
  implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

  testImplementation("junit:junit:4.13.2")
  testImplementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
  testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")
}

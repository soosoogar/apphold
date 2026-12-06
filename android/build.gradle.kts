plugins { id("com.android.application"); id("org.jetbrains.kotlin.android"); id("org.jetbrains.kotlin.plugin.compose") }
android {
 namespace = "com.example.moneybook"; compileSdk = 35
 defaultConfig {
  applicationId = "com.example.moneybook"
  minSdk = 26
  targetSdk = 35
  versionCode = 1
  versionName = "0.1.0"
  val apiPort = providers.gradleProperty("moneybookApiPort").orElse("8080").get().toInt()
  buildConfigField("String", "API_BASE_URL", "\"http://10.0.2.2:$apiPort/\"")
  for (key in listOf("FCM_APP_ID", "FCM_API_KEY", "FCM_PROJECT_ID", "FCM_SENDER_ID")) {
      val value = providers.gradleProperty(key).orElse("").get()
      require(value.matches(Regex("[A-Za-z0-9_:-]*"))) { "Invalid Firebase setting: $key" }
      buildConfigField("String", key, "\"$value\"")
  }
 }
 buildFeatures { compose = true; buildConfig = true }
 compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
 kotlinOptions { jvmTarget = "17" }
}
dependencies {
 implementation("com.google.firebase:firebase-messaging:24.1.1")
 implementation("com.google.mlkit:text-recognition-korean:16.0.1")
 implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.10.2")
 implementation(platform("androidx.compose:compose-bom:2025.04.01")); implementation("androidx.activity:activity-compose:1.10.1"); implementation("androidx.compose.material3:material3"); implementation("androidx.compose.ui:ui"); implementation("androidx.compose.ui:ui-tooling-preview"); debugImplementation("androidx.compose.ui:ui-tooling")
 implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7"); implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7"); implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
 implementation("com.squareup.retrofit2:retrofit:2.11.0"); implementation("com.squareup.retrofit2:converter-gson:2.11.0"); implementation("com.squareup.okhttp3:logging-interceptor:4.12.0")
 testImplementation("junit:junit:4.13.2")
}


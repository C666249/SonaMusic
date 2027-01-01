plugins { id("com.android.application") }
android {
 namespace = "dev.sona.music"
 compileSdk = 36
 defaultConfig { applicationId = "dev.sona.music"; minSdk = 26; targetSdk = 36; versionCode = 100; versionName = "1.0.0"; testInstrumentationRunner = "dev.sona.music.qa.LearningInstrumentation" }
 compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
}
dependencies { implementation("androidx.media3:media3-exoplayer:1.10.1") }

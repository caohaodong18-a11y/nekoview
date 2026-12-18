plugins {
    alias(libs.plugins.android.application) apply false
    // Pin AGP 9 built-in Kotlin compiler version to match mpv-android-lib:0.2
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.compose.compiler) apply false
    alias(libs.plugins.kotlin.serialization) apply false
}

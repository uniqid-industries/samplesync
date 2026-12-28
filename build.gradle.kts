buildscript {
    // The Android plugin has Kotlin built in; this says which version.
    dependencies { classpath(libs.kotlin.gradle) }
    configurations.classpath { resolutionStrategy.activateDependencyLocking() }
}
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.compose) apply false
}

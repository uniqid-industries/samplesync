plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.uniqidindustries.samplesync"
    compileSdk { version = release(37) { minorApiLevel = 1 } }
    buildToolsVersion = "36.0.0"

    defaultConfig {
        applicationId = "com.uniqidindustries.samplesync"
        minSdk = 35
        // 37 makes Android enforce its local network permission, which the connection to the MPC falls under.
        targetSdk = 36
        versionCode = 16
        versionName = "0.11.5"
    }
    buildFeatures.compose = true
    buildTypes {
        release {
            // Left unsigned: sign.sh does that, apart from Gradle and its plugins.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            vcsInfo.include = false
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    packaging {
        // Data for parts of Bouncy Castle and for Kotlin reflection, neither of which the app uses.
        resources.excludes += setOf("/org/bouncycastle/**", "/kotlin/**")
    }
    testOptions.unitTests.isReturnDefaultValues = true // for Android's Log; FakeContext is the storage
    testOptions.unitTests.all {
        it.testLogging.exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
        it.outputs.upToDateWhen { false }
    }
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
    lint {
        abortOnError = true
        checkDependencies = true
        checkReleaseBuilds = false // a smaller version of lintRelease, which verify.sh always runs
    }
}

kotlin { compilerOptions.allWarningsAsErrors = true }

dependencyLocking { lockAllConfigurations() }

dependencies {
    implementation(libs.jsch)
    implementation(libs.bouncycastle)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.lifecycle.viewmodel)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.startup) // comes with Compose; named here because the manifest changes it
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.junit)
}

/** The licenses that the app shows, from the same files as in the repository. */
abstract class LicenseAssets : DefaultTask() {
    @get:InputFiles abstract val texts: ConfigurableFileCollection
    @get:OutputDirectory abstract val into: DirectoryProperty
    @get:Inject abstract val fs: FileSystemOperations
    @TaskAction fun copy() { fs.sync { from(texts); into(into) } }
}
val licenseAssets = tasks.register<LicenseAssets>("licenseAssets") {
    texts.from(rootProject.file("LICENSE"), rootProject.file("THIRD_PARTY_NOTICES.md"))
}
androidComponents.onVariants { it.sources.assets?.addGeneratedSourceDirectory(licenseAssets, LicenseAssets::into) }

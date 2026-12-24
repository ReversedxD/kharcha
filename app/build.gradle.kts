import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

val keys = Properties().apply { rootProject.file("keystore.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) } }

android {
    namespace = "app.kharcha"
    compileSdk = 36
    buildToolsVersion = "36.0.0"
    defaultConfig {
        applicationId = "app.kharcha"
        minSdk = 29
        targetSdk = 36
        versionCode = 3
        versionName = "2.0"
        buildConfigField("boolean", "KEEP_SKIPPED", "false")
    }
    signingConfigs {
        if (keys.isNotEmpty()) create("own") {
            storeFile = rootProject.file(keys.getProperty("file"))
            storePassword = keys.getProperty("password")
            keyAlias = "kharcha"
            keyPassword = keys.getProperty("password")
        }
    }
    buildTypes {
        debug {
            // Lets tests point the mail reader at a fake server. The release build only knows Gmail.
            buildConfigField("String", "MAIL_HOST", "\"${findProperty("mailHost") ?: "imap.gmail.com"}\"")
            buildConfigField("int", "MAIL_PORT", "${findProperty("mailPort") ?: 993}")
            // Tests the shrunk code, as it will be on the phone, against the fake server.
            if (findProperty("shrink") != null) { isMinifyEnabled = true; isShrinkResources = true; proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard.pro"); signingConfig = signingConfigs.findByName("own"); buildConfigField("boolean", "KEEP_SKIPPED", "true") }
        }
        release {
            buildConfigField("String", "MAIL_HOST", "\"imap.gmail.com\"")
            buildConfigField("int", "MAIL_PORT", "993")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard.pro")
            signingConfig = signingConfigs.findByName("own")
        }
        // Used only while checking against real alerts: readable from this computer, and keeps the text of skipped messages.
        create("check") {
            initWith(getByName("release"))
            isDebuggable = true
            matchingFallbacks += "release"
            buildConfigField("boolean", "KEEP_SKIPPED", "true")
        }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    buildFeatures { compose = true; buildConfig = true }
    sourceSets["main"].apply {
        manifest.srcFile("src/AndroidManifest.xml")
        kotlin.directories.add("src")
        res.directories.apply { clear(); add("src/res") }
    }
    findProperty("testRes")?.let { sourceSets["debug"].res.directories.add(it.toString()) }
    packaging { resources.excludes += setOf("META-INF/NOTICE.md", "META-INF/LICENSE.md", "META-INF/DEPENDENCIES") }
    lint { checkReleaseBuilds = false }
}

dependencies {
    implementation(project(":core"))
    implementation(platform("androidx.compose:compose-bom:2026.03.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.12.4")
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.work:work-runtime:2.11.2")
    implementation("com.sun.mail:android-mail:1.6.7")
    implementation("com.sun.mail:android-activation:1.6.7")
    // Opens locked card statements. BouncyCastle is only for certificate-locked files, which banks do not send, and is 10 MB.
    implementation("com.tom-roush:pdfbox-android:2.0.27.0") { exclude(group = "org.bouncycastle") }
}

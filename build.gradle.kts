plugins {
    id("com.android.application") version "9.5.3" apply false
    id("org.jetbrains.kotlin.jvm") version "2.4.21" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.21" apply false
}

// Build output goes to a short path: Windows tools fail on paths over 260 characters.
val shortBuild = System.getenv("KHARCHA_BUILD_DIR")
if (shortBuild != null) subprojects { layout.buildDirectory.set(file("$shortBuild/$name")) }

pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "JarvisAssistant"
include(":app")

// Comprobación: si falta este archivo, Gradle da el confuso error "Task 'assembleDebug' not found"
check(file("app/build.gradle.kts").exists()) {
    "FALTA app/build.gradle.kts en el repositorio: súbelo (carpeta app/, junto a src/)."
}

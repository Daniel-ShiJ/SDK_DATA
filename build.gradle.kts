import com.android.build.api.dsl.LibraryExtension

plugins{
    id("com.android.library") version "7.4.2" apply false
    id("org.jetbrains.kotlin.android") version Version.ClassPathVersion.kotlinVersion apply false
}

buildscript{
    repositories{
        google()
        mavenCentral()
    }

    dependencies {
        classpath("com.android.tools.build:gradle:7.4.2")
        classpath(kotlin("gradle-plugin", Version.ClassPathVersion.kotlinVersion))
        classpath(kotlin("serialization", Version.ClassPathVersion.kotlinVersion))
        classpath("com.github.kezong:fat-aar:1.3.8")
    }
}


task("clean", Delete::class) {
    delete = setOf(rootProject.buildDir)
}
val publishedLibraries = setOf("SDK_KY_Library", "collectData", "network", "common", "config")
val repositoryGroup = providers.environmentVariable("GROUP").orNull
val repositoryName = providers.environmentVariable("ARTIFACT").orNull
val publishGroup = if (repositoryGroup != null && repositoryName != null) {
    "$repositoryGroup.$repositoryName"
} else {
    "com.kingnet.sdk"
}
val publishVersion = providers.environmentVariable("VERSION").getOrElse(Version.versionName)

configure(subprojects.filter { it.name in publishedLibraries }) {
    group = publishGroup
    version = publishVersion
    apply(plugin = "maven-publish")

    pluginManager.withPlugin("com.android.library") {
        extensions.configure<LibraryExtension> {
            publishing { singleVariant("release") }
        }

        afterEvaluate {
            val releaseComponent = components["release"]
            extensions.configure<PublishingExtension> {
                publications.register<MavenPublication>("release") {
                    from(releaseComponent)
                }
            }
        }
    }
}

import org.jetbrains.intellij.platform.gradle.IntelliJPlatformType
import org.jetbrains.intellij.platform.gradle.TestFrameworkType
import org.jetbrains.kotlin.gradle.dsl.KotlinVersion

plugins {
    id("org.jetbrains.kotlin.jvm") version "2.4.21"
    id("org.jetbrains.intellij.platform") version "2.19.0"
}

group = "dev.ragekit"
version = "0.1.0"

repositories {
    mavenCentral()
    intellijPlatform {
        defaultRepositories()
    }
}

dependencies {
    intellijPlatform {
        phpstorm("2025.1.4.1")
        bundledPlugin("com.jetbrains.php")
        testFramework(TestFrameworkType.Platform)
    }
    implementation("org.snakeyaml:snakeyaml-engine:2.9")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.opentest4j:opentest4j:1.3.0")
}

kotlin {
    jvmToolchain(21)
    compilerOptions {
        apiVersion.set(KotlinVersion.KOTLIN_2_1)
        languageVersion.set(KotlinVersion.KOTLIN_2_1)
    }
}

intellijPlatform {
    pluginConfiguration {
        ideaVersion {
            sinceBuild = "251"
            untilBuild = provider { null }
        }
    }
    pluginVerification {
        // Plugin id is fixed as dev.ragekit.phpstorm; the verifier warns about the word 'phpstorm' in ids.
        freeArgs = listOf("-mute", "TemplateWordInPluginId")
        ides {
            create(IntelliJPlatformType.PhpStorm, "2025.1.4.1")
            recommended()
        }
    }
}

intellijPlatformTesting {
    runIde {
        register("runLocalPhpStorm") {
            localPath.set(file(System.getProperty("user.home") + "/.cache/JetBrains/RemoteDev/dist/41fd4f3c7755d_PhpStorm-2025.1.4.1"))
        }
    }
}

import org.gradle.language.jvm.tasks.ProcessResources

plugins {
    id("dialogui.java-conventions")
}

val modVersion = providers.gradleProperty("mod.version").get()

version = modVersion

tasks.named<ProcessResources>("processResources") {
    inputs.property("apiVersion", "1.21.11")
    inputs.property("pluginVersion", modVersion)
    filesMatching(listOf("plugin.yml", "paper-plugin.yml")) {
        expand(
            "apiVersion" to "1.21.11",
            "pluginVersion" to modVersion,
        )
    }
}

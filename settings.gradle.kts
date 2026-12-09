rootProject.name = "CloudstreamPlugins"

// The example provider is a template and is not published.
// All plugin modules that contain build.gradle.kts are included automatically.
val disabled = listOf("ExampleProvider")

File(rootDir, ".").eachDir { dir ->
    if (!disabled.contains(dir.name) && File(dir, "build.gradle.kts").exists()) {
        include(dir.name)
    }
}

fun File.eachDir(block: (File) -> Unit) {
    listFiles()?.filter { it.isDirectory }?.forEach { block(it) }
}

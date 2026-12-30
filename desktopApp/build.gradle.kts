import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.gradle.api.artifacts.transform.*
import org.gradle.api.artifacts.type.ArtifactTypeDefinition
import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.jvm)
    alias(libs.plugins.compose)
    alias(libs.plugins.compiler)
}

dependencies {
    implementation(project(":shared"))
    implementation(project(":data"))
    implementation(libs.foundation)
    implementation(libs.coroutines.swing)
    testImplementation(kotlin("test"))
}

// Transform only packaged copies. Keep the original runtime classpath for JVM tests and IDEs.
@CacheableTransform
abstract class HostNatives : TransformAction<HostNatives.Parameters> {
    interface Parameters : TransformParameters {
        @get:Input val sqlite: Property<String>
        @get:Input val jna: Property<String>
    }

    @get:InputArtifact
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val artifact: Provider<FileSystemLocation>

    override fun transform(outputs: TransformOutputs) {
        val input = artifact.get().asFile
        val (prefix, keep) = when {
            input.name.startsWith("sqlite-jdbc-") -> "org/sqlite/native/" to parameters.sqlite.get()
            input.name.matches(Regex("jna-[0-9].*\\.jar")) -> "com/sun/jna/" to parameters.jna.get()
            else -> {
                outputs.file(input)
                return
            }
        }
        val output = outputs.file(input.name)
        ZipFile(input).use { zip ->
            val entries = zip.entries().asSequence().toList()
            check(entries.none { it.name.matches(Regex("(?i)META-INF/[^/]+\\.(SF|DSA|RSA|EC)")) }) {
                "Refusing to modify signed dependency ${input.name}"
            }
            check(entries.count { it.name == prefix + keep && it.size > 0 } == 1) {
                "Missing native library $keep in ${input.name}"
            }
            ZipOutputStream(output.outputStream().buffered()).use { out ->
                for (entry in entries) {
                    val name = entry.name
                    if (entry.isDirectory) continue
                    val native = name.startsWith(prefix) && name.substringAfterLast('.') in
                        setOf("so", "dylib", "jnilib", "dll", "a")
                    if (native && name != prefix + keep) continue
                    out.putNextEntry(ZipEntry(name).apply { time = entry.time })
                    zip.getInputStream(entry).use { it.copyTo(out) }
                    out.closeEntry()
                }
            }
        }
    }
}

val host = when (System.getProperty("os.arch").lowercase()) {
    "arm64", "aarch64" -> "aarch64"
    "amd64", "x86_64" -> "x86_64"
    else -> null
}
val nativePaths = host?.let { cpu ->
    val jnaCpu = if (cpu == "x86_64") "x86-64" else cpu
    when {
        System.getProperty("os.name").startsWith("Mac") ->
            "Mac/$cpu/libsqlitejdbc.dylib" to "darwin-$jnaCpu/libjnidispatch.jnilib"
        System.getProperty("os.name").startsWith("Windows") ->
            "Windows/$cpu/sqlitejdbc.dll" to "win32-$jnaCpu/jnidispatch.dll"
        System.getProperty("os.name") == "Linux" ->
            "Linux/$cpu/libsqlitejdbc.so" to "linux-$jnaCpu/libjnidispatch.so"
        else -> null
    }
}
val packageType = "momently-host-jar"
nativePaths?.let { paths ->
    dependencies.registerTransform(HostNatives::class) {
        from.attribute(ArtifactTypeDefinition.ARTIFACT_TYPE_ATTRIBUTE, "jar")
        to.attribute(ArtifactTypeDefinition.ARTIFACT_TYPE_ATTRIBUTE, packageType)
        parameters.sqlite.set(paths.first)
        parameters.jna.set(paths.second)
    }
}
val packagedRuntime = configurations.runtimeClasspath.get().incoming.artifactView {
    attributes.attribute(ArtifactTypeDefinition.ARTIFACT_TYPE_ATTRIBUTE, packageType)
}.files

val releaseVersion = providers.environmentVariable("RELEASE_VERSION").getOrElse("0.1.0")
val releaseBuild = providers.environmentVariable("RELEASE_BUILD").orNull

compose.desktop {
    application {
        if (nativePaths != null) {
            disableDefaultConfiguration()
            fromFiles(packagedRuntime, tasks.jar)
            mainJar.set(tasks.jar.flatMap { it.archiveFile })
            dependsOn("jar")
        }
        mainClass = "app.momently.MainKt"

        nativeDistributions {
            targetFormats(TargetFormat.Dmg, TargetFormat.Msi, TargetFormat.Deb)
            packageName = "Momently"
            packageVersion = releaseVersion
            description = "Personal media journal"
            modules("java.sql", "java.prefs", "jdk.unsupported", "jdk.localedata")
            macOS {
                iconFile.set(project.file("icons/Momently.icns"))
                bundleID = "app.momently"
                // JDK 21 jpackage requires a positive first version component on macOS.
                packageVersion = if (releaseVersion.startsWith("0.")) "1.0.0" else releaseVersion
                if (releaseBuild != null) packageBuildVersion = releaseBuild
            }
            linux {
                iconFile.set(project.file("src/main/resources/app/momently/Momently.png"))
                packageName = "momently"
                if (releaseBuild != null) appRelease = releaseBuild
            }
            windows {
                iconFile.set(project.file("icons/Momently.ico"))
                menu = true
                upgradeUuid = "74d28b45-cd11-499d-949b-62426d7dff54"
            }
        }
    }
}

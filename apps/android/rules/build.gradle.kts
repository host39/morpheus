import javax.inject.Inject
import org.gradle.process.ExecOperations

plugins { alias(libs.plugins.android.library) }

android {
    namespace = "com.host39.morpheus.rules"
    compileSdk { version = release(37) { minorApiLevel = 1 } }
    defaultConfig { minSdk = 28 }
}

dependencies { api(variantOf(libs.jna) { artifactType("aar") }) }

/** Rust target of every ABI that is built. Pass `-Pabis=x86_64` to build one only. */
val rustTargets =
    mapOf(
        "arm64-v8a" to "aarch64-linux-android",
        // Most watches still run 32 bit apps only.
        "armeabi-v7a" to "armv7-linux-androideabi",
        "x86_64" to "x86_64-linux-android",
    )
val abis =
    providers.gradleProperty("abis").map { it.split(",") }.getOrElse(rustTargets.keys.toList())

val workspace: Directory = rootProject.layout.projectDirectory.dir("../..")
val rustSources =
    fileTree(workspace) {
        include("Cargo.toml", "Cargo.lock")
        for (crate in listOf("bindings", "client", "domain", "records")) include(
            "packages/$crate/**",
        )
    }

abstract class RustLibraries @Inject constructor(private val exec: ExecOperations) : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sources: ConfigurableFileCollection

    /** Rust target by ABI. */
    @get:Input abstract val targets: MapProperty<String, String>

    @get:Input abstract val minSdk: Property<Int>

    @get:Internal abstract val workspace: DirectoryProperty

    /** Set `ANDROID_NDK_HOME` to choose it. */
    @get:Internal abstract val ndk: DirectoryProperty

    @get:OutputDirectory abstract val output: DirectoryProperty

    @TaskAction
    fun build() {
        val compilers =
            ndk.get()
                .dir("toolchains/llvm/prebuilt")
                .asFile
                .listFiles()
                ?.singleOrNull()
                ?.resolve("bin")
                ?: throw GradleException("The NDK in ${ndk.get()} has no compilers")
        targets.get().forEach { (abi, target) ->
            val linker = "CARGO_TARGET_${target.uppercase().replace('-', '_')}_LINKER"
            exec.exec {
                workingDir = workspace.get().asFile
                // The NDK names this one processor in another way than Rust does.
                val compiler = target.replace("armv7-", "armv7a-")
                environment(linker, compilers.resolve("$compiler${minSdk.get()}-clang"))
                commandLine(
                    "cargo",
                    "build",
                    "--release",
                    "--locked",
                    "--package",
                    "morpheus-bindings",
                    "--lib",
                    "--target",
                    target,
                )
            }
            workspace
                .get()
                .file("target/$target/release/libmorpheus.so")
                .asFile
                .copyTo(output.get().file("$abi/libmorpheus.so").asFile, overwrite = true)
        }
    }
}

abstract class KotlinBindings @Inject constructor(private val exec: ExecOperations) :
    DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sources: ConfigurableFileCollection

    @get:Internal abstract val workspace: DirectoryProperty

    @get:OutputDirectory abstract val output: DirectoryProperty

    @TaskAction
    fun generate() {
        // The bindings are read from an unstripped library of the machine that builds.
        cargo("build", "--locked", "--package", "morpheus-bindings", "--lib")
        cargo(
            "run",
            "--locked",
            "--package",
            "morpheus-bindings",
            "--features",
            "bindgen",
            "--bin",
            "uniffi-bindgen",
            "--",
            "generate",
            "--no-format",
            "--language",
            "kotlin",
            "--out-dir",
            output.get().asFile.path,
            "target/debug/${System.mapLibraryName("morpheus")}",
        )
    }

    private fun cargo(vararg arguments: String) {
        exec.exec {
            workingDir = workspace.get().asFile
            commandLine("cargo", *arguments)
        }
    }
}

val rustLibraries =
    tasks.register<RustLibraries>("rustLibraries") {
        sources.from(rustSources)
        targets = rustTargets.filterKeys { it in abis }
        minSdk = android.defaultConfig.minSdk
        workspace = project.rootProject.layout.projectDirectory.dir("../..")
        ndk = layout.dir(providers.environmentVariable("ANDROID_NDK_HOME").map(::File))
    }
val kotlinBindings =
    tasks.register<KotlinBindings>("kotlinBindings") {
        sources.from(rustSources)
        workspace = project.rootProject.layout.projectDirectory.dir("../..")
        // Both tasks run Cargo in the same target directory.
        mustRunAfter(rustLibraries)
    }

androidComponents {
    onVariants { variant ->
        variant.sources.jniLibs?.addGeneratedSourceDirectory(rustLibraries, RustLibraries::output)
        variant.sources.kotlin?.addGeneratedSourceDirectory(kotlinBindings, KotlinBindings::output)
    }
}

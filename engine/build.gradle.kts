import java.io.ByteArrayOutputStream
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

// Everything about a patching run that does not need Android, so the very code that runs on a phone
// is tested on a plain JVM and can be driven from a computer with the `patch` task.

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

val dexer by configurations.creating
val hookClasses by configurations.creating { classesOfAndroidLibrary() }
val nagClasses by configurations.creating { classesOfAndroidLibrary() }

fun Configuration.classesOfAndroidLibrary() {
    isCanBeConsumed = false
    isTransitive = false
    attributes {
        attribute(Attribute.of("artifactType", String::class.java), "android-classes-jar")
        attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage.JAVA_RUNTIME))
        attribute(Attribute.of("com.android.build.api.attributes.BuildTypeAttr", String::class.java), "release")
    }
}

dependencies {
    api(libs.serialization.json)
    api(libs.morphe.patcher)
    implementation(libs.smali.dexlib2)
    implementation(libs.arsclib)
    implementation(libs.coroutines.core)
    dexer(libs.r8)
    hookClasses(project(":hook"))
    nagClasses(project(":nag"))

    testImplementation(libs.kotlin.test)
    testImplementation(libs.junit)
    testImplementation(libs.smali)
}

/** Turns a library into the one dex file that is merged into an app. */
abstract class DexLibrary : DefaultTask() {
    @get:Classpath abstract val dexer: ConfigurableFileCollection
    @get:Classpath abstract val classes: ConfigurableFileCollection
    /** Named so that R8, when it shrinks the app, does not take the jar around it for one of dex files. */
    @get:Input abstract val fileName: Property<String>
    @get:OutputDirectory abstract val output: DirectoryProperty
    @get:Inject abstract val exec: ExecOperations
    @get:Inject abstract val files: FileSystemOperations

    @TaskAction
    fun run() {
        val out = output.get().asFile
        files.delete { delete(out) }
        val dir = out.resolve("patchwork").apply { mkdirs() }
        exec.javaexec {
            classpath = dexer
            mainClass.set("com.android.tools.r8.D8")
            args("--release", "--min-api", "21", "--output", dir.path)
            args(classes.files.map { it.path })
            // D8 warns that it was given no android.jar, which only matters for desugaring
            standardOutput = ByteArrayOutputStream()
            errorOutput = ByteArrayOutputStream()
        }.assertNormalExitValue()
        check(dir.resolve("classes.dex").renameTo(dir.resolve(fileName.get()))) { "Nothing was dexed" }
    }
}

val dexHook by tasks.registering(DexLibrary::class) {
    dexer.from(configurations["dexer"])
    classes.from(hookClasses)
    fileName.set("hook.bin")
    output.set(layout.buildDirectory.dir("generated/hook"))
}

val dexNag by tasks.registering(DexLibrary::class) {
    dexer.from(configurations["dexer"])
    classes.from(nagClasses)
    fileName.set("nag.bin")
    output.set(layout.buildDirectory.dir("generated/nag"))
}

sourceSets.main { resources.srcDir(dexHook) }
sourceSets.test { resources.srcDir(dexNag) }

/** `./gradlew :engine:patch --args="request.json"`, the engine from a computer. */
tasks.register<JavaExec>("patch") {
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("io.github.davidggjg.patchwork.engine.EngineHost")
}

tasks.test {
    // The heap a mid-range phone gives the engine
    maxHeapSize = "1024m"
    systemProperty("patchwork.testData", providers.environmentVariable("PATCHWORK_TEST_DATA").getOrElse(""))
    // An app that ForeignPatchesTest leaves for the tests on a device
    systemProperty("patchwork.foreignApk", layout.buildDirectory.file("foreign/foreign.apk").get().asFile.path)
    testLogging { events("passed", "skipped", "failed"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}

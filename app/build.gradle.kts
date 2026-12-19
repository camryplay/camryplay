import javax.inject.Inject
import org.gradle.process.ExecOperations

plugins {
    id("com.android.application")
}

/**
 * 把 src/main/jni 里的小程序交叉编译成可执行文件。
 * 文件名起成 lib*.so，系统才会在安装时把它解压到 app 的原生库目录里，从那里执行。
 */
abstract class NativeBin @Inject constructor(private val exec: ExecOperations) : DefaultTask() {
    @get:InputFile abstract val source: RegularFileProperty
    @get:Input abstract val clang: Property<String>
    @get:Input abstract val binName: Property<String>
    @get:OutputDirectory abstract val out: DirectoryProperty

    @TaskAction
    fun build() {
        val targets = mapOf("armeabi-v7a" to "armv7a-linux-androideabi23", "arm64-v8a" to "aarch64-linux-android23")
        for ((abi, target) in targets) {
            val dir = out.get().dir(abi).asFile
            dir.mkdirs()
            exec.exec {
                commandLine(
                    clang.get(), "--target=$target", "-std=c11", "-Os", "-Wall", "-Wextra", "-Werror", "-fPIE", "-pie", "-s",
                    "-o", File(dir, "lib${binName.get()}.so").path, source.get().asFile.path,
                )
            }
        }
    }
}

/** 在电脑上编译并运行 C 的测试。 */
abstract class HostCTest @Inject constructor(private val exec: ExecOperations) : DefaultTask() {
    @get:InputFiles abstract val sources: ConfigurableFileCollection
    @get:InputFile abstract val test: RegularFileProperty
    @get:OutputFile abstract val binary: RegularFileProperty

    @TaskAction
    fun run() {
        exec.exec {
            commandLine(
                "cc", "-std=c11", "-g", "-Wall", "-Wextra", "-Werror", "-fsanitize=undefined", "-fno-sanitize-recover=all",
                "-o", binary.get().asFile.path, test.get().asFile.path,
            )
        }
        exec.exec { commandLine(binary.get().asFile.path) }
    }
}

android {
    namespace = "com.camry.play"
    compileSdk = 36
    ndkVersion = "28.2.13676358"

    defaultConfig {
        // 安装包名沿用车机上的「丰云悦享」，源码包名是 com.camry.play。
        applicationId = "com.gtmc.app.fengyunyx.b819"
        // 车机是 API 25。目标版本定 23，Android 7 才允许直接加载系统的 libcrypto。
        minSdk = 23
        targetSdk = 23
        versionCode = 1
        versionName = "0.1.0"
        ndk { abiFilters += "armeabi-v7a" }
    }
    buildTypes {
        debug {
            // 只为了能装进电脑上的 64 位模拟器看界面。
            ndk { abiFilters += "arm64-v8a" }
        }
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { buildConfig = true }
    // 安装包里的本地程序要解压到磁盘上才能执行。
    packaging { jniLibs { useLegacyPackaging = true } }
    lint { disable += "ExpiredTargetSdkVersion" }
    testOptions { unitTests { isIncludeAndroidResources = true } }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    // 只在电脑上跑测试时用：不连车机也能把界面画成图片来检查。不进安装包。
    testImplementation("org.robolectric:robolectric:4.17")
}

val ndkBin = androidComponents.sdkComponents.ndkDirectory.map { it.dir("toolchains/llvm/prebuilt").asFile.listFiles()!!.first().resolve("bin") }

val dhcpBin = tasks.register<NativeBin>("dhcpBin") {
    source.set(file("src/main/jni/dhcp.c"))
    clang.set(ndkBin.map { it.resolve("clang").path })
    binName.set("dhcp")
    out.set(layout.buildDirectory.dir("nativeBin"))
}

androidComponents.onVariants { variant ->
    variant.sources.jniLibs?.addGeneratedSourceDirectory(dhcpBin, NativeBin::out)
}

val dhcpTest = tasks.register<HostCTest>("dhcpTest") {
    sources.from("src/main/jni/dhcp.c")
    test.set(file("src/main/jni/dhcp_test.c"))
    binary.set(layout.buildDirectory.file("hostTest/dhcp_test"))
}

tasks.matching { it.name == "testDebugUnitTest" }.configureEach { dependsOn(dhcpTest) }

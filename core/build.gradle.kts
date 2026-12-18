import android.databinding.tool.ext.capitalizeUS
import com.github.kr328.golang.GolangBuildTask
import com.github.kr328.golang.GolangPlugin

plugins {
    kotlin("android")
    id("com.android.library")
    id("kotlinx-serialization")
    id("golang-android")
}

val golangSource = file("src/main/golang/native")

golang {
    sourceSets {
        create("alpha") {
            tags.set(listOf("foss","with_gvisor","cmfa"))
            srcDir.set(file("src/foss/golang"))
        }
        create("meta") {
            tags.set(listOf("foss","with_gvisor","cmfa"))
            srcDir.set(file("src/foss/golang"))
        }
        all {
            fileName.set("libclash.so")
            packageName.set("cfa/native")
        }
    }
}

android {
    productFlavors {
        all {
            externalNativeBuild {
                cmake {
                    arguments("-DGO_SOURCE:STRING=${golangSource}")
                    arguments("-DGO_OUTPUT:STRING=${GolangPlugin.outputDirOf(project, null, null)}")
                    arguments("-DFLAVOR_NAME:STRING=$name")
                }
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
        }
    }
}

dependencies {
    implementation(project(":common"))

    implementation(libs.androidx.core)
    implementation(libs.kotlin.coroutine)
    implementation(libs.kotlin.serialization.json)
}

/**
 * The golang-android plugin appends the `debug` build tag to every debuggable
 * variant (see GolangBuildTask.applyFor). For the mihomo kernel that enables
 * sing's Buffer.Leak() assertion, which panics with "leaking buffer" (SIGABRT)
 * inside the HTTP proxy listener and kills the whole native process. Strip the
 * tag so debug builds behave like release for the kernel. Application/Kotlin
 * logging is unaffected -- `debug` is a Go-only build tag.
 */
fun stripGoDebugTag(task: GolangBuildTask) {
    val cmd = task.commandLine.toMutableList()
    val tagsIndex = cmd.indexOf("-tags")
    if (tagsIndex < 0 || tagsIndex + 1 >= cmd.size) return
    val tags = cmd[tagsIndex + 1].split(",")
    val remaining = tags.filter { it != "debug" }
    if (remaining.size == tags.size) return // no debug tag, nothing to do
    if (remaining.isEmpty()) {
        cmd.removeAt(tagsIndex + 1)
        cmd.removeAt(tagsIndex)
    } else {
        cmd[tagsIndex + 1] = remaining.joinToString(",")
    }
    task.commandLine = cmd
    println("[core] stripped 'debug' Go tag for ${task.name}: -tags=${cmd.getOrNull(tagsIndex + 1) ?: ""}")
}

afterEvaluate {
    tasks.withType(GolangBuildTask::class.java).forEach { task ->
        task.inputs.dir(golangSource)
        stripGoDebugTag(task)
        // Safety net: re-apply just before execution in case the plugin sets
        // commandLine later than afterEvaluate. Idempotent (no-op if already clean).
        task.doFirst { stripGoDebugTag(task) }
    }
}

val abis = listOf("arm64-v8a" to "Arm64V8a", "armeabi-v7a" to "ArmeabiV7a", "x86" to "X86", "x86_64" to "X8664")

androidComponents.onVariants { variant ->
    val cmakeName = if (variant.buildType == "debug") "Debug" else "RelWithDebInfo"

    abis.forEach { (abi, goAbi) ->
        tasks.configureEach {
            if (name.startsWith("buildCMake$cmakeName[$abi]")) {
                dependsOn("externalGolangBuild${variant.name.capitalizeUS()}$goAbi")
                println("Set up dependency: $name -> externalGolangBuild${variant.name.capitalizeUS()}$goAbi")
            }
        }
    }
}
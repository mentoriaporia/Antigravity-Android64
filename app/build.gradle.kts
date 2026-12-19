import java.security.MessageDigest

plugins {
    id("com.android.application")
}

android {
    namespace = "com.agy"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.agy"
        minSdk = 24
        targetSdk = 28
        versionCode = 62
        versionName = "2.42.0"

        buildConfigField("int", "PORT", "45157")
        buildConfigField("String", "CORE_VERSION", "\"2.42.0\"")
        buildConfigField("int", "MIN_API", "24")
        buildConfigField("String", "OAUTH_SCHEME", "\"antigravity\"")
    }

    buildFeatures {
        buildConfig = true
    }

    signingConfigs {
        create("debugConfig") {
            storeFile = file("${rootDir}/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("debugConfig")
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debugConfig")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }

    sourceSets {
        getByName("main") {
            assets.directories.add(layout.buildDirectory.dir("generated/agyAssets").get().asFile.absolutePath)
        }
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }

    lint {
        // AntiGravity intentionally targets API 28 for W^X execve compatibility in filesDir
        disable += "ExpiredTargetSdkVersion"
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.16.1")
}

val stageAgyAssets by tasks.registering {
    val outDir = layout.buildDirectory.dir("generated/agyAssets")
    val webSrcDir = rootProject.file("web")
    val coreSrcDir = rootProject.file("core")

    inputs.dir(webSrcDir)
    inputs.dir(coreSrcDir)
    outputs.dir(outDir)

    doLast {
        val base = outDir.get().asFile
        val webOut = File(base, "web")
        val runtimeOut = File(base, "runtime")
        webOut.deleteRecursively()
        runtimeOut.deleteRecursively()
        webOut.mkdirs()
        runtimeOut.mkdirs()

        // 1. Copy runtime-ready web assets (exclude build-only src/, scripts, manifests)
        val excludedTop = setOf("src", "build.sh", "patch_main.py", "src.manifest", ".DS_Store")
        webSrcDir.listFiles()?.forEach { child ->
            if (!excludedTop.contains(child.name)) {
                child.copyRecursively(File(webOut, child.name), overwrite = true)
            }
        }

        // 2. Copy available core runtime assets (certs, seed, tools, and bin/lib if present)
        for (sub in listOf("certs", "seed", "tools", "bin", "lib")) {
            val src = File(coreSrcDir, sub)
            if (src.isDirectory) {
                src.copyRecursively(File(runtimeOut, sub), overwrite = true)
            }
        }

        // 3. Generate SHA-256 manifest.json for ManifestVerifier
        val digest = MessageDigest.getInstance("SHA-256")
        val entries = sortedMapOf<String, String>()
        runtimeOut.walkTopDown().filter { it.isFile && it.name != "manifest.json" }.forEach { f ->
            digest.reset()
            f.inputStream().use { ins ->
                val buf = ByteArray(16384)
                while (true) {
                    val n = ins.read(buf)
                    if (n <= 0) break
                    digest.update(buf, 0, n)
                }
            }
            val hex = digest.digest().joinToString("") { b: Byte -> "%02x".format(b) }
            val rel = f.relativeTo(runtimeOut).path.replace(File.separatorChar, '/')
            entries[rel] = hex
        }
        val sb = StringBuilder()
        sb.append("{\n  \"files\": {\n")
        val iter = entries.entries.iterator()
        while (iter.hasNext()) {
            val e = iter.next()
            sb.append("    \"").append(e.key.replace("\"", "\\\"")).append("\": \"")
                .append(e.value).append("\"")
            if (iter.hasNext()) sb.append(",")
            sb.append("\n")
        }
        sb.append("  }\n}\n")
        File(runtimeOut, "manifest.json").writeText(sb.toString(), Charsets.UTF_8)
    }
}

tasks.named("preBuild").configure {
    dependsOn(stageAgyAssets)
}

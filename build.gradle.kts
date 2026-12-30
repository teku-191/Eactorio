plugins{
    java
}

sourceSets.main{
    java.setSrcDirs(listOf("src"))
}

// Mindustry version to depend on.
// Valid values:
// - latest: depend on the latest release of mindustry
// - be: depend on the very latest commit of mindustry
// - v<number>: depend on a specific version
val mindustryVersion = "latest"
val isWindows = System.getProperty("os.name").lowercase().contains("windows")
val sdkRoot: String? = System.getenv("ANDROID_HOME") ?: System.getenv("ANDROID_SDK_ROOT")
val projectName = project.name

repositories{
    maven("https://maven.aliyun.com/repository/public")
    maven("https://maven.aliyun.com/repository/google")
    mavenCentral()

    //Downloads the dependencies JAR file from Mindustry releases; does not use any real repository. Surprisingly, this is the most reliable option.
    ivy{
        url = uri("https://github.com/")
        patternLayout{
            val pattern = when(mindustryVersion){
                "latest" -> "/[organisation]/[module]/releases/[revision]/download/dependencies.jar" //latest stable release
                "be" -> "/[organisation]/[module]/releases/download/master/[revision].jar" //latest commit (BE)
                else -> "/[organisation]/[module]/releases/download/[revision]/dependencies.jar" //specific release
            }
            val path = pattern.substring(0, pattern.lastIndexOf('/'))

            artifact("$path/[classifier].jar")
            artifact(pattern.replaceFirst(Regex("""\.jar$"""), "(-[classifier]).jar"))
        }
        metadataSources{ artifact() }

        content{
            if(mindustryVersion == "be"){
                //BE artifact version is always 'latest'
                includeVersion("Anuken", "MindustryBuilds", "latest")
            }else{
                includeVersion("Anuken", "Mindustry", mindustryVersion)
            }
        }
    }
}

java{
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

// 源码里有中文（日志/配置键），强制 UTF-8 避免在默认编码不是 UTF-8 的机器上编译出乱码常量
tasks.withType<JavaCompile>().configureEach{
    options.encoding = "UTF-8"
}

// D8/R8 工具 jar：用来生成 classes.dex，不依赖本机是否装了 Android SDK。
val d8Tool = configurations.create("d8Tool"){
    isCanBeConsumed = false
    isCanBeResolved = true
}

dependencies{
    add("d8Tool", "com.android.tools:r8:8.13.25")
    // 优先使用本地 libs/dependencies.jar；没有时才回落到 GitHub 下载
    val localDeps = file("libs/dependencies.jar")
    if(localDeps.exists()){
        compileOnly(files(localDeps))
    }else{
        compileOnly(if(mindustryVersion == "be") "Anuken:MindustryBuilds:latest" else "Anuken:Mindustry:$mindustryVersion")
    }
    compileOnly(files("libs/annotations-release.jar"))
}

tasks.jar{
    archiveFileName.set("${projectName}Desktop.jar")

    from(configurations.runtimeClasspath.map{ files ->
        files.map{ if(it.isDirectory) it else zipTree(it) }
    })

    from(projectDir){
        include("mod.json")
        include("icon.png")
        //星球外观配置必须落在模组根目录才会被读取
        include("dysonClouds.json")
        include("planetLaunchSetup.json")
        include("skybox.json")
    }

    from("assets/"){
        include("**")
    }
}

val jarAndroid = tasks.register("jarAndroid"){
    dependsOn(tasks.jar)

    val libs = layout.buildDirectory.dir("libs")
    val toolJars = d8Tool
    val sdkDir = sdkRoot?.let{ File(it) }

    doLast{
        val desktopJar = libs.get().file("${projectName}Desktop.jar").asFile
        if(!desktopJar.exists()) throw GradleException("Missing ${desktopJar.name}; please run the 'jar' task first.")

        val androidJar = libs.get().file("${projectName}Android.jar").asFile
        androidJar.delete()

        //本机有 Android SDK 时顺手用它的 android.jar，能提高脱糖(desugar)的准确度；没有也能跑。
        val androidStub = sdkDir?.takeIf{ it.exists() }?.let{ dir ->
            File(dir, "platforms").listFiles()
                ?.sortedDescending()
                ?.firstOrNull{ File(it, "android.jar").exists() }
                ?.let{ File(it, "android.jar") }
        }

        //只用于解析被引用的类型；找不到的类只会是警告，不会中断 dex 生成。
        val libraryJars = (configurations.getByName("compileClasspath").files +
                configurations.getByName("runtimeClasspath").files).filter{ it.exists() }

        logger.lifecycle("dexing ${desktopJar.name} --min-api 21" +
                if(androidStub != null) " (android.jar: ${androidStub.absolutePath})" else " (no Android SDK, pure d8 mode)")

        //直接起一个 JVM 跑 D8：Gradle 9 已经移除了 Project.exec / Project.javaexec
        val javaExe = File(File(System.getProperty("java.home"), "bin"), if(isWindows) "java.exe" else "java")
        val toolClasspath = toolJars.files.joinToString(File.pathSeparator){ it.absolutePath }

        val command = buildList{
            add(javaExe.absolutePath)
            addAll(listOf("-cp", toolClasspath, "com.android.tools.r8.D8"))
            addAll(listOf("--min-api", "21", "--output", androidJar.absolutePath))
            if(androidStub != null) addAll(listOf("--lib", androidStub.absolutePath))
            libraryJars.forEach{ addAll(listOf("--classpath", it.absolutePath)) }
            add(desktopJar.absolutePath)
        }

        val exitCode = ProcessBuilder(command)
            .directory(libs.get().asFile)
            .inheritIO()
            .start()
            .waitFor()

        if(exitCode != 0) throw GradleException("d8 failed with exit code $exitCode")
        if(!androidJar.exists()) throw GradleException("d8 finished but ${androidJar.name} was not produced")
    }
}

tasks.register<Jar>("deploy"){
    dependsOn(jarAndroid, tasks.jar)
    archiveFileName.set("$projectName.jar")

    val libs = layout.buildDirectory.dir("libs")
    from(provider{
        listOf(
            zipTree(libs.get().file("${projectName}Desktop.jar")),
            zipTree(libs.get().file("${projectName}Android.jar"))
        )
    })

    doLast{
        libs.get().file("${projectName}Android.jar").asFile.delete()
    }
}

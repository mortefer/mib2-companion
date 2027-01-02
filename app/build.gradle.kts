import java.util.Properties

plugins { id("com.android.application") }

// The permanent key, beside the repo and never in it. Without it the release build is unsigned.
val signing = rootDir.resolve("../signing-key/signing.properties").takeIf { it.exists() }
    ?.let { f -> Properties().apply { f.inputStream().use(::load) } to f.parentFile }

android {
    namespace = "org.mib2companion.app"
    compileSdk = 36
    defaultConfig {
        applicationId = "org.mib2companion.app"
        minSdk = 26
        // 37 needs the local-network permission as well; not taken on yet.
        targetSdk = 36
        versionCode = 38
        versionName = "0.8.5"
    }
    signing?.let { (p, dir) ->
        signingConfigs.create("release") {
            storeFile = dir.resolve(p.getProperty("storeFile"))
            storePassword = p.getProperty("password")
            keyAlias = p.getProperty("keyAlias")
            keyPassword = p.getProperty("password")
        }
        buildTypes.getByName("release").signingConfig = signingConfigs.getByName("release")
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_11; targetCompatibility = JavaVersion.VERSION_11 }
    buildFeatures { viewBinding = true }
    testOptions { unitTests { isIncludeAndroidResources = true; all { it.maxHeapSize = "2g" } } }
    packaging { resources.excludes += listOf("META-INF/versions/**", "META-INF/*.txt", "META-INF/LICENSE*", "META-INF/NOTICE*") }
}

dependencies {
    implementation(project(":core"))
    implementation("com.google.android.material:material:1.13.0")
    implementation("androidx.activity:activity-ktx:1.12.0")
    implementation("androidx.documentfile:documentfile:1.1.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.16")
}

// The "Add SSH key" card package, without a key: built from sd-addkey/.
val cardTemplate = tasks.register<Exec>("cardTemplate") {
    val src = rootDir.resolve("sd-addkey")
    val out = layout.buildDirectory.dir("card").get().asFile
    inputs.dir(src.resolve("card")); inputs.file(src.resolve("build.py")); inputs.dir(src.resolve("thirdparty"))
    outputs.file(out.resolve("add-ssh-key.zip"))
    commandLine("python3", src.resolve("build.py"), "--out", out)
}
val copyTemplate = tasks.register<Copy>("copyTemplate") {
    dependsOn(cardTemplate)
    from(layout.buildDirectory.file("card/add-ssh-key.zip"))
    into(layout.projectDirectory.dir("src/main/assets"))
}
tasks.named("preBuild") { dependsOn(copyTemplate) }

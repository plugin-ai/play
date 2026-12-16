import earth.plugin.build.BackendProfile
import javax.xml.parsers.DocumentBuilderFactory

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.jetbrains.kotlin.android)
}

val backendProfile = BackendProfile.resolve(
    providers.gradleProperty("pluginIdentityBaseUrl").orNull,
    providers.gradleProperty("pluginRuntimeBaseUrl").orNull,
)
val customBackend = backendProfile.applicationId != "earth.plugin.android"

val configuredGoogleClient = providers.gradleProperty("pluginGoogleServerClientId").orNull
require(configuredGoogleClient == null || Regex("[A-Za-z0-9-]+[.]apps[.]googleusercontent[.]com").matches(configuredGoogleClient)) {
    "pluginGoogleServerClientId must be a Google OAuth client ID"
}
val googleClient = configuredGoogleClient ?: if (customBackend) "" else
    "238672457423-go49va2604a8nl7n65gnqbt1migc337n.apps.googleusercontent.com"

val speechFiles = layout.buildDirectory.dir("generated/speech")
val prepareSpeech by tasks.registering(Exec::class) {
    val script = rootProject.file("scripts/prepare-speech.py")
    inputs.file(script)
    outputs.dir(speechFiles)
    commandLine("python3", script, speechFiles.get().asFile)
}

val localQaTls = layout.buildDirectory.dir("portal-local-qa")
val prepareLocalQaTls by tasks.registering(Exec::class) {
    val script = rootProject.file("scripts/portal_local_qa.py")
    inputs.file(script)
    outputs.dir(localQaTls)
    // Reuse the same CA across APK and bridge launches until the host certificate is near expiry.
    outputs.upToDateWhen { false }
    commandLine("python3", script, "prepare", "--directory", localQaTls.get().asFile)
}

val personalTools by tasks.registering(Copy::class) {
    from(rootProject.file("contracts/portal-job-grant.json"))
    into(layout.buildDirectory.dir("generated/personalTools"))
}

android {
    // Use the same tests with the isolated APK when qualifying a device journey.
    testBuildType = providers.gradleProperty("portalTestBuildType").orElse("debug").get()
    require(testBuildType in setOf("debug", "localQa")) { "portalTestBuildType must be debug or localQa" }
    namespace = "earth.plugin.portal"
    compileSdk = 35

    defaultConfig {
        applicationId = backendProfile.applicationId
        buildConfigField("boolean", "RANK1", "false")
        buildConfigField("String", "PLUGIN_IDENTITY", "\"${backendProfile.identity}\"")
        buildConfigField("String", "PLUGIN_RUNTIME", "\"${backendProfile.runtime}\"")
        buildConfigField("String", "GOOGLE_SERVER_CLIENT_ID", "\"$googleClient\"")
        minSdk = 26
        targetSdk = 34
        versionCode = (project.findProperty("versionCode") as String).toInt()
        versionName = project.findProperty("versionName") as String

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        setProperty("archivesBaseName", "$applicationId-$versionName")

        val updateFeedUrl =
            (project.findProperty("updateFeedUrl") as String?)
                ?: ""
        buildConfigField(
            "String",
            "UPDATE_FEED_URL",
            "\"${updateFeedUrl.replace("\\", "\\\\").replace("\"", "\\\"")}\"",
        )
    }

    buildFeatures {
        viewBinding = true
        buildConfig = true
    }

    androidResources {
        generateLocaleConfig = true
    }

    signingConfigs {
        create("release") {
            storeFile = file(System.getenv("PLUGIN_KEYSTORE_PATH") ?: "/dev/null")
            storePassword = System.getenv("PLUGIN_KEYSTORE_PASSWORD")
            keyAlias = System.getenv("PLUGIN_KEYSTORE_KEY_ALIAS")
            keyPassword = System.getenv("PLUGIN_KEYSTORE_KEY_PASSWORD")
        }
    }

    sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("generated/personalTools"))
    sourceSets["main"].assets.srcDir(speechFiles.map { it.dir("assets") })

    buildTypes {
        create("rank1") {
            initWith(getByName("debug"))
            buildConfigField("String", "GOOGLE_SERVER_CLIENT_ID", "\"${configuredGoogleClient.orEmpty()}\"")
            buildConfigField("boolean", "RANK1", "true")
            buildConfigField("String", "PLUGIN_IDENTITY", "\"https://preprod-control.plugin.earth/v1/b2cuser\"")
            buildConfigField("String", "PLUGIN_RUNTIME", "\"https://preprod-rank1-live.plugin.earth/v1/plugin/runtime\"")
            matchingFallbacks += "debug"
        }
        create("localQa") {
            initWith(getByName("debug"))
            buildConfigField("String", "GOOGLE_SERVER_CLIENT_ID", "\"${configuredGoogleClient.orEmpty()}\"")
            applicationIdSuffix = ".localqa"
            versionNameSuffix = "-local-qa"
            buildConfigField("String", "PLUGIN_IDENTITY", "\"https://localhost:28765/v1/b2cuser\"")
            buildConfigField("String", "PLUGIN_RUNTIME", "\"https://localhost:28765/v1/plugin/runtime\"")
            matchingFallbacks += "debug"
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    sourceSets["localQa"].java.srcDir("src/debug/java")
    sourceSets["localQa"].res.srcDir(localQaTls.map { it.dir("res") })

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
    kotlinOptions {
        jvmTarget = "1.8"
    }
}

// A custom install only exposes the selected endpoint pair. Managed QA variants keep their fixed authorities.
androidComponents.beforeVariants { variant ->
    if (customBackend && variant.buildType in setOf("rank1", "localQa")) variant.enable = false
}

// Qualify the variant used by both local installs and distributable artifacts.
androidComponents.onVariants { variant ->
    val suffix = variant.name.replaceFirstChar { it.uppercaseChar() }
    val testName = "test${suffix}UnitTest"
    val report = layout.buildDirectory.file("test-results/$testName/TEST-earth.plugin.android.PortalUpstreamParityTest.xml")
    val parity = tasks.register("verify${suffix}PortalParity") {
        dependsOn(testName)
        inputs.file(report)
        doLast {
            val tests = project.tasks.named(testName).get()
            check(gradle.taskGraph.hasTask(tests) && tests.state.executed && !tests.state.noSource &&
                tests.state.skipMessage != "SKIPPED") { "Required Android tests were skipped: $testName" }
            val suite = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(report.get().asFile).documentElement
            check(suite.getAttribute("tests").toInt() > 0 &&
                listOf("failures", "errors", "skipped").all { suite.getAttribute(it) == "0" }) {
                "The upstream Portal comparison must run and pass before packaging $suffix"
            }
        }
    }
    tasks.matching { it.name in setOf("package$suffix", "package${suffix}Bundle", "bundle$suffix") }.configureEach {
        dependsOn(parity)
    }
}

val checkJobGrant by tasks.registering(Exec::class) {
    workingDir = rootProject.projectDir
    commandLine("python3", "scripts/sync_portal_job_grant.py")
}
tasks.named("preBuild") { dependsOn(prepareSpeech, checkJobGrant, personalTools) }
tasks.matching { it.name == "preLocalQaBuild" }.configureEach { dependsOn(prepareLocalQaTls) }

dependencies {
    implementation(files(speechFiles.map { it.file("sherpa.aar") }).builtBy(prepareSpeech))

    implementation("androidx.credentials:credentials:1.3.0")
    implementation("androidx.credentials:credentials-play-services-auth:1.3.0")
    implementation("com.google.android.libraries.identity.googleid:googleid:1.1.1")
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    implementation(libs.androidx.recyclerview)
    implementation(libs.androidx.swiperefreshlayout)
    implementation(libs.java.websocket)
    implementation(libs.webrtc)
    implementation(libs.okhttp)
    implementation(libs.zxing.core)
    testImplementation(libs.junit)
    testImplementation(libs.json)
    testImplementation(libs.mockk)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
}

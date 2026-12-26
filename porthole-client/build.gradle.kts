plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

android {
    namespace = "com.tamimarafat.ferngeist.gateway.porthole"
    compileSdk {
        version =
            release(37) {
                minorApiLevel = 1
            }
    }

    defaultConfig {
        minSdk = 30
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget =
            org.jetbrains.kotlin.gradle.dsl.JvmTarget
                .fromTarget("17")
        allWarningsAsErrors = true
    }
}

val mockkAgent =
    configurations.create("mockkAgent") {
        isCanBeConsumed = false
        isTransitive = false
    }

dependencies {
    // === Core ===
    implementation(projects.core.model)

    // === Android ===
    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.coroutines.android)

    // Hilt Setup
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)

    mockkAgent(libs.byte.buddy.agent)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.mockk)
}

tasks.withType<Test>().configureEach {
    // Install MockK's instrumentation at startup instead of dynamically attaching it.
    jvmArgs("-javaagent:${mockkAgent.asPath}")
}

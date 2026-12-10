plugins {
    kotlin("jvm")
    application
}

java {
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_21)
    }
}

dependencies {
    implementation(project(":kamiCore"))
    implementation(libs.org.json)
    testImplementation("junit:junit:4.13.2")
}

tasks.test {
    useJUnit()
}

application {
    mainClass.set("com.kami.pc.MainKt")
    applicationDefaultJvmArgs = listOf(
        "-Xms16m",
        "-Xmx96m",
        "-XX:+UseSerialGC",
        "-XX:MaxMetaspaceSize=96m",
        "-XX:ReservedCodeCacheSize=32m",
        "-Dsun.java2d.opengl=false",
    )
}

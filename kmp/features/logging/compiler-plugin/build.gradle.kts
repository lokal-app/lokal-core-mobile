plugins {
    alias(libs.plugins.kotlin.jvm)
    `java-library`
    `maven-publish`
}
kotlin { jvmToolchain(17) }
dependencies {
    compileOnly("org.jetbrains.kotlin:kotlin-compiler-embeddable:${libs.versions.kotlin.get()}")
    implementation("org.jetbrains.kotlin:kotlin-stdlib:${libs.versions.kotlin.get()}")
}

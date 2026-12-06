// What the tablet app and the phone app both speak: pairing, the encrypted channel and the messages.
// Plain Kotlin with no Android in it, so all of it is tested on a computer.
plugins { id("org.jetbrains.kotlin.jvm") }

java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    // Android has org.json built in; on a computer the tests and the stand-in bring their own
    compileOnly("org.json:json:20240303")
    testImplementation("org.json:json:20240303")
    testImplementation("junit:junit:4.13.2")
}

// A stand-in for the tablet, for trying the phone app without touching the tablet:
//   gradle :link:standIn            (prints the pairing text, then waits for the phone)
tasks.register<JavaExec>("standIn") {
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("com.cardash.link.StandInKt")
    standardInput = System.`in`
}

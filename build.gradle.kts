plugins {
    id("java")
    application
    jacoco
}

group = "ua.kpi.comsys.vthreads"
version = "1.0-SNAPSHOT"

repositories {
    mavenCentral()
}

dependencies {
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.test {
    useJUnitPlatform()
    finalizedBy(tasks.jacocoTestReport)
}

tasks.jacocoTestReport {
    dependsOn(tasks.test)
    reports {
        html.required.set(true)
    }
    classDirectories.setFrom(
        files(classDirectories.files.map {
            fileTree(it) {
                exclude("**/PerformanceBenchmarkMain*.class")
            }
        })
    )
}

application {
    mainClass.set("ua.kpi.comsys.vthreads.PerformanceBenchmarkMain")
}
plugins {
    id("manimals.kotlin")
    id("manimals.test")
}

dependencies {
    implementation(project(":manimals-engine"))
    implementation(project(":manimals-testkit"))
}

tasks.register<JavaExec>("expressionBenchmark") {
    group = "benchmark"
    description = "Times the evaluation of a simple condition."
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass = "dev.roxandi.manimals.benchmarks.ExpressionBenchmarkKt"
}

plugins {
    id("org.springframework.boot") version "4.2.0" apply false
}

allprojects {
    group = "com.fabula"
    version = "0.1.0"
    repositories { maven("https://repo1.maven.org/maven2") } // Maven Central
}

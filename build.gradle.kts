plugins {
    java
}

group = "net.vegamc"
version = "1.0.0"

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
    maven("https://repo.extendedclip.com/releases/")
}

dependencies {
    // Si esta linea falla al resolver, usa una version exacta, por ejemplo: 26.3.build.258-stable
    compileOnly("io.papermc.paper:paper-api:26.3.build.+")
    compileOnly("me.clip:placeholderapi:2.11.6")
}

java {
    toolchain.languageVersion.set(JavaLanguageVersion.of(25))
}

tasks {
    processResources {
        filesMatching("plugin.yml") {
            expand("version" to project.version)
        }
    }
    jar {
        archiveFileName.set("VegaCore-${project.version}.jar")
    }
    withType<JavaCompile> {
        options.encoding = "UTF-8"
        options.release.set(25)
    }
}

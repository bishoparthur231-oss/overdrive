plugins { java }
repositories { maven("https://repo.papermc.io/repository/maven-public/") }
dependencies { compileOnly("io.papermc.paper:paper-api:26.4.build.+") }
java { toolchain.languageVersion.set(JavaLanguageVersion.of(25)) }

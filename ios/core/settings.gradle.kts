// SPDX-License-Identifier: GPL-3.0-or-later
dependencyResolutionManagement {
    repositories { mavenCentral() }
    versionCatalogs { create("libs") { from(files("../../gradle/libs.versions.toml")) } }
}
rootProject.name = "CocoaCore"

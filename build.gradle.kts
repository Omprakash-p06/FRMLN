plugins {
    id("com.android.library") version "8.9.1" apply false
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.detekt) apply false
    alias(libs.plugins.ktlint) apply false
}

val verifyInstrumentDeck by tasks.registering {
    group = "verification"
    description = "Reject controls that bypass the shared FRMLN grid."
    val surfaces =
        files(
            fileTree("app/src/main/java/com/frmln/camera/ui") { include("**/*.kt") },
            fileTree("modules/editor/src/main/java") { include("**/*.kt") },
            fileTree("modules/core-imaging/src/main/java") { include("**/Studio.kt", "**/theme/*.kt") },
        )
    inputs.files(surfaces)
    doLast {
        val controls = "RoundedCornerShape|Slider|RangeSlider|ElevatedCard|ElevatedButton|shadow|blur|" +
            "OutlinedTextField|TextField|Button|OutlinedButton|TextButton|Switch|Checkbox|Card|FilterChip|AssistChip"
        val effects = "linearGradient|verticalGradient|horizontalGradient"
        val disallowed = Regex("""\b($controls|$effects)\s*\(""")
        val violations =
            surfaces.files.flatMap { file ->
                file.readLines().mapIndexedNotNull { index, line ->
                    disallowed.find(line.substringBefore("//"))?.let {
                        "${file.relativeTo(rootDir)}:${index + 1} uses ${it.groupValues[1]}"
                    }
                }
            }
        check(violations.isEmpty()) { violations.joinToString("\n") + "\nSee docs/UI_SPEC.md and InstrumentDeck.kt" }
    }
}

subprojects {
    tasks.matching { it.name == "ktlintCheck" }.configureEach { dependsOn(verifyInstrumentDeck) }
}

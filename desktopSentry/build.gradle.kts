plugins {
    java
    alias(libs.plugins.sentry.jvm.gradle)
}

fun sentryEnv(name: String): String? =
    providers.environmentVariable(name).orNull?.trim()?.takeIf { it.isNotBlank() }

// Tuvora's own Sentry org/project come from the release secrets; upstream's (nuviomedia) are never used,
// and nothing is uploaded unless all three are set.
val sentryAuthToken = sentryEnv("SENTRY_AUTH_TOKEN")
val sentryOrg = sentryEnv("SENTRY_ORG")
val sentryProject = sentryEnv("SENTRY_PROJECT")
val sentryUploadEnabled = sentryAuthToken != null && sentryOrg != null && sentryProject != null

sentry {
    includeSourceContext.set(true)
    autoUploadSourceContext.set(sentryUploadEnabled)
    additionalSourceDirsForSourceContext.set(
        setOf(
            "../composeApp/src/commonMain/kotlin",
            "../composeApp/src/desktopMain/kotlin",
            "../composeApp/src/fullCommonMain/kotlin",
        ),
    )
    includeDependenciesReport.set(false)
    telemetry.set(false)
    sentryOrg?.let(org::set)
    sentryProject?.let(projectName::set)
    sentryAuthToken?.let(authToken::set)
    autoInstallation {
        enabled.set(false)
    }
}

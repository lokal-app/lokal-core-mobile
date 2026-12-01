package com.lokalapps.sdk.core.buildtools

import org.gradle.api.Project

/**
 * One declared-dependency walk per SDK, followed by setup for shipped modules only. When [SDK_PROJECTS_PROPERTY] is
 * set, only the projects it names are searched and evaluated, not every project the app depends on. React Native apps
 * set it: their libraries' build scripts may wait for the app, and evaluating one from the app's own evaluation is
 * circular.
 */
class AndroidHostContributorDispatcher(registration: AndroidHostRegistration) {
    private val group = registration.group
    private val contributors = registration.contributors.associateBy { it.module }

    fun contribute(project: Project) {
        val sdkProjects = project.providers.gradleProperty(SDK_PROJECTS_PROPERTY).orNull
            ?.split(',')?.map(String::trim)?.filter(String::isNotEmpty)
        val modules = if (sdkProjects.isNullOrEmpty()) {
            project.transitiveSdkModules(group, contributors.keys)
        } else {
            project.sdkModulesInProjects(group, contributors.keys, sdkProjects)
        }
        modules.forEach { module -> contributors.getValue(module).contribute(project) }
        checkShippedSdkModules(project, group, contributors.keys, modules, sdkProjects?.takeIf { it.isNotEmpty() })
    }
}

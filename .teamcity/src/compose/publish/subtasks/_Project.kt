package compose.publish.subtasks

import jetbrains.buildServer.configs.kotlin.CustomChart
import jetbrains.buildServer.configs.kotlin.Project
import jetbrains.buildServer.configs.kotlin.buildTypeCustomChart

object Project : Project({
    id("PublishComposeSubtasks")
    name = "Subtasks"

    buildType(Task0GenerateVersion)
    Task1ComposePublishMainGroup.forEach { buildType(it) }
    buildType(Task1GradlePluginPublish)
    Task2ComponentsPublishGroup.forEach { buildType(it) }
    buildType(Task2HTMLPublish)
    buildType(Task2HTMLTest)
    buildType(Task2UberJar)
    buildType(Task3ComponentsTest)
    Task3GradlePluginTestGroup.forEach { buildType(it) }
    Task3ValidateGroup.forEach { buildType(it) }
    buildType(Task4Artifacts)
    Task5PublicDraftPublicationGroup.forEach { buildType(it) }
    Task6PublicPublicationGroup.forEach { buildType(it) }

    template(Task1ComposeTemplate)

    features {
        buildTypeCustomChart {
            title = "Build duration"
            seriesTitle = "Serie"
            format = CustomChart.Format.DURATION
            series = listOf(
                CustomChart.Serie(title = "Build Duration (all stages)", key = CustomChart.SeriesKey.BUILD_DURATION)
            )
        }
    }
})

package compose.publish

import compose.reposDefaultBranch
import jetbrains.buildServer.configs.kotlin.*
import jetbrains.buildServer.configs.kotlin.Project

object Project : Project({
    id("PublishCompose")
    name = "Publish" +
            if (reposDefaultBranch != null) {
                " (branch $reposDefaultBranch)"
            } else {
                ""
            }

    buildType(Snapshot)
    buildType(SnapshotWithoutTests)
    buildType(Dev)
    buildType(Release)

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

    subProject(compose.publish.subtasks.Project)
})

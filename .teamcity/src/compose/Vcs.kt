package compose

import jetbrains.buildServer.configs.kotlin.DslContext
import jetbrains.buildServer.configs.kotlin.vcs.GitVcsRoot

object Vcs {
    object ComposeMultiplatform : GitVcsRoot({
        name = "Compose Main"
        pollInterval = 120
        url = "https://github.com/JetBrains/compose-multiplatform"
        branch = if (reposDefaultBranch != null) "refs/heads/$reposDefaultBranch" else "refs/heads/master"
        branchSpec = """
            +:refs/heads/*
            +:refs/tags/*
        """.trimIndent()
        useTagsAsBranches = true
        userForTags = "TeamCity"
        checkoutPolicy = AgentCheckoutPolicy.AUTO
        authMethod = token {
            userName = "oauth2"
            tokenId = DslContext.getParameter("compose.github.tokenId")
        }
    })

    object ComposeMultiplatformCore : GitVcsRoot({
        name = "Compose Core"
        url = "https://github.com/JetBrains/compose-multiplatform-core"
        branch = if (reposDefaultBranch != null) "refs/heads/$reposDefaultBranch" else "refs/heads/jb-main"
        branchSpec = """
            +:refs/heads/*
            +:refs/tags/*
        """.trimIndent()
        userForTags = "TeamCity"
        useTagsAsBranches = true
        authMethod = token {
            userName = "oauth2"
            tokenId = DslContext.getParameter("compose.github.tokenId")
        }
    })

    object Storytale : GitVcsRoot({
        name = "Storytale"
        pollInterval = 120
        url = "https://github.com/Kotlin/Storytale.git"
        branch = "refs/heads/main"
        branchSpec = """
            +:refs/heads/*
            +:refs/tags/*
        """.trimIndent()
        useTagsAsBranches = true
        userForTags = "TeamCity"
        checkoutPolicy = AgentCheckoutPolicy.AUTO
    })
}
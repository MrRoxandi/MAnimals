package dev.roxandi.manimals.core.command

import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.core.behavior.BehaviorRig
import dev.roxandi.manimals.core.behavior.horse
import dev.roxandi.manimals.engine.behavior.BehaviorGraph
import dev.roxandi.manimals.testkit.GoldenFile
import org.junit.jupiter.api.Test

class MaGraphTest {
    @Test
    fun `the behavior graph output is recorded`() {
        val behavior =
            """
            regions:
              activity:
                initial: idle
                states:
                  idle: { after: 1h -> idle }
                  walk: { after: 1h -> idle }
                transitions:
                  - on: petted -> walk
            """
        BehaviorRig(mutableMapOf("species/horse.yml" to horse(behavior))).use { rig ->
            rig.load()
            val graph = BehaviorGraph.mermaid(checkNotNull(rig.behavior("horse")))
            val actions =
                object : MaActions by FakeActions() {
                    override fun behaviorGraph(species: NamespacedId): String? = graph
                }
            val lines =
                MaCommand(actions, rig.mock)
                    .handle(rig.mock.consoleSender, listOf("behavior", "graph", "horse"))
            GoldenFile.assertMatches("behavior-graph.txt", lines.joinToString("\n", postfix = "\n"))
        }
    }
}

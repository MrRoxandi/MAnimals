package dev.roxandi.manimals.adapter.bettermodel

import org.junit.jupiter.api.AfterEach

class BetterModelBackendContractTest : ModelBackendContract() {
    private val world = BetterModelWorld()

    override val backend = world.backend()

    override val entity = world.entity

    @AfterEach
    fun tearDown() = world.close()
}

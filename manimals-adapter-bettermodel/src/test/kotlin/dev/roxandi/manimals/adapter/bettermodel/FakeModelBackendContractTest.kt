package dev.roxandi.manimals.adapter.bettermodel

import dev.roxandi.manimals.testkit.FakeModelBackend
import io.mockk.every
import io.mockk.mockk
import org.bukkit.entity.Entity
import java.util.UUID

class FakeModelBackendContractTest : ModelBackendContract() {
    override val backend = FakeModelBackend()

    override val entity: Entity = mockk { every { uniqueId } returns UUID.randomUUID() }
}

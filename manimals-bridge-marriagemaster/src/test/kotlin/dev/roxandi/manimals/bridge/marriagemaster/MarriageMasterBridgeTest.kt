package dev.roxandi.manimals.bridge.marriagemaster

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.util.UUID

@Tag("R-OWN-01")
class MarriageMasterBridgeTest {
    class Person(
        @get:JvmName("getUUID") val id: UUID,
        val partners: MutableList<Person> = mutableListOf(),
    )

    class Marriages(
        val owner: Person,
    ) {
        fun getPlayerData(id: UUID): Person {
            require(id == owner.id)
            return owner
        }
    }

    @Test
    fun `all current partners share access and divorce takes effect immediately`() {
        val owner = Person(UUID(1, 1))
        val first = Person(UUID(2, 2))
        val second = Person(UUID(3, 3))
        var enabled = true
        val bridge = MarriageMasterBridge(Marriages(owner), { enabled }, { error(it) })
        assertTrue(bridge.members(owner.id).isEmpty())
        owner.partners.addAll(listOf(first, second))
        assertEquals(setOf(first.id, second.id), bridge.members(owner.id))
        owner.partners.remove(first)
        assertEquals(setOf(second.id), bridge.members(owner.id))
        enabled = false
        assertTrue(bridge.members(owner.id).isEmpty())
    }

    @Test
    fun `an incompatible API or a failed lookup grants no rights and warns once`() {
        for (api in listOf(Any(), Marriages(Person(UUID(1, 1))))) {
            val warnings = mutableListOf<String>()
            val bridge = MarriageMasterBridge(api, { true }, warnings::add)
            repeat(2) { assertTrue(bridge.members(UUID(2, 2)).isEmpty()) }
            assertEquals(1, warnings.size)
        }
    }
}

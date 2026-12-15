package dev.roxandi.manimals.api

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.util.UUID

class PedigreeApiTest {
    @Test
    fun `the pedigree keeps the defaults of the rules`() {
        assertEquals(5, Pedigree.DEFAULT_GENERATIONS)
        assertEquals(50, Pedigree.DEFAULT_JOURNAL_LIMIT)
        assertEquals(32, Pedigree.MAX_GENERATIONS)
        assertEquals(6, JournalKind.entries.size)
    }

    @Test
    fun `parents may have an unknown side`() {
        val sire = UUID.randomUUID()
        val parents = Parents(sire, null)
        assertEquals(sire, parents.sire)
        assertNull(parents.dam)
        assertEquals(JournalKind.BIRTH, JournalEntry(1, JournalKind.BIRTH, "").kind)
    }

    @Test
    fun `the optional arguments of the pedigree have defaults`() {
        val seen = mutableListOf<String>()
        val pedigree =
            object : Pedigree {
                override fun parents(id: UUID): Parents? = null

                override fun ancestors(
                    id: UUID,
                    generations: Int,
                ): Map<UUID, Parents> = emptyMap()

                override fun inbreeding(
                    sire: UUID?,
                    dam: UUID?,
                    generations: Int,
                ): Double {
                    seen += "inbreeding $generations"
                    return 0.0
                }

                override fun birth(
                    child: UUID,
                    sire: UUID?,
                    dam: UUID?,
                    species: NamespacedId,
                    breed: String?,
                    tick: Long,
                    detail: String,
                ) {
                    seen += "birth $detail"
                }

                override fun note(
                    animal: UUID,
                    tick: Long,
                    kind: JournalKind,
                    detail: String,
                ) {
                    seen += "note $detail"
                }

                override fun journal(
                    animal: UUID,
                    limit: Int,
                ): List<JournalEntry> {
                    seen += "journal $limit"
                    return emptyList()
                }
            }
        val id = UUID.randomUUID()
        pedigree.inbreeding(id, id)
        pedigree.birth(id, null, null, NamespacedId.of("horse"), null, 1)
        pedigree.note(id, 2, JournalKind.NOTE)
        pedigree.journal(id)
        assertEquals(listOf("inbreeding 5", "birth ", "note ", "journal 50"), seen)
    }
}

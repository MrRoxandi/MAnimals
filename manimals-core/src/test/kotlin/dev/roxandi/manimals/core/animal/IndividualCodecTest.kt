package dev.roxandi.manimals.core.animal

import dev.roxandi.manimals.api.Gene
import dev.roxandi.manimals.api.ModuleDataCodec
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.engine.behavior.BehaviorSnapshot
import dev.roxandi.manimals.engine.behavior.EnteringSnapshot
import dev.roxandi.manimals.engine.behavior.NodeSnapshot
import dev.roxandi.manimals.engine.behavior.VarSnapshot
import dev.roxandi.manimals.engine.config.Ticks
import dev.roxandi.manimals.testkit.SeededRandom
import org.bukkit.NamespacedKey
import org.bukkit.persistence.PersistentDataContainer
import org.bukkit.persistence.PersistentDataType
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockbukkit.mockbukkit.MockBukkit
import org.mockbukkit.mockbukkit.persistence.PersistentDataContainerMock
import java.util.UUID

private fun key(name: String) = NamespacedKey("manimals", name)

/** Version 1 stored a count; version 2 renamed it. */
internal class CounterCodec(
    override val version: Int,
    override val id: NamespacedId = NamespacedId.of("truffles", "hunting"),
) : ModuleDataCodec<Int> {
    override fun encode(
        value: Int,
        into: PersistentDataContainer,
    ) {
        into.set(key(if (version == 1) "count" else "found"), PersistentDataType.INTEGER, value)
    }

    override fun decode(
        version: Int,
        from: PersistentDataContainer,
    ): Int = checkNotNull(from.get(key(if (version == 1) "count" else "found"), PersistentDataType.INTEGER))
}

private fun traits(random: SeededRandom): Set<String> =
    if (random.nextInt(2) == 0) emptySet() else setOf("fast", "fluffy${random.nextInt(3)}")

class IndividualCodecTest {
    private val codec = IndividualCodec()

    @BeforeEach
    fun setUp() {
        MockBukkit.mock()
    }

    @AfterEach
    fun tearDown() {
        MockBukkit.unmock()
    }

    private fun holder(): PersistentDataContainer = PersistentDataContainerMock()

    @Suppress("CyclomaticComplexMethod")
    private fun random(random: SeededRandom): Individual {
        val genes =
            (0 until random.nextInt(5)).associate { index ->
                val gene =
                    if (random.nextInt(2) == 0) {
                        Gene.Number((random.nextDouble() - 0.5) * 1e9)
                    } else {
                        Gene.Alleles("W".repeat(1 + random.nextInt(3)), "s")
                    }
                "gene_$index.x-y" to gene
            }
        val individual =
            Individual(
                id = UUID(random.nextInt(1_000_000).toLong(), random.nextInt(1_000_000).toLong()),
                species = NamespacedId.of(if (random.nextInt(2) == 0) "horse" else "fantasy/griffin"),
                breed = if (random.nextInt(2) == 0) null else "breed${random.nextInt(9)}",
                seed = random.nextInt(Int.MAX_VALUE) - Int.MAX_VALUE / 2L,
                genes = genes,
                personality =
                    if (random.nextInt(2) == 0) {
                        emptyMap()
                    } else {
                        mapOf("bravery" to random.nextDouble(), "sociability" to random.nextDouble())
                    },
                emotions =
                    if (random.nextInt(2) == 0) {
                        emptyMap()
                    } else {
                        mapOf("fear" to random.nextDouble(), "joy" to random.nextDouble())
                    },
                emotionsAt = random.nextInt(1_000_000).toLong(),
                needs =
                    if (random.nextInt(2) == 0) {
                        emptyMap()
                    } else {
                        mapOf(
                            NamespacedId.of("hunger") to random.nextDouble() * 100,
                            NamespacedId.of("dragons", "magic") to random.nextDouble() * 100,
                        )
                    },
                weight = random.nextDouble(),
                loadedTicks = random.nextInt(1_000_000).toLong(),
                seenAt = if (random.nextInt(2) == 0) null else random.nextInt(1_000_000).toLong(),
                behavior = if (random.nextInt(2) == 0) null else behavior(random),
                stage = if (random.nextInt(2) == 0) null else "stage${random.nextInt(4)}",
                stageTicks = if (random.nextInt(2) == 0) 0 else random.nextInt(1_000_000).toLong(),
                bonusDay = if (random.nextInt(2) == 0) null else random.nextInt(1_000_000).toLong(),
                bonusGiven = if (random.nextInt(2) == 0) 0 else random.nextInt(100_000).toLong(),
                traits = traits(random),
                skin = if (random.nextInt(2) == 0) null else "skin${random.nextInt(9)}",
                variant = "gray",
            )
        if (random.nextInt(2) == 0) return individual
        return individual.with(CounterCodec(2), random.nextInt(100), holder().adapterContext)
    }

    // Every kind of value a variable holds, a nested path and an unfinished transition.
    private fun behavior(random: SeededRandom) =
        BehaviorSnapshot(
            behaviorId = "fantasy/griffin",
            regions =
                mapOf(
                    "activity" to
                        listOf(
                            NodeSnapshot("activity/Rest", random.nextInt(100).toLong(), listOf(-1, 40), listOf(2)),
                            NodeSnapshot("activity/Rest/chew", 0),
                        ),
                    "mood" to listOf(NodeSnapshot("mood/calm", 7)),
                ),
            history = mapOf("activity/Rest" to "activity/Rest/chew"),
            vars =
                mapOf(
                    "count" to VarSnapshot(random.nextInt(100).toLong(), 20, 0.5),
                    "level" to VarSnapshot(random.nextDouble()),
                    "flag" to VarSnapshot(true),
                    "note" to VarSnapshot("world,1,2,3"),
                    "pause" to VarSnapshot(Ticks(40)),
                    "empty" to VarSnapshot(null),
                ),
            conditions = setOf("activity/Rest#t0"),
            entering = mapOf("activity" to EnteringSnapshot(1, "activity/Rest#t1"), "mood" to EnteringSnapshot(0)),
        )

    @Test
    @Tag("R-SIM-07")
    fun `the format of version 2 is read without a behavior`() {
        val holder = versionOne()
        val data = checkNotNull(holder.get(key("individual"), PersistentDataType.TAG_CONTAINER))
        data.set(key("version"), PersistentDataType.INTEGER, 2)
        data.set(key("loaded_ticks"), PersistentDataType.LONG, 500L)
        data.set(key("seen_at"), PersistentDataType.LONG, 900L)
        holder.set(key("individual"), PersistentDataType.TAG_CONTAINER, data)

        val read = checkNotNull(codec.read(holder))

        assertEquals(500L, read.loadedTicks)
        assertEquals(900L, read.seenAt)
        assertNull(read.behavior)
    }

    @Test
    @Tag("R-SIM-07")
    fun `the format of version 3 is read without a character or emotions`() {
        val holder = versionOne()
        val data = checkNotNull(holder.get(key("individual"), PersistentDataType.TAG_CONTAINER))
        data.set(key("version"), PersistentDataType.INTEGER, 3)
        data.set(key("loaded_ticks"), PersistentDataType.LONG, 500L)
        holder.set(key("individual"), PersistentDataType.TAG_CONTAINER, data)

        val read = checkNotNull(codec.read(holder))

        assertEquals(emptyMap<String, Double>(), read.personality)
        assertEquals(emptyMap<String, Double>(), read.emotions)
        assertEquals(0L, read.emotionsAt)
        // Version 4 had no needs and no weight yet.
        assertEquals(emptyMap<NamespacedId, Double>(), read.needs)
        assertEquals(1.0, read.weight)
        // Version 6 added the cause of a death, which an older animal does not have.
        assertNull(read.deathCause)
        // Version 7 added the stage of an animal: an older one starts in the stage of its species.
        assertNull(read.stage)
        assertEquals(0L, read.stageTicks)
        assertNull(read.bonusDay)
        assertEquals(0L, read.bonusGiven)
        // Version 8 added the traits of an animal: only a newborn inherits them.
        assertEquals(emptySet<String>(), read.traits)
        val saved = holder()
        codec.write(saved, read)
        val written = checkNotNull(saved.get(key("individual"), PersistentDataType.TAG_CONTAINER))
        assertEquals(10, written.get(key("version"), PersistentDataType.INTEGER))
        assertEquals("legacy", written.get(key("profile"), PersistentDataType.STRING))
    }

    @Test
    @Tag("R-SIM-07")
    fun `decoding what was encoded gives the same individual`() {
        val random = SeededRandom(7)
        repeat(300) {
            val individual = random(random)
            val holder = holder()
            codec.write(holder, individual)
            assertEquals(individual, codec.read(holder))
        }
    }

    /** Written key by key, as version 1 of the plugin saves it: this must stay readable. */
    private fun versionOne(): PersistentDataContainer {
        val holder = holder()
        val context = holder.adapterContext
        val data = context.newPersistentDataContainer()
        data.set(key("version"), PersistentDataType.INTEGER, 1)
        data.set(key("id"), PersistentDataType.STRING, "00000000-0000-0001-0000-000000000002")
        data.set(key("species"), PersistentDataType.STRING, "manimals:horse")
        data.set(key("breed"), PersistentDataType.STRING, "arab")
        data.set(key("seed"), PersistentDataType.LONG, 42L)
        val genes = context.newPersistentDataContainer()
        genes.set(key("speed"), PersistentDataType.DOUBLE, 0.25)
        genes.set(key("color"), PersistentDataType.LIST.strings(), listOf("W", "s"))
        data.set(key("genes"), PersistentDataType.TAG_CONTAINER, genes)
        val modules = context.newPersistentDataContainer()
        val section = context.newPersistentDataContainer()
        section.set(key("version"), PersistentDataType.INTEGER, 1)
        val hunting = context.newPersistentDataContainer()
        hunting.set(key("count"), PersistentDataType.INTEGER, 3)
        section.set(key("data"), PersistentDataType.TAG_CONTAINER, hunting)
        modules.set(NamespacedKey("truffles", "hunting"), PersistentDataType.TAG_CONTAINER, section)
        data.set(key("modules"), PersistentDataType.TAG_CONTAINER, modules)
        holder.set(key("individual"), PersistentDataType.TAG_CONTAINER, data)
        return holder
    }

    private val expectedGenes = mapOf("speed" to Gene.Number(0.25), "color" to Gene.Alleles("W", "s"))

    @Test
    @Tag("R-SIM-07")
    fun `the format of version 1 is read`() {
        val read = checkNotNull(codec.read(versionOne()))
        assertEquals(UUID(1, 2), read.id)
        assertEquals(NamespacedId.of("horse"), read.species)
        assertEquals("arab", read.breed)
        assertEquals(42L, read.seed)
        assertEquals(expectedGenes, read.genes)
        assertEquals(3, read.read(CounterCodec(1)))
        // Version 1 had no time of the animal.
        assertEquals(0, read.loadedTicks)
        assertNull(read.seenAt)
    }

    @Test
    @Tag("R-SIM-07")
    fun `old data goes through every migration and nothing is lost`() {
        val third =
            IndividualCodec(
                INDIVIDUAL_MIGRATIONS +
                    listOf<IndividualMigration> { data ->
                        val seed = checkNotNull(data.get(key("seed"), PersistentDataType.LONG))
                        data.remove(key("seed"))
                        data.set(key("seed"), PersistentDataType.LONG, seed + 1)
                    },
            )
        assertEquals(11, third.version)
        val holder = versionOne()
        val read = checkNotNull(third.read(holder))
        assertEquals(43L, read.seed)
        assertEquals("arab", read.breed)
        assertEquals(expectedGenes, read.genes)
        assertEquals(3, read.read(CounterCodec(1)))

        third.write(holder, read)
        // Data of the newest version is not migrated again.
        assertEquals(read, third.read(holder))
        assertThrows<IllegalArgumentException> { codec.read(holder) }
    }

    @Test
    @Tag("R-SIM-07")
    fun `a module section has its own version`() {
        val old = checkNotNull(codec.read(versionOne()))
        val upgraded =
            object : ModuleDataCodec<Int> by CounterCodec(2) {
                override fun decode(
                    version: Int,
                    from: PersistentDataContainer,
                ): Int = CounterCodec(2).decode(version, from) * if (version == 1) 10 else 1
            }
        assertEquals(30, old.read(upgraded))
        val saved = old.with(upgraded, 5, holder().adapterContext)
        assertEquals(5, saved.read(upgraded))
        // An older codec neither reads nor overwrites newer data.
        assertThrows<IllegalArgumentException> { saved.read(CounterCodec(1)) }
        assertThrows<IllegalArgumentException> { saved.with(CounterCodec(1), 1, holder().adapterContext) }
        assertNull(old.copy(sections = emptyMap()).read(upgraded))
    }

    @Test
    fun `data of a module nobody knows is written back`() {
        val holder = versionOne()
        codec.write(holder, checkNotNull(codec.read(holder)))
        assertEquals(3, codec.read(holder)?.read(CounterCodec(1)))
    }

    @Test
    @Tag("R-SPC-05")
    fun `no key is no individual and broken data is refused`() {
        assertNull(codec.read(holder()))
        val text = holder()
        text.set(key("individual"), PersistentDataType.STRING, "horse")
        assertThrows<IllegalArgumentException> { codec.read(text) }

        val breakers: List<(PersistentDataContainer) -> Unit> =
            listOf(
                { it.remove(key("version")) },
                { it.set(key("version"), PersistentDataType.INTEGER, 0) },
                { it.set(key("id"), PersistentDataType.STRING, "no uuid") },
                { it.set(key("species"), PersistentDataType.STRING, "No Species") },
                { it.remove(key("seed")) },
                { data ->
                    val genes = data.adapterContext.newPersistentDataContainer()
                    genes.set(key("color"), PersistentDataType.LIST.strings(), listOf("W"))
                    data.set(key("genes"), PersistentDataType.TAG_CONTAINER, genes)
                },
            )
        breakers.forEach { breaker ->
            val holder = versionOne()
            val data = checkNotNull(holder.get(key("individual"), PersistentDataType.TAG_CONTAINER))
            breaker(data)
            holder.set(key("individual"), PersistentDataType.TAG_CONTAINER, data)
            assertThrows<IllegalArgumentException> { codec.read(holder) }
        }
    }
}

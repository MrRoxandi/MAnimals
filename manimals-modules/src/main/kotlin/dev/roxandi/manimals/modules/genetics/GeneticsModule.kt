package dev.roxandi.manimals.modules.genetics

import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.AnimalModule
import dev.roxandi.manimals.api.ContentSnapshot
import dev.roxandi.manimals.api.Genetics
import dev.roxandi.manimals.api.MAnimals
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.Offspring
import dev.roxandi.manimals.api.Registries
import dev.roxandi.manimals.engine.emotion.Personality
import dev.roxandi.manimals.modules.genetics.config.geneticsRules
import dev.roxandi.manimals.modules.genetics.domain.GeneticsRules
import dev.roxandi.manimals.modules.genetics.domain.cross
import dev.roxandi.quill.core.MapNode
import dev.roxandi.quill.core.YamlLoader
import java.nio.file.Files
import java.nio.file.Path

/**
 * The genes, traits and character of a newborn (R-GEN-01, R-GEN-02, R-GEN-04, R-GEN-06, R-PERS-02). The rules are in
 * the pure `domain` package; this module reads the settings and gives the service to the reproduction module, which
 * gives the newborn its body (P3-04). The `size` gene of a wild animal is applied by the core while it draws a model.
 */
public class GeneticsModule(
    private val services: MAnimals,
    private val dataFolder: Path? = null,
    private val log: (String) -> Unit = {},
) : AnimalModule,
    Genetics {
    override val id: NamespacedId = NamespacedId.of("genetics")

    @Volatile
    private var rules: GeneticsRules = GeneticsRules()

    // The character axes the server has; the core rolls the same ones for a wild animal (R-PERS-01).
    @Volatile
    private var axes: Collection<String> = Personality.AXES

    override fun onLoad(registries: Registries) {
        axes =
            registries.personalityAxes
                .all()
                .map { it.id.path }
                .ifEmpty { Personality.AXES }
        registries.genetics.register(this)
    }

    override fun onEnable(snapshot: ContentSnapshot) {
        readRules()
    }

    override fun onReload(snapshot: ContentSnapshot) {
        readRules()
    }

    override fun offspring(
        mother: Animal,
        father: Animal,
        seed: Long,
    ): Offspring {
        // An unknown species cannot roll anything: the newborn keeps the data of its mother.
        return offspring(mother.species, mother, father, seed)
            ?: Offspring(mother.genes, mother.traits, mother.personality)
    }

    override fun offspring(
        species: NamespacedId,
        mother: Animal,
        father: Animal,
        seed: Long,
    ): Offspring? = services.species().get(species)?.let { cross(it, mother, father, seed, axes, rules) }

    private fun readRules() {
        val text = dataFolder?.resolve("config.yml")?.takeIf(Files::isRegularFile)?.let(Files::readString)
        val root = text?.let { YamlLoader.load("config.yml", it).root as? MapNode }
        rules = geneticsRules(root, log)
    }
}

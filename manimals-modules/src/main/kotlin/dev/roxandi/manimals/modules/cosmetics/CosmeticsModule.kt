package dev.roxandi.manimals.modules.cosmetics

import dev.roxandi.manimals.api.AccessRights
import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.AnimalModule
import dev.roxandi.manimals.api.Cosmetic
import dev.roxandi.manimals.api.CosmeticReasons
import dev.roxandi.manimals.api.CosmeticRender
import dev.roxandi.manimals.api.Cosmetics
import dev.roxandi.manimals.api.MAnimals
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.Registries
import dev.roxandi.manimals.api.SimulationTurn
import dev.roxandi.manimals.api.providers.ItemProviders
import dev.roxandi.manimals.api.providers.ItemRef
import dev.roxandi.manimals.api.providers.ModelTracker
import dev.roxandi.manimals.engine.model.BoneSize
import dev.roxandi.manimals.modules.cosmetics.domain.Fitting
import dev.roxandi.manimals.modules.cosmetics.domain.Lookup
import dev.roxandi.manimals.modules.cosmetics.domain.attaches
import dev.roxandi.manimals.modules.cosmetics.domain.hasBone
import dev.roxandi.manimals.modules.cosmetics.domain.lacksBone
import dev.roxandi.manimals.modules.cosmetics.domain.lookup
import dev.roxandi.manimals.modules.cosmetics.domain.pickSize
import dev.roxandi.manimals.modules.cosmetics.domain.refusal
import dev.roxandi.manimals.modules.cosmetics.domain.sizeOf
import org.bukkit.Color
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.LeatherArmorMeta
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Puts items on animals and draws them on the model (R-COS-01 … R-COS-09). */
@Suppress("TooManyFunctions", "ReturnCount")
public class CosmeticsModule(
    private val services: MAnimals,
) : AnimalModule,
    Cosmetics {
    override val id: NamespacedId = NamespacedId.of("cosmetics")

    private lateinit var items: ItemProviders
    private val control get() = services.control()

    // The tracker each animal was drawn with last; a new one means that the model was drawn again.
    private val drawn = ConcurrentHashMap<UUID, ModelTracker>()

    override fun onLoad(registries: Registries) {
        items = registries.itemProviders
        registries.moduleData.register(CosmeticsData)
    }

    override fun onForget(animal: Animal) {
        drawn.remove(animal.id)
    }

    override fun catalog(): Map<String, Cosmetic> = services.cosmeticCatalog()

    override fun worn(animal: Animal): Map<String, List<String>> =
        state(animal).slots.mapValues { (_, entries) -> entries.mapNotNull { of(ref(it))?.id } }

    override fun enabled(animal: Animal): Set<String> =
        entries(animal).flatMapTo(linkedSetOf()) { of(ref(it.second))?.enables.orEmpty() }

    override fun of(item: ItemStack): Cosmetic? = items.refOf(item)?.toString()?.let(::of)

    override fun check(
        animal: Animal,
        item: ItemStack,
    ): String? {
        val cosmetic = of(item) ?: return CosmeticReasons.NOT_A_COSMETIC
        return fitting(animal, cosmetic)?.let(::refusal)
    }

    override fun equip(
        animal: Animal,
        player: Player,
        item: ItemStack,
    ): String? {
        val cosmetic = of(item) ?: return CosmeticReasons.NOT_A_COSMETIC
        if (services.ownership()?.can(animal, player.uniqueId, AccessRights.MANAGE) == false) {
            return CosmeticReasons.NOT_ALLOWED
        }
        fitting(animal, cosmetic)?.let(::refusal)?.let { return it }
        val itemRef = checkNotNull(items.refOf(item)).toString()
        val color = (item.itemMeta as? LeatherArmorMeta)?.color?.takeIf { cosmetic.tint.isNotEmpty() }
        val entry = color?.let { "$itemRef;${Integer.toHexString(it.asRGB())}" } ?: itemRef
        val current = state(animal)
        val slots = current.slots + (cosmetic.slot to current.slots[cosmetic.slot].orEmpty() + entry)
        if (!control.writeData(animal, CosmeticsData, Worn(slots))) return CosmeticReasons.NOT_ALLOWED
        item.amount -= 1
        draw(animal, cosmetic, entry)
        return null
    }

    override fun unequip(
        animal: Animal,
        player: Player,
        slot: String,
    ): Boolean {
        val current = state(animal)
        val entry = current.slots[slot]?.lastOrNull() ?: return false
        if (services.ownership()?.can(animal, player.uniqueId, AccessRights.MANAGE) == false) return false
        val cosmetic = of(ref(entry)) ?: return false
        val rest = current.slots[slot].orEmpty().dropLast(1)
        control.writeData(animal, CosmeticsData, Worn(current.slots + (slot to rest)))
        erase(animal, cosmetic)
        // What the item hides or shows must be right for what is still worn.
        entries(animal).forEach { (_, left) -> of(ref(left))?.let { draw(animal, it, left) } }
        ItemRef.parse(ref(entry))?.let { items.item(it, 1) }?.let { player.inventory.addItem(it) }
        return true
    }

    // The model was drawn again (a stage, a reload): everything worn is put on it once more.
    override fun onSimulate(turn: SimulationTurn) {
        val animal = turn.animal
        val tracker = control.tracker(animal) ?: return
        if (drawn.put(animal.id, tracker) === tracker) return
        entries(animal).forEach { (_, entry) -> of(ref(entry))?.let { draw(animal, it, entry) } }
    }

    private fun of(ref: String): Cosmetic? = catalog().values.firstOrNull { ref in it.items.keys }

    private fun ref(entry: String): String = entry.substringBefore(';')

    private fun state(animal: Animal): Worn =
        try {
            control.readData(animal, CosmeticsData) ?: Worn()
        } catch (_: IllegalArgumentException) {
            Worn()
        }

    // The slot and the entry of everything worn, in the order of the slots of the species.
    private fun entries(animal: Animal): List<Pair<String, String>> =
        state(animal).slots.flatMap { (slot, list) -> list.map { slot to it } }

    private fun bones(animal: Animal): Set<String> =
        control.modelOf(animal)?.let { services.models()?.listBones(it) }.orEmpty()

    private fun renderOf(
        animal: Animal,
        cosmetic: Cosmetic,
    ): Lookup {
        val species = services.species().get(animal.species)
        val skin =
            animal.skin
                ?.let { species?.skins?.get(it) }
                ?.cosmetics
                .orEmpty()
        return lookup(cosmetic, animal.species.path, species?.templates.orEmpty(), skin)
    }

    // Everything R-COS-05 asks about; null when the species or the cosmetic cannot be looked at.
    private fun fitting(
        animal: Animal,
        cosmetic: Cosmetic,
    ): Fitting? {
        val species =
            services.species().get(animal.species)
                ?: return Fitting(Lookup.Missing, false, null, null, false, 0, 0, false, 0, 0, null)
        val found = renderOf(animal, cosmetic)
        val render = (found as? Lookup.Found)?.render
        val current = entries(animal)
        val wornCosmetics = current.mapNotNull { (slot, entry) -> of(ref(entry))?.let { slot to it } }
        return Fitting(
            lookup = found,
            lacksBone = render?.let { lacksBone(it, bones(animal)) } ?: false,
            stage = animal.stage,
            requiresStage = cosmetic.requiresStage,
            slotKnown = cosmetic.slot in species.cosmeticSlots,
            slotMax = species.cosmeticSlots[cosmetic.slot]?.max ?: 0,
            occupied = state(animal).slots[cosmetic.slot].orEmpty().size,
            conflicts =
                wornCosmetics.any { (slot, other) -> slot in cosmetic.conflicts || cosmetic.slot in other.conflicts },
            attached =
                wornCosmetics.sumOf { (_, other) ->
                    ((renderOf(animal, other) as? Lookup.Found)?.render)?.let(::attaches) ?: 0
                },
            adds = render?.let(::attaches) ?: 0,
            maxAttached = species.maxAttached,
        )
    }

    // ---- drawing ----

    private fun draw(
        animal: Animal,
        cosmetic: Cosmetic,
        entry: String,
    ) {
        val tracker = control.tracker(animal) ?: return
        val backend = services.models() ?: return
        val bones = bones(animal)
        val render = (renderOf(animal, cosmetic) as? Lookup.Found)?.render ?: return
        cosmetic.hides.forEach { group ->
            bones.filter { hasBone("hide#$group", listOf(it)) }.forEach { backend.setPartVisible(tracker, it, false) }
        }
        val color =
            entry
                .substringAfter(';', "")
                .takeIf { it.isNotEmpty() }
                ?.toIntOrNull(HEX)
                ?.let(Color::fromRGB)
        show(backend, tracker, render, bones, cosmetic, color)
    }

    private fun show(
        backend: dev.roxandi.manimals.api.providers.ModelBackend,
        tracker: ModelTracker,
        render: CosmeticRender,
        bones: Set<String>,
        cosmetic: Cosmetic,
        color: Color?,
    ) {
        when (render) {
            is CosmeticRender.Part -> {
                val bone = bones.firstOrNull { it == "part#${render.part}" } ?: return
                backend.setPartVisible(tracker, bone, true)
                color?.let { paint ->
                    cosmetic.tint.values
                        .flatten()
                        .forEach { backend.setTint(tracker, it, paint) }
                }
            }

            is CosmeticRender.Attach -> {
                val bone = render.bone?.let { want -> bones.firstOrNull { hasBone(want, listOf(it)) } } ?: return
                val model = attachedModel(backend, render, bone) ?: return
                backend.attach(tracker, bone, model, render.fit)
            }

            is CosmeticRender.Composite -> {
                render.pieces.forEach { show(backend, tracker, it, bones, cosmetic, color) }
            }
        }
    }

    // R-COS-06: the model of a size that the bone asks for, the nearest smaller one, then the nearest larger.
    private fun attachedModel(
        backend: dev.roxandi.manimals.api.providers.ModelBackend,
        render: CosmeticRender.Attach,
        bone: String,
    ): NamespacedId? {
        val base = modelId(render.model) ?: return null
        val wanted = sizeOf(bone)
        if (!render.sizeFromBone || wanted == null) return base.takeIf { backend.listBones(it).isNotEmpty() }
        val available =
            BoneSize.entries.filterTo(linkedSetOf()) { backend.listBones(sized(base, it)).isNotEmpty() }
        return pickSize(wanted, available)?.let { sized(base, it) }
            ?: base.takeIf { backend.listBones(it).isNotEmpty() }
    }

    private fun sized(
        base: NamespacedId,
        size: BoneSize,
    ): NamespacedId = requireNotNull(NamespacedId.parse("${base.namespace}:${base.path}_${size.name.lowercase()}"))

    private fun erase(
        animal: Animal,
        cosmetic: Cosmetic,
    ) {
        val tracker = control.tracker(animal) ?: return
        val backend = services.models() ?: return
        val bones = bones(animal)
        val render = (renderOf(animal, cosmetic) as? Lookup.Found)?.render ?: return
        cosmetic.hides.forEach { group ->
            bones.filter { hasBone("hide#$group", listOf(it)) }.forEach { backend.setPartVisible(tracker, it, true) }
        }
        hide(backend, tracker, render, bones, cosmetic)
    }

    private fun hide(
        backend: dev.roxandi.manimals.api.providers.ModelBackend,
        tracker: ModelTracker,
        render: CosmeticRender,
        bones: Set<String>,
        cosmetic: Cosmetic,
    ) {
        when (render) {
            is CosmeticRender.Part -> {
                bones.firstOrNull { it == "part#${render.part}" }?.let { backend.setPartVisible(tracker, it, false) }
                cosmetic.tint.values
                    .flatten()
                    .forEach { backend.setTint(tracker, it, null) }
            }

            is CosmeticRender.Attach -> {
                render.bone
                    ?.let { want ->
                        bones.firstOrNull { hasBone(want, listOf(it)) }
                    }?.let { backend.detach(tracker, it) }
            }

            is CosmeticRender.Composite -> {
                render.pieces.forEach { hide(backend, tracker, it, bones, cosmetic) }
            }
        }
    }

    private fun modelId(name: String): NamespacedId? =
        NamespacedId.parse(if (':' in name) name else "${NamespacedId.DEFAULT_NAMESPACE}:$name")
}

private const val HEX = 16

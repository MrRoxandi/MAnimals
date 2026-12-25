package dev.roxandi.manimals.modules.cosmetics

import dev.roxandi.manimals.api.AccessRights
import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.AnimalModule
import dev.roxandi.manimals.api.Cosmetic
import dev.roxandi.manimals.api.CosmeticEffects
import dev.roxandi.manimals.api.CosmeticReasons
import dev.roxandi.manimals.api.CosmeticRender
import dev.roxandi.manimals.api.Cosmetics
import dev.roxandi.manimals.api.MAnimals
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.Registries
import dev.roxandi.manimals.api.SimulationTurn
import dev.roxandi.manimals.api.providers.ItemProviders
import dev.roxandi.manimals.api.providers.ItemRef
import dev.roxandi.manimals.api.providers.ModelBackend
import dev.roxandi.manimals.api.providers.ModelTracker
import dev.roxandi.manimals.api.providers.ModelTransform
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
import org.bukkit.NamespacedKey
import org.bukkit.attribute.Attribute
import org.bukkit.attribute.AttributeModifier
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.LeatherArmorMeta
import java.util.Collections
import java.util.WeakHashMap

/** Puts items on animals and draws them on the model (R-COS-01 … R-COS-09). */
@Suppress("TooManyFunctions", "ReturnCount")
public class CosmeticsModule(
    private val services: MAnimals,
) : AnimalModule,
    Cosmetics {
    override val id: NamespacedId = NamespacedId.of("cosmetics")

    private lateinit var items: ItemProviders
    private val control get() = services.control()

    // The live animator owns the tracker. Keeping it alive here would also retain the unloaded body.
    private val drawn = Collections.synchronizedMap(WeakHashMap<ModelTracker, Unit>())

    override fun onLoad(registries: Registries) {
        items = registries.itemProviders
        registries.moduleData.register(CosmeticsData)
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
        return refusal(fitting(animal, cosmetic))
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
        refusal(fitting(animal, cosmetic))?.let { return it }
        val itemRef = checkNotNull(items.refOf(item)).toString()
        if (item.amount < 1) return CosmeticReasons.NOT_A_COSMETIC
        val entry = snapshot(itemRef, item)
        val current = state(animal)
        val slots = current.slots + (cosmetic.slot to current.slots[cosmetic.slot].orEmpty() + entry)
        if (!control.writeData(animal, CosmeticsData, Worn(slots))) return CosmeticReasons.NOT_ALLOWED
        item.amount -= 1
        redraw(animal)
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
        val cosmetic = of(ref(entry))
        val returned = restore(entry) ?: legacy(entry) ?: return false
        val free = player.inventory.storageContents.indexOfFirst { it == null || it.type.isAir }
        if (free < 0) return false
        val rest = current.slots[slot].orEmpty().dropLast(1)
        if (!control.writeData(animal, CosmeticsData, Worn(current.slots + (slot to rest)))) return false
        player.inventory.setItem(free, returned)
        if (cosmetic != null) erase(animal, cosmetic, rest.size, entry)
        redraw(animal)
        return true
    }

    private fun legacy(entry: String): ItemStack? {
        val item = ItemRef.parse(ref(entry))?.let { items.item(it, 1) } ?: return null
        entry.substringAfter(';', "").toIntOrNull(HEX)?.let { rgb ->
            item.editMeta { (it as? LeatherArmorMeta)?.setColor(Color.fromRGB(rgb)) }
        }
        return item
    }

    // The model was drawn again (a stage, a reload): everything worn is put on it once more.
    override fun onSimulate(turn: SimulationTurn) {
        val animal = turn.animal
        val tracker = control.tracker(animal) ?: return
        if (tracker in drawn) return
        redraw(animal)
    }

    private fun redraw(animal: Animal) {
        control.tracker(animal)?.let { drawn[it] = Unit }
        val order =
            services
                .species()
                .get(animal.species)
                ?.cosmeticSlots
                .orEmpty()
        val effects = mutableListOf<CosmeticEffects>()
        state(animal).slots.entries.sortedBy { order[it.key]?.order }.forEach { (_, entries) ->
            entries.forEachIndexed { index, entry ->
                of(ref(entry))?.let {
                    effects += it.effects
                    draw(animal, it, entry, index)
                }
            }
        }
        control.equipment(animal, effects)
        val armor = control.body(animal)?.getAttribute(Attribute.ARMOR) ?: return
        val key = NamespacedKey("manimals", "cosmetic_armor")
        armor.modifiers.filter { it.key == key }.forEach(armor::removeModifier)
        val bonus = effects.sumOf { it.armor }
        if (bonus > 0) armor.addTransientModifier(AttributeModifier(key, bonus, AttributeModifier.Operation.ADD_NUMBER))
    }

    private fun of(ref: String): Cosmetic? = catalog().values.firstOrNull { ref in it.items.keys }

    private fun ref(entry: String): String = entry.substringBefore(';')

    private fun state(animal: Animal): Worn = control.readData(animal, CosmeticsData) ?: Worn()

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

    // Everything R-COS-05 asks about.
    private fun fitting(
        animal: Animal,
        cosmetic: Cosmetic,
    ): Fitting {
        val species =
            services.species().get(animal.species)
                ?: return Fitting(Lookup.Missing, false, null, null, false, 0, 0, false, 0, 0, null)
        val found = renderOf(animal, cosmetic)
        val render = (found as? Lookup.Found)?.render
        val current = entries(animal)
        val wornCosmetics = current.mapNotNull { (slot, entry) -> of(ref(entry))?.let { slot to it } }
        return Fitting(
            lookup = found,
            lacksBone =
                render?.let {
                    val index = state(animal).slots[cosmetic.slot].orEmpty().size
                    lacksBone(
                        resolve(it, species.cosmeticSlots[cosmetic.slot]?.bones?.getOrNull(index), null),
                        bones(animal),
                    )
                } ?: false,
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
        index: Int,
    ) {
        val tracker = control.tracker(animal) ?: return
        val backend = services.models() ?: return
        val bones = bones(animal)
        val render = resolved(animal, cosmetic, index, entry) ?: return
        cosmetic.hides.forEach { group ->
            bones.filter { hasBone("hide#$group", listOf(it)) }.forEach { backend.setPartVisible(tracker, it, false) }
        }
        val color =
            entry
                .substringAfter(';', "")
                .substringBefore(';')
                .takeIf { it.isNotEmpty() }
                ?.toIntOrNull(HEX)
                ?.let(Color::fromRGB)
        show(backend, tracker, render, bones, cosmetic, color)
    }

    private fun show(
        backend: ModelBackend,
        tracker: ModelTracker,
        render: CosmeticRender,
        bones: Set<String>,
        cosmetic: Cosmetic,
        color: Color?,
    ) {
        when (render) {
            is CosmeticRender.Part -> {
                val bone = render.boneIn(bones) ?: return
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
                val fits = cosmetic.effects.fits
                val size = bone.substringAfter('@', "")
                backend.attach(tracker, bone, model, fits[size] ?: render.fit)
            }

            is CosmeticRender.Composite -> {
                render.pieces.forEach { show(backend, tracker, it, bones, cosmetic, color) }
            }
        }
    }

    // R-COS-06: the model of a size that the bone asks for, the nearest smaller one, then the nearest larger.
    private fun attachedModel(
        backend: ModelBackend,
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
        index: Int,
        entry: String,
    ) {
        val tracker = control.tracker(animal) ?: return
        val backend = services.models() ?: return
        val bones = bones(animal)
        val render = resolved(animal, cosmetic, index, entry) ?: return
        cosmetic.hides.forEach { group ->
            bones.filter { hasBone("hide#$group", listOf(it)) }.forEach { backend.setPartVisible(tracker, it, true) }
        }
        hide(backend, tracker, render, bones, cosmetic)
    }

    private fun hide(
        backend: ModelBackend,
        tracker: ModelTracker,
        render: CosmeticRender,
        bones: Set<String>,
        cosmetic: Cosmetic,
    ) {
        when (render) {
            is CosmeticRender.Part -> {
                render.boneIn(bones)?.let { backend.setPartVisible(tracker, it, false) }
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

    private fun CosmeticRender.Part.boneIn(bones: Set<String>): String? =
        bones.firstOrNull { hasBone("part#$part", listOf(it)) }

    private fun resolved(
        animal: Animal,
        cosmetic: Cosmetic,
        index: Int,
        entry: String,
    ): CosmeticRender? {
        val render = (renderOf(animal, cosmetic) as? Lookup.Found)?.render ?: return null
        val slot =
            services
                .species()
                .get(animal.species)
                ?.cosmeticSlots
                ?.get(cosmetic.slot)
        val models = cosmetic.effects.models
        val fields = entry.split(';', limit = ENTRY_FIELDS)
        val variant =
            listOfNotNull(
                fields.getOrNull(2),
                fields.getOrNull(3),
                cosmetic.items[ref(entry)],
            ).firstNotNullOfOrNull(models::get)
        val fits = cosmetic.effects.fits
        return resolve(render, slot?.bones?.getOrNull(index), variant, fits[animal.species.path], fits["default"])
    }

    private fun resolve(
        render: CosmeticRender,
        bone: String?,
        variant: String?,
        fit: ModelTransform? = null,
        fallback: ModelTransform? = null,
    ): CosmeticRender =
        when (render) {
            is CosmeticRender.Part -> {
                render
            }

            is CosmeticRender.Attach -> {
                render.copy(
                    bone = render.bone ?: bone ?: "",
                    model = variant ?: render.model,
                    fit = fit ?: render.fit.takeUnless { it == ModelTransform() } ?: fallback ?: render.fit,
                )
            }

            is CosmeticRender.Composite -> {
                CosmeticRender.Composite(render.pieces.map { resolve(it, bone, variant, fit, fallback) })
            }
        }

    private fun modelId(name: String): NamespacedId? =
        NamespacedId.parse(if (':' in name) name else "${NamespacedId.DEFAULT_NAMESPACE}:$name")
}

private const val HEX = 16

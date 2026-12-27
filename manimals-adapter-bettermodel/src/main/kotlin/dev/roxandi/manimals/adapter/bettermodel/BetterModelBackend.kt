package dev.roxandi.manimals.adapter.bettermodel

import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.providers.AnimationMode
import dev.roxandi.manimals.api.providers.ModelBackend
import dev.roxandi.manimals.api.providers.ModelClip
import dev.roxandi.manimals.api.providers.ModelTracker
import dev.roxandi.manimals.api.providers.ModelTransform
import dev.roxandi.manimals.api.providers.Vec3
import kr.toxicity.model.api.BetterModel
import kr.toxicity.model.api.BetterModelPlatform
import kr.toxicity.model.api.animation.AnimationIterator
import kr.toxicity.model.api.animation.AnimationModifier
import kr.toxicity.model.api.bone.RenderedBone
import kr.toxicity.model.api.bukkit.BetterModelBukkit
import kr.toxicity.model.api.bukkit.platform.BukkitAdapter
import kr.toxicity.model.api.data.blueprint.BlueprintAnimation
import kr.toxicity.model.api.data.renderer.RendererGroup
import kr.toxicity.model.api.event.ModelSpawnAtPlayerEvent
import kr.toxicity.model.api.event.PluginEndReloadEvent
import kr.toxicity.model.api.event.PluginStartReloadEvent
import kr.toxicity.model.api.tracker.EntityTracker
import kr.toxicity.model.api.tracker.ModelScaler
import kr.toxicity.model.api.tracker.TrackerUpdateAction
import kr.toxicity.model.api.util.TransformedItemStack
import kr.toxicity.model.api.util.function.BonePredicate
import org.bukkit.Color
import org.bukkit.NamespacedKey
import org.bukkit.entity.Entity
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.Plugin
import org.joml.Vector3f
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.function.Predicate
import kotlin.math.roundToLong

// BetterModel keeps a tracker on the entity across restarts; this remembers which one is ours.
private val MODEL = NamespacedKey(NamespacedId.DEFAULT_NAMESPACE, "model")

private const val NO_TINT = 0xFFFFFF

// BetterModel measures animations in seconds.
private const val TICKS_PER_SECOND = 20

// Where a bone is from its entity, and how it is turned.
internal class BonePlace(
    val position: Vector3f,
    val rotation: Vector3f,
)

// BetterModel replaces its trackers when it reloads, so the handle keeps only what finds the current one.
private class Handle(
    val entity: Entity,
    val model: String,
) : ModelTracker {
    var animation: String? = null
    val channels = mutableMapOf<String, String>()
    var tilted: EntityTracker? = null

    @Volatile
    var angles = 0f to 0f
    var textures = emptyMap<String, TransformedItemStack>()

    fun item(bone: RenderedBone): TransformedItemStack = textures[bone.name().rawName()] ?: bone.group.itemStack
}

/**
 * BetterModel indexes models by file name: both `manimals:horse` and `pack:animals/horse` name `horse`.
 * BetterModel lowercases bone names, so bones are matched ignoring case.
 */
@Suppress("TooManyFunctions")
public class BetterModelBackend internal constructor(
    private val warn: (String) -> Unit,
    // A test cannot make BetterModel answer this: MockK fails to mock the JOML vectors on Java 25.
    private val place: (RenderedBone) -> BonePlace,
) : ModelBackend {
    private val managed = ConcurrentHashMap<UUID, String>()

    /** Match only our own trackers, including replacements created by a BetterModel reload. */
    public fun filterViewers(
        plugin: Plugin,
        ready: (UUID) -> Boolean,
    ) {
        BetterModelBukkit.platform().eventBus().subscribe(plugin, ModelSpawnAtPlayerEvent::class.java) { event ->
            val tracker = event.tracker as? EntityTracker ?: return@subscribe
            if (managed[tracker.sourceEntity().uuid()] == tracker.name() && !ready(event.player.uuid())) {
                event.isCancelled = true
            }
        }
    }

    public constructor(warn: (String) -> Unit) : this(
        warn,
        { BonePlace(it.worldPosition(), it.worldRotation()) },
    )

    public override fun hasModel(model: NamespacedId): Boolean =
        BetterModel
            .modelOrNull(model.fileName)
            ?.rendererGroups()
            ?.values
            ?.any { it.drawable() } == true

    public override fun refreshViewers(
        tracker: ModelTracker,
        ready: (UUID) -> Boolean,
    ) {
        val target = find(tracker as Handle) ?: return
        val registry = target.registry()
        registry.viewedPlayer().forEach { viewer ->
            val id = viewer.uuid()
            if (ready(id) && !target.isSpawned(id)) registry.spawnIfNotSpawned(viewer.player())
        }
    }

    public override fun spawnTracker(
        entity: Entity,
        model: NamespacedId,
    ): ModelTracker? {
        val name = model.fileName
        if (entity.persistentDataContainer.get(MODEL, PersistentDataType.STRING) != name) removeTracker(entity)
        val renderer = BetterModel.modelOrNull(name) ?: return null
        entity.persistentDataContainer.set(MODEL, PersistentDataType.STRING, name)
        managed[entity.uniqueId] = name
        renderer.getOrCreate(BukkitAdapter.adapt(entity))
        return Handle(entity, name)
    }

    public override fun removeTracker(entity: Entity) {
        managed.remove(entity.uniqueId)
        val name = entity.persistentDataContainer.get(MODEL, PersistentDataType.STRING) ?: return
        find(entity, name)?.close()
        entity.persistentDataContainer.remove(MODEL)
    }

    public override fun playAnimation(
        tracker: ModelTracker,
        name: String,
        mode: AnimationMode,
    ) {
        val handle = tracker as Handle
        val target = find(handle) ?: return
        if (name !in target.renderer().animations()) return
        // BetterModel stacks animations; the one this replaces must not come back when it ends.
        handle.animation?.takeIf { it != name }?.let(target::stopAnimation)
        val type =
            when (mode) {
                AnimationMode.LOOP -> AnimationIterator.Type.LOOP
                AnimationMode.ONCE -> AnimationIterator.Type.PLAY_ONCE
            }
        target.animate(name, AnimationModifier.builder().type(type).build())
        handle.animation = name
    }

    public override fun channel(
        tracker: ModelTracker,
        layer: String,
        clip: ModelClip?,
    ) {
        val handle = tracker as Handle
        val target = find(handle) ?: return
        handle.channels.remove(layer)?.let(target::stopAnimation)
        val raw = clip?.let { target.renderer().animations()[it.name] } ?: return
        val name = "manimals:$layer:${clip.name}"
        val animation =
            BlueprintAnimation(
                name,
                raw.loop(),
                raw.length(),
                raw.override(),
                raw.animator(),
                raw.script(),
                raw.emptyAnimator(),
            )
        val type = if (clip.once) AnimationIterator.Type.PLAY_ONCE else AnimationIterator.Type.LOOP
        val modifier =
            AnimationModifier
                .builder()
                .type(type)
                .start(clip.blend)
                .priority(clip.priority)
                .speed { clip.speed() }
                .build()
        target.animate(animation, modifier)
        if (clip.bones.isNotEmpty()) {
            target.stopAnimation({ it.name().rawName() !in clip.bones }, name)
        }
        handle.channels[layer] = name
    }

    public override fun stopAnimation(tracker: ModelTracker) {
        val handle = tracker as Handle
        handle.channels.keys
            .toList()
            .forEach { channel(tracker, it, null) }
        val name = handle.animation ?: return
        find(handle)?.stopAnimation(name)
        handle.animation = null
    }

    public override fun tilt(
        tracker: ModelTracker,
        pitch: Double,
        roll: Double,
    ) {
        val target = find(tracker as Handle) ?: return
        tracker.angles = Math.toRadians(pitch).toFloat() to Math.toRadians(roll).toFloat()
        if (tracker.tilted === target) return
        tracker.tilted = target
        target.bones().filter { it.parent == null }.forEach { root ->
            root.addLocalRotModifier({ it === root }) { rotation ->
                val (x, z) = tracker.angles
                rotation.rotateX(x).rotateZ(z)
            }
        }
    }

    public override fun setScale(
        tracker: ModelTracker,
        scale: Double,
    ) {
        // R-LIFE-02: the model grows with the animal; the scaler of BetterModel keeps the proportions of the bones.
        val target = find(tracker as Handle) ?: return
        target.scaler(ModelScaler.value(scale.toFloat()))
        target.forceUpdate(true)
    }

    public override fun setTint(
        tracker: ModelTracker,
        bone: String,
        color: Color?,
    ) {
        find(tracker as Handle)?.update(TrackerUpdateAction.tint(color?.asRGB() ?: NO_TINT), withChildren(bone))
    }

    public override fun setTextures(
        tracker: ModelTracker,
        source: NamespacedId?,
    ) {
        val handle = tracker as Handle
        val target = find(handle) ?: return
        val renderer = source?.let { BetterModel.modelOrNull(it.fileName) }
        if (source != null && renderer == null) warn("missing texture set $source")
        handle.textures =
            renderer
                ?.flatten()
                ?.toList()
                .orEmpty()
                .filterNot { it.itemStack.isAir }
                .associate { it.name().rawName() to it.itemStack }
        val action = TrackerUpdateAction.perBone { TrackerUpdateAction.itemStack(handle.item(it)) }
        target.update(action, BonePredicate.from { true })
    }

    public override fun setPartVisible(
        tracker: ModelTracker,
        bone: String,
        visible: Boolean,
    ) {
        // The item is swapped for air: BetterModel resets the invisibility of its displays to that of the entity.
        val action =
            TrackerUpdateAction.perBone { part ->
                val item = (tracker as Handle).item(part)
                TrackerUpdateAction.itemStack(if (visible) item else item.asAir())
            }
        find(tracker as Handle)?.update(action, withChildren(bone))
    }

    public override fun boneWorldTransform(
        tracker: ModelTracker,
        bone: String,
    ): ModelTransform? {
        val handle = tracker as Handle
        val found = find(handle)?.bone(named(bone)) ?: return null
        val bonePlace = place(found)
        val position = bonePlace.position
        val rotation = bonePlace.rotation
        val origin = handle.entity.location
        return ModelTransform(
            offset = Vec3(origin.x + position.x, origin.y + position.y, origin.z + position.z),
            rotation = Vec3(rotation.x.toDouble(), rotation.y.toDouble(), rotation.z.toDouble()),
        )
    }

    public override fun attach(
        tracker: ModelTracker,
        boneTag: String,
        model: NamespacedId,
        fit: ModelTransform,
    ) {
        val target = find(tracker as Handle) ?: return
        // BetterModel replaces one bone item. Bake rotation into the accessory model.
        val part =
            BetterModel
                .modelOrNull(model.fileName)
                ?.flatten()
                ?.map { it.itemStack }
                ?.filter { !it.isAir }
                ?.findFirst()
                ?.orElse(null)
        if (part == null) {
            warn("cannot attach $model: BetterModel has no model ${model.fileName} with cubes")
            return
        }
        val shift = Vector3f(fit.offset.x.toFloat(), fit.offset.y.toFloat(), fit.offset.z.toFloat())
        val item =
            TransformedItemStack.of(
                part.position(),
                Vector3f(part.offset()).add(shift),
                Vector3f(part.scale()).mul(fit.scale.toFloat()),
                part.itemStack(),
            )
        // BetterModel creates a display only for a bone with textured cubes.
        if (target.tryUpdate(TrackerUpdateAction.itemStack(item), exactly(boneTag))) {
            target.forceUpdate(true)
        } else {
            warn("cannot attach $model: the model ${target.name()} has no bone $boneTag with cubes")
        }
    }

    public override fun detach(
        tracker: ModelTracker,
        boneTag: String,
    ) {
        val action = TrackerUpdateAction.perBone { TrackerUpdateAction.itemStack((tracker as Handle).item(it)) }
        find(tracker as Handle)?.update(action, exactly(boneTag))
    }

    public override fun listBones(model: NamespacedId): Set<String> =
        BetterModel
            .modelOrNull(model.fileName)
            ?.flatten()
            ?.map { it.name().rawName() }
            ?.toList()
            ?.toSet()
            .orEmpty()

    public override fun listAnimations(model: NamespacedId): Map<String, Long> =
        BetterModel
            .modelOrNull(model.fileName)
            ?.animations()
            ?.mapValues { (it.value.length() * TICKS_PER_SECOND).roundToLong() }
            .orEmpty()
}

private val NamespacedId.fileName: String get() = path.substringAfterLast('/')

// Appearance hides the whole subtree of an unequipped part or scar.
private fun RendererGroup.drawable(): Boolean {
    val name = name().rawName()
    if (name.startsWith("part#") || name.startsWith("scar#")) return false
    return (parent.visibility() && !itemStack.isAir) || children.values.any { it.drawable() }
}

private fun find(handle: Handle): EntityTracker? = find(handle.entity, handle.model)

private fun find(
    entity: Entity,
    model: String,
): EntityTracker? = BetterModel.registry(BukkitAdapter.adapt(entity)).orElse(null)?.tracker(model)

private fun named(bone: String): Predicate<RenderedBone> =
    Predicate { it.name().rawName().equals(bone, ignoreCase = true) }

private fun exactly(bone: String): BonePredicate = BonePredicate.from(named(bone))

private fun withChildren(bone: String): BonePredicate = BonePredicate.of(BonePredicate.State.TRUE, named(bone))

/** Invalidate at reload start and publish only successful results. Both events can arrive off the server thread. */
public fun onBetterModelReload(
    plugin: Plugin,
    task: (Boolean) -> Unit,
) {
    val bus = BetterModelBukkit.platform().eventBus()
    bus.subscribe(plugin, PluginStartReloadEvent::class.java) { task(false) }
    bus.subscribe(plugin, PluginEndReloadEvent::class.java) {
        task(it.result() is BetterModelPlatform.ReloadResult.Success)
    }
}

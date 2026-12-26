package dev.roxandi.manimals.api

import org.bukkit.Location
import org.bukkit.event.Event
import org.bukkit.event.HandlerList
import java.util.UUID

/** Whether a population may retire an eligible, unowned animal. */
public enum class AnimalLifecycle { PERSISTENT, EPHEMERAL }

/** SAFE prevents both incoming damage and attacks. */
public enum class DamagePolicy { NORMAL, SAFE }

/** VISUAL_FORAGE permits the animation and approach but leaves resources untouched. */
public enum class ForagePolicy { FULL, VISUAL_FORAGE }

/** Selection of the simulation detail level, within the server budget. */
public enum class LodPolicy { DISTANCE, OWNER, CROWD }

/** A restriction can veto a concrete action, never grant a capability. */
public enum class ProfileAction { SPAWN, CHANGE, ENTER, FLIGHT, HARM, EDIT, VISIBILITY, RECALL }

/** Immutable compiled policy. Built-in capability names omit the manimals namespace. */
public class AnimalProfile(
    public val id: String,
    capabilities: Set<String> = emptySet(),
    public val lifecycle: AnimalLifecycle = AnimalLifecycle.PERSISTENT,
    public val damage: DamagePolicy = DamagePolicy.NORMAL,
    public val forage: ForagePolicy = ForagePolicy.FULL,
    public val lod: LodPolicy = LodPolicy.DISTANCE,
    public val pauseOffline: Boolean = false,
    public val allowRecall: Boolean = false,
    public val whistleTrust: Double? = null,
    commandTrust: Map<String, Double> = emptyMap(),
    public val startTrust: Double? = null,
    public val maxActivePerOwner: Int? = null,
    species: Set<NamespacedId> = emptySet(),
) {
    public val species: Set<NamespacedId> = java.util.Set.copyOf(species)
    public val capabilities: Set<String> = java.util.Set.copyOf(capabilities)
    public val commandTrust: Map<String, Double> = java.util.Map.copyOf(commandTrust)

    /** Optional lifecycle rules. An absent recovery period means terminal death. */
    public var dismissOnDeparture: Boolean = false
        private set
    public var recoveryTicks: Int? = null
        private set
    public var allowAdoption: Boolean = false
        private set

    /** Copy an existing profile with explicit companion rules, preserving the original constructor ABI. */
    public constructor(base: AnimalProfile, dismissOnDeparture: Boolean, recoveryTicks: Int?, allowAdoption: Boolean) :
        this(
            base.id,
            base.capabilities,
            base.lifecycle,
            base.damage,
            base.forage,
            base.lod,
            base.pauseOffline,
            base.allowRecall,
            base.whistleTrust,
            base.commandTrust,
            base.startTrust,
            base.maxActivePerOwner,
            base.species,
        ) {
        this.dismissOnDeparture = dismissOnDeparture
        this.recoveryTicks = recoveryTicks
        this.allowAdoption = allowAdoption
    }

    /** Legacy implementations and test doubles inherit the server's ordinary dispatch. */
    public fun allows(name: String): Boolean = this === LEGACY || name.removePrefix("manimals:") in capabilities

    /** Default for pre-profile implementations of Animal. */
    public companion object {
        public val LEGACY: AnimalProfile = AnimalProfile("legacy", allowRecall = true)
    }
}

/** Called synchronously on the owning thread. Do not retain or modify the location. */
public fun interface RegionRestriction {
    public fun allows(
        profile: AnimalProfile,
        action: ProfileAction,
        at: Location,
    ): Boolean
}

/** Profile operations on the animal or location thread. Only trusted callers should change profiles. */
public interface AnimalProfiles {
    /** Returns null for a missing profile or incompatible species. */
    public fun resolve(
        id: String,
        species: NamespacedId,
    ): AnimalProfile?

    /** Requires a live, current snapshot. Does not change ownership, identity or inventory. */
    public fun change(
        animal: Animal,
        id: String,
    ): Boolean

    /** Close the registration on plugin disable. */
    public fun restrict(restriction: RegionRestriction): AutoCloseable

    /** Tests all registered restrictions. */
    public fun permits(
        profile: AnimalProfile,
        action: ProfileAction,
        at: Location,
    ): Boolean
}

/** Observed once after an explicit transition has been checkpointed, never on restore or reload. */
public class AnimalProfileChanged(
    public val id: UUID,
    public val previous: AnimalProfile,
    public val current: AnimalProfile,
) : Event() {
    override fun getHandlers(): HandlerList = HANDLERS

    /** Bukkit event registration. */
    public companion object {
        private val HANDLERS = HandlerList()

        @JvmStatic public fun getHandlerList(): HandlerList = HANDLERS
    }
}

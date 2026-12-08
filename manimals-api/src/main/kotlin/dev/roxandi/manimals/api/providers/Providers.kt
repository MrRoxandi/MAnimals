package dev.roxandi.manimals.api.providers

/**
 * Gives items of another plugin or of the vanilla game. The `minecraft:` provider is always there; a bridge adds
 * one for its plugin, and a word of an absent plugin is switched off with a warning.
 */
public interface ItemProvider

/**
 * Gives the loot table of another plugin. The core always has its own drop, so a server without the loot plugin
 * still gets the drops of a species.
 */
public interface LootProvider

/**
 * Tells the season and the temperature of a world. The core always has an empty implementation that reports no
 * season; the bridge replaces it when its plugin is installed.
 */
public interface SeasonProvider

/**
 * Answers whether an action is allowed where the animal is: riding, flying, breeding, spawning, damage. The core
 * always allows everything; the bridge checks the flags of its region plugin.
 */
public interface ProtectionProvider

/**
 * Replaces `%…%` placeholders of another plugin in text and in expressions. The core always has an implementation
 * that leaves an unknown placeholder as it is.
 */
public interface PlaceholderProvider

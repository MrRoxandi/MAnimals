package dev.roxandi.manimals.api

import org.bukkit.persistence.PersistentDataContainer

/**
 * Stores the data a module keeps on an animal. Every codec has a section of its own, named by [id], with a [version]
 * of its own. A section that no codec reads, such as of a removed module, stays on the animal untouched.
 */
public interface ModuleDataCodec<T : Any> : RegistryEntry {
    /** The format [encode] writes; raise it when the format changes. Starts at 1. */
    public val version: Int

    /** Writes [value] into the empty container [into]. */
    public fun encode(
        value: T,
        into: PersistentDataContainer,
    )

    /**
     * Reads data written by the format [version], which is never newer than [ModuleDataCodec.version]. Reading an
     * older format must not lose anything. Throw [IllegalArgumentException] on broken data; the section is then kept
     * as it is.
     */
    public fun decode(
        version: Int,
        from: PersistentDataContainer,
    ): T
}

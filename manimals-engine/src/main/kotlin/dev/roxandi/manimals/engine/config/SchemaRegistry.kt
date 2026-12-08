package dev.roxandi.manimals.engine.config

/**
 * The sections of a file and the item providers, filled by the core, modules and bridges. A bridge registers its
 * words even when its plugin is absent, so that a config using them gets a clear warning. [hasPlugin] tells.
 */
class SchemaRegistry(
    private val hasPlugin: (String) -> Boolean,
) {
    private val sections = LinkedHashMap<String, Field>()

    // Provider of `provider:id` to the plugin that owns it.
    private val providers = LinkedHashMap<String, String?>(mapOf("minecraft" to null))

    /** The whole file as one section. */
    val root: SectionType get() = SectionType(sections.toMap())

    fun section(
        name: String,
        type: SchemaType,
        required: Boolean = false,
        plugin: String? = null,
    ) {
        require(name !in sections) { "section $name is registered twice" }
        sections[name] = Field(type, required, plugin)
    }

    fun provider(
        name: String,
        plugin: String? = null,
    ) {
        require(name !in providers) { "provider $name is registered twice" }
        providers[name] = plugin
    }

    internal fun missing(plugin: String?) = plugin != null && !hasPlugin(plugin)

    internal fun knows(provider: String) = provider in providers

    internal fun providerNames(): Set<String> = providers.keys

    internal fun pluginOf(provider: String): String? = providers[provider]
}

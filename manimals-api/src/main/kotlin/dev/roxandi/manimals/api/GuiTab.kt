package dev.roxandi.manimals.api

/**
 * One tab of the animal card (P2-08): a button of the GUI and the lines the button shows. A module registers its tabs
 * in [AnimalModule.onLoad] through [Registries.guiTabs]; the GUI adapter in use builds the card out of them and never
 * reaches into the module that owns a tab.
 */
public interface GuiTab : RegistryEntry {
    /** The slot of the button in the card, counting from 0. */
    public val slot: Int

    /** The permission a player needs to see the tab; null for everyone. */
    public val permission: String? get() = null

    /** The item of the button, such as `minecraft:book`. */
    public val icon: String

    /** The lang key of the button name. */
    public val title: String

    /** The lang keys of the lines of the tab, in the order they are shown. */
    public val lines: List<String>

    /**
     * The values of the placeholders of [lines] for [animal], as `weights` → the text. A line names the value that it
     * shows as `{weight}`; a value that is missing is shown as the placeholder itself. Called on the thread of the
     * animal, and the text is localized by the GUI adapter.
     */
    public fun values(animal: Animal): Map<String, String>
}

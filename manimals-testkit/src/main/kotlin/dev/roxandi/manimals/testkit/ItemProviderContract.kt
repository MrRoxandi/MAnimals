package dev.roxandi.manimals.testkit

import dev.roxandi.manimals.api.providers.ItemProvider

/**
 * What every [ItemProvider] promises: an item it knows comes back as a stack of the asked amount and names itself.
 * The vanilla provider and each bridge run this with an id of their own, so a bridge cannot be "almost" compatible.
 */
class ItemProviderContract(
    private val provider: ItemProvider,
    /** An item of [provider], written without the namespace. */
    private val id: String,
) {
    fun check() {
        val amount = 3
        val stack = provider.item(id, amount)
        checkNotNull(stack) { "${provider.namespace}:$id is missing" }
        check(stack.amount == amount) { "${provider.namespace}:$id: asked for $amount, got ${stack.amount}" }
        check(provider.idOf(stack) == id) {
            "${provider.namespace}:$id: the provider calls it ${provider.idOf(stack)}"
        }
        check(provider.item("no_such_item_of_${provider.namespace}", 1) == null) {
            "${provider.namespace}: an unknown id gave an item"
        }
    }
}

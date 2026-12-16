package dev.roxandi.manimals.bridge.marriagemaster

import dev.roxandi.manimals.api.AccessGroupProvider
import dev.roxandi.manimals.api.NamespacedId
import org.bukkit.plugin.Plugin
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/** Read the public MarriageMaster API from the installed plugin, without retaining its player data. */
public class MarriageMasterBridge internal constructor(
    private val api: Any,
    private val enabled: () -> Boolean,
    private val warn: (String) -> Unit,
) : AccessGroupProvider {
    public constructor(plugin: Plugin) : this(plugin, { plugin.isEnabled }, plugin.logger::warning)

    override val id: NamespacedId = NamespacedId.of("bridge/marriagemaster")
    private val warned = AtomicBoolean()
    private val player by lazy { api.javaClass.getMethod("getPlayerData", UUID::class.java) }
    private val partners by lazy { player.returnType.getMethod("getPartners") }
    private val uuid by lazy { player.returnType.getMethod("getUUID") }

    override fun members(owner: UUID): Set<UUID> {
        if (!enabled()) return emptySet()
        return runCatching {
            val data = player.invoke(api, owner)
            val family = partners.invoke(data) as Collection<*>
            family.mapTo(hashSetOf()) { uuid.invoke(it) as UUID }
        }.getOrElse {
            if (warned.compareAndSet(false, true)) {
                warn("MarriageMaster family lookup failed: ${it.cause ?: it}")
            }
            emptySet()
        }
    }
}

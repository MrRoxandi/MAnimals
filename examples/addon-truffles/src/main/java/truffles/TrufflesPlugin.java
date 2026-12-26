package truffles;

import dev.roxandi.manimals.api.AnimalAddon;
import dev.roxandi.manimals.api.ModuleRegistration;
import dev.roxandi.manimals.api.Riding;
import org.bukkit.Material;
import org.bukkit.plugin.java.JavaPlugin;

public final class TrufflesPlugin extends JavaPlugin implements AnimalAddon {
    @Override
    public void registerModules(ModuleRegistration registration) {
        Riding riding = registration.getApi().riding();
        if (riding == null) {
            getLogger().info("Skipping truffle hunting because riding is unavailable");
            return;
        }
        registration.register(new TrufflesModule(riding, this, (animal, body) ->
            body.getLocation().getBlock().getRelative(0, -1, 0).getType() == Material.PODZOL));
    }
}

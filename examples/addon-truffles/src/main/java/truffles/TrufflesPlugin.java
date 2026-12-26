package truffles;

import dev.roxandi.manimals.api.AnimalAddon;
import dev.roxandi.manimals.api.ModuleRegistration;
import org.bukkit.Material;
import org.bukkit.plugin.java.JavaPlugin;

public final class TrufflesPlugin extends JavaPlugin implements AnimalAddon {
    @Override
    public void registerModules(ModuleRegistration registration) {
        if (!registration.hasBuiltin("manimals:riding")) {
            getLogger().info("Skipping truffle hunting because riding is unavailable");
            return;
        }
        registration.register(new TrufflesModule(null, this, (animal, body) ->
            body.getLocation().getBlock().getRelative(0, -1, 0).getType() == Material.PODZOL));
    }
}

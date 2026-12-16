package dev.roxandi.manimals.api;

import org.bukkit.event.HandlerList;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class EventHandlersTest {
    @Test
    void paperCanRegisterEachEventOnItsOwnStaticHandlerList() {
        Set<HandlerList> lists = Set.of(
            AnimalMountEvent.getHandlerList(),
            AnimalDismountEvent.getHandlerList(),
            AnimalInputEvent.getHandlerList(),
            ControllerResolveEvent.getHandlerList(),
            AnimalTameEvent.getHandlerList(),
            AnimalBondChangeEvent.getHandlerList(),
            AnimalBreedEvent.getHandlerList(),
            AnimalBirthEvent.Pre.getHandlerList(),
            AnimalBirthEvent.getHandlerList(),
            AnimalDeathEvent.getHandlerList()
        );
        assertEquals(10, lists.size());
    }
}

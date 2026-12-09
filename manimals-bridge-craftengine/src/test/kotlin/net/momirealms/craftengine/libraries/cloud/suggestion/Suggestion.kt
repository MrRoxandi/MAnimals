package net.momirealms.craftengine.libraries.cloud.suggestion

/**
 * The published API jar of CraftEngine refers to its shaded Cloud `Suggestion` in `ItemManager` but does not ship
 * the class, so the interface cannot be loaded, mocked or reflected without it. This stub, which a test never calls,
 * lets the tests subclass the API.
 */
public interface Suggestion

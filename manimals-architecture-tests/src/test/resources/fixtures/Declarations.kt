// Fixture for RulesTest: parsed by Konsist, never compiled.
package fixtures

/** Documented. */
public class Documented

public class Undocumented

public interface UndocumentedInterface

public object Counter {
    private var count = 0
}

/** Documented. */
public object Cache {
    private val values = mutableMapOf<String, Int>()
}

/** Documented. */
public object Constants {
    public const val LIMIT: Int = 1
    public val names: List<String> = listOf("a")
}

internal class Hidden

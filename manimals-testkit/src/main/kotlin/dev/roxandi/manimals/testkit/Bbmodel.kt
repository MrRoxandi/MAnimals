package dev.roxandi.manimals.testkit

import java.util.UUID

/** A bone (Blockbench group) with one cube of its own. */
data class Bone(
    val name: String,
    val children: List<Bone> = emptyList(),
)

/** A synthetic model: bones with cubes and animations without keyframes. */
data class Bbmodel(
    val name: String,
    val bones: List<Bone>,
    val animations: List<String> = emptyList(),
)

/** What can be read back from a `.bbmodel`: bone names in outline order, animation names and their seconds. */
data class BbmodelContents(
    val bones: List<String>,
    val animations: List<String>,
    val lengths: Map<String, Double> = emptyMap(),
)

private val ORIGIN = listOf(0, 0, 0)
private val FACES = listOf("north", "east", "south", "west", "up", "down")

/** The text of the `.bbmodel` file. Equal models give equal text: UUIDs come from the names. */
fun Bbmodel.toJson(): String {
    val cubes = mutableListOf<Map<String, Any?>>()

    fun uuid(key: String) = UUID.nameUUIDFromBytes("$name/$key".toByteArray()).toString()

    fun group(bone: Bone): Map<String, Any?> {
        val cube = uuid("cube/${bone.name}")
        cubes +=
            mapOf(
                "name" to bone.name,
                "type" to "cube",
                "uuid" to cube,
                "from" to ORIGIN,
                "to" to listOf(2, 2, 2),
                "origin" to ORIGIN,
                "faces" to FACES.associateWith { mapOf("uv" to listOf(0, 0, 2, 2), "texture" to null) },
            )
        return mapOf(
            "name" to bone.name,
            "uuid" to uuid("bone/${bone.name}"),
            "origin" to ORIGIN,
            "children" to listOf(cube) + bone.children.map(::group),
        )
    }

    val outliner = bones.map(::group)
    val model =
        mapOf(
            "meta" to mapOf("format_version" to "4.10", "model_format" to "free", "box_uv" to false),
            "name" to name,
            "resolution" to mapOf("width" to 16, "height" to 16),
            "elements" to cubes,
            "outliner" to outliner,
            "textures" to emptyList<Any>(),
            "animations" to
                animations.map {
                    mapOf("uuid" to uuid("animation/$it"), "name" to it, "loop" to "loop", "length" to 1)
                },
        )
    return toJson(model) + "\n"
}

fun readBbmodel(json: String): BbmodelContents {
    val model = parseJson(json) as Map<*, *>

    // Children of a group are nested groups and the UUIDs of its cubes.
    fun bones(outliner: Any?): List<String> =
        (outliner as List<*>)
            .filterIsInstance<Map<*, *>>()
            .flatMap { listOf(it["name"] as String) + bones(it["children"]) }

    val animations = (model["animations"] as List<*>).map { it as Map<*, *> }
    val lengths = animations.associate { it["name"] as String to (it["length"] as String).toDouble() }
    return BbmodelContents(bones(model["outliner"]), lengths.keys.toList(), lengths)
}

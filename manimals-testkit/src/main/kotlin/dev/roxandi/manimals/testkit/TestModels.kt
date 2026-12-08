package dev.roxandi.manimals.testkit

private val QUADRUPED_ANIMATIONS = listOf("idle", "walk", "walk_scared", "lie_down")

private fun quadruped(
    name: String,
    headTags: List<String>,
    bodyTags: List<String>,
) = Bbmodel(
    name,
    listOf(Bone("body", listOf(Bone("head", headTags.map { Bone(it) })) + bodyTags.map { Bone(it) })),
    QUADRUPED_ANIMATIONS,
)

/** The models committed to `src/main/resources/models`. */
val testModels: List<Bbmodel> =
    listOf(
        quadruped(
            "test_quadruped",
            headTags = listOf("cos#head@large", "hit#head", "hide#mane"),
            bodyTags = listOf("part#saddle/leather", "part#saddle/war", "seat#rider"),
        ),
        // A skin of the quadruped that lacks `hit#head` and `part#saddle/war`.
        quadruped(
            "test_skin_mismatch",
            headTags = listOf("cos#head@large", "hide#mane"),
            bodyTags = listOf("part#saddle/leather", "seat#rider"),
        ),
        Bbmodel(
            "test_bird",
            listOf(Bone("body", listOf(Bone("head", listOf(Bone("cos#head@small"))), Bone("cos#back@small")))),
            listOf("idle", "walk", "fly", "lay_egg"),
        ),
        // TODO(Q-25): how a model holds its size variants is not defined; one bone per size until then.
        Bbmodel("test_cosmetic_bow", listOf(Bone("bow@small"), Bone("bow@medium"), Bone("bow@large"))),
    )

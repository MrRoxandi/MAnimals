package dev.roxandi.manimals.engine.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BoneTagParserTest {
    @Test
    fun `valid tags`() {
        mapOf(
            "cos#head@large" to ParsedBone.Tagged("cos", "head", BoneSize.LARGE),
            "cos#ear_l@small" to ParsedBone.Tagged("cos", "ear_l", BoneSize.SMALL),
            "cos#tail@medium" to ParsedBone.Tagged("cos", "tail", BoneSize.MEDIUM),
            "cos#back" to ParsedBone.Tagged("cos", "back"),
            "part#saddle/leather" to ParsedBone.Tagged("part", "saddle/leather"),
            "seat#passenger_1" to ParsedBone.Tagged("seat", "passenger_1"),
            "fx#mouth" to ParsedBone.Tagged("fx", "mouth"),
            "lead#neck" to ParsedBone.Tagged("lead", "neck"),
            "harness#back" to ParsedBone.Tagged("harness", "back"),
            "hit#head" to ParsedBone.Tagged("hit", "head"),
            "hide#mane_back" to ParsedBone.Tagged("hide", "mane_back"),
            "scar#flank" to ParsedBone.Tagged("scar", "flank"),
        ).forEach { (bone, expected) -> assertEquals(expected, BoneTagParser.parse(bone), bone) }
    }

    @Test
    fun `a bone without a tag is plain`() {
        listOf("body", "leg_front_left", "eye@large", "").forEach {
            assertEquals(ParsedBone.Plain, BoneTagParser.parse(it), it)
        }
    }

    @Test
    fun `broken tags are invalid`() {
        listOf(
            "tail#long",
            "COS#head",
            "#head",
            "cos#",
            "cos#@large",
            "cos#a#b",
            "cos#head@huge",
            "cos#head@",
            "cos#head@Large",
            "part#saddle",
            "part#/leather",
            "part#saddle/a/b",
        ).forEach { assertInstanceOf(ParsedBone.Invalid::class.java, BoneTagParser.parse(it), it) }
    }

    @Test
    fun `a model reports duplicates and broken names`() {
        val bones = BoneTagParser.parseAll(listOf("body", "body", "cos#head", "tail#long", "Body"))

        assertEquals(mapOf("cos#head" to ParsedBone.Tagged("cos", "head")), bones.tags)
        assertEquals(
            listOf("body: 2 bones have this name", "tail#long: unknown tag type 'tail'"),
            bones.problems,
        )
    }

    @Test
    fun `only a part is a part`() {
        assertTrue(BoneTagParser.isPart("part#saddle/war"))
        assertFalse(BoneTagParser.isPart("cos#head"))
        assertFalse(BoneTagParser.isPart("part#saddle"))
    }
}

package dev.roxandi.manimals.api

/** Clip times and fades are server ticks. A transition duration is independent of model availability. */
public data class Transition(
    public val clip: String? = null,
    public val duration: Int = 0,
    public val blendIn: Int = 0,
    public val blendOut: Int = 0,
    public val interrupt: Boolean = false,
    public val sync: Boolean = false,
)

/** A behavior event and optional effects fired when playback crosses [tick]. */
public data class ClipMarker(
    public val tick: Int,
    public val event: String,
    public val sound: String? = null,
    public val particle: String? = null,
)

/** An overlay on selected bones. A positive [interval] repeats a one-shot instead of looping. */
public data class AnimationLayer(
    public val clip: String,
    public val bones: Set<String>,
    public val enabledIn: Set<String>,
    public val priority: Int,
    public val interval: Int = 0,
)

/** Inherited role-to-clip bindings, transitions, overlays and timing for one species. */
public data class AnimationProfile(
    public val roles: Map<String, String>,
    public val transitions: Map<String, Transition> = emptyMap(),
    public val layers: Map<String, AnimationLayer> = emptyMap(),
    public val markers: Map<String, List<ClipMarker>> = emptyMap(),
    public val speeds: Map<String, Double> = emptyMap(),
    public val idleVariants: List<String> = emptyList(),
)

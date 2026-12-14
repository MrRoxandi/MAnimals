package dev.roxandi.manimals.engine.expr

import dev.roxandi.quill.expr.ExprContext

// The engine does not limit radii: the implementation of the words has to.

/** The data of one animal for one evaluation; it is the context of Quill expressions. */
interface ConditionContext : ExprContext

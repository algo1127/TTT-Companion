package com.ttt.companion.model

data class ExpressionEvent(
    val name: String,
    val intensity: Float = 1.0f,
    val duration: Float = 2.0f,
    val id: Long = System.currentTimeMillis()
)

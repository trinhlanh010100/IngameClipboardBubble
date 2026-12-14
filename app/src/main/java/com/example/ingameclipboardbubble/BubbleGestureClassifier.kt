package com.example.ingameclipboardbubble

/** Separates a stationary long press from the bubble's hold-and-drag gesture. */
internal object BubbleGestureClassifier {
    fun shouldOpenManager(heldDurationMs: Long, moved: Boolean, longPressTimeoutMs: Int): Boolean =
        !moved && heldDurationMs >= longPressTimeoutMs
}

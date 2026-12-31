package yos.music.player.ui.widgets.basic

import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.material.ripple.RippleAlpha
import androidx.compose.material.ripple.createRippleModifierNode
import androidx.compose.material3.LocalContentColor
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorProducer
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DelegatingNode
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

internal object UnboundedRippleIndication : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode =
        UnboundedRippleNode(interactionSource)

    override fun hashCode(): Int = -1
    override fun equals(other: Any?): Boolean = other === this
}

private class UnboundedRippleNode(
    interactionSource: InteractionSource
) : DelegatingNode(), CompositionLocalConsumerModifierNode {
    private val defaultRippleAlpha = RippleAlpha(
        pressedAlpha = 0.12f,
        focusedAlpha = 0.12f,
        draggedAlpha = 0.16f,
        hoveredAlpha = 0.08f
    )

    init {
        delegate(
            createRippleModifierNode(
                interactionSource = interactionSource,
                bounded = false,
                radius = 24.dp,
                color = ColorProducer {
                    currentValueOf(LocalContentColor).takeIf { it != Color.Unspecified } ?: Color.White
                },
                rippleAlpha = { defaultRippleAlpha }
            )
        )
    }
}

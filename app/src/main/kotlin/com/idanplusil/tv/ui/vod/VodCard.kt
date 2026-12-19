package com.idanplusil.tv.ui.vod

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil3.compose.SubcomposeAsyncImage
import com.idanplusil.tv.ui.common.touchClickable
import com.idanplusil.tv.ui.theme.BrandColors

/**
 * A catalogue card: 16:9 art, a title of up to two lines, an optional
 * subtitle, and an optional resume bar along the bottom of the art.
 *
 * The same four focus signals as the channel card, so the two tabs feel like
 * one app. Catalogue art comes in every shape - 16:9 stills, 4:3 thumbnails,
 * square character cut-outs on transparency - so it is fitted, not cropped, on
 * the card's own dark plate: a crop would behead the cut-outs.
 */
@Composable
fun VodCard(
    title: String,
    image: Any?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    progress: Float? = null,
    imageScale: ContentScale = ContentScale.Fit,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val shape = RoundedCornerShape(12.dp)

    Surface(
        onClick = onClick,
        interactionSource = interaction,
        shape = ClickableSurfaceDefaults.shape(shape = shape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.06f),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = BrandColors.CardSurface,
            focusedContainerColor = BrandColors.CardSurfaceFocused,
            pressedContainerColor = BrandColors.CardSurfaceFocused,
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            focusedContentColor = Color.White,
            pressedContentColor = Color.White,
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(1.dp, MaterialTheme.colorScheme.borderVariant), shape = shape),
            focusedBorder = Border(BorderStroke(3.dp, BrandColors.FocusRing), shape = shape),
        ),
        modifier = modifier.touchClickable(onClick, interaction),
    ) {
        Column(Modifier.fillMaxWidth()) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .background(BrandColors.MonogramBottom.copy(alpha = 0.35f)),
                contentAlignment = Alignment.Center,
            ) {
                if (image == null) {
                    Initials(title)
                } else {
                    SubcomposeAsyncImage(
                        model = image,
                        contentDescription = null,
                        contentScale = imageScale,
                        error = { Initials(title) },
                        loading = { Initials(title) },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                if (progress != null && progress > 0f) {
                    Box(
                        Modifier
                            .align(Alignment.BottomStart)
                            .fillMaxWidth()
                            .height(4.dp)
                            .background(Color.Black.copy(alpha = 0.5f))
                    ) {
                        Box(
                            Modifier
                                .fillMaxWidth(progress)
                                .height(4.dp)
                                .background(BrandColors.Orange)
                        )
                    }
                }
            }
            Column(Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 12.dp)) {
                Text(
                    text = title,
                    modifier = Modifier.fillMaxWidth(),
                    style = MaterialTheme.typography.labelMedium.catalogueText(),
                    fontWeight = if (focused) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 2,
                    minLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle != null) {
                    Text(
                        text = subtitle,
                        modifier = Modifier.fillMaxWidth(),
                        style = MaterialTheme.typography.labelSmall.catalogueText(followTitle = title),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** Fallback art: the first two letters on the brand gradient. Never blank. */
@Composable
private fun Initials(title: String) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Brush.linearGradient(listOf(BrandColors.MonogramTop, BrandColors.MonogramBottom))),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = title.filter { it.isLetterOrDigit() }.take(2),
            fontSize = 26.sp,
            fontWeight = FontWeight.SemiBold,
            color = Color(0xFFFFDCC2),
            textAlign = TextAlign.Center,
        )
    }
}

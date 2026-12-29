package cn.beacon

import android.content.Context
import android.graphics.Color as AndroidColor
import android.graphics.Typeface
import android.text.Spannable
import android.text.TextPaint
import android.text.style.ClickableSpan
import android.text.style.URLSpan
import android.util.TypedValue
import android.view.View
import android.widget.TextView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import io.noties.markwon.AbstractMarkwonPlugin
import io.noties.markwon.Markwon
import io.noties.markwon.core.MarkwonTheme
import io.noties.markwon.ext.tables.TableAwareMovementMethod
import io.noties.markwon.ext.tables.TablePlugin
import io.noties.markwon.ext.tables.TableTheme
import ui.feice.mochi.theme.MochiColorScheme
import ui.feice.mochi.theme.MochiTheme

//Markdown 渲染改用 Markwon（noties/Markwon），表格、嵌套列表、代码块和链接按 GFM 渲染
private fun buildMarkwon(context: Context, colors: MochiColorScheme): Markwon {
    val density = context.resources.displayMetrics.density
    val theme = object : AbstractMarkwonPlugin() {
        override fun configureTheme(builder: MarkwonTheme.Builder) {
            builder
                .linkColor(colors.primary.toArgb())
                .isLinkUnderlined(true)
                .blockQuoteColor(colors.primary.copy(alpha = .55f).toArgb())
                .blockQuoteWidth((3 * density).toInt().coerceAtLeast(1))
                .listItemColor(colors.primary.toArgb())
                .codeTextColor(colors.onSurface.toArgb())
                .codeBlockTextColor(colors.onSurface.toArgb())
                .codeBackgroundColor(colors.surfaceContainer.toArgb())
                .codeBlockBackgroundColor(colors.surfaceContainer.toArgb())
                .codeBlockMargin((6 * density).toInt())
                .codeTypeface(Typeface.MONOSPACE)
                .codeBlockTypeface(Typeface.MONOSPACE)
                .headingBreakHeight(0)
                .headingTypeface(Typeface.DEFAULT_BOLD)
                .headingTextSizeMultipliers(floatArrayOf(1.5f, 1.35f, 1.22f, 1.12f, 1.05f, 1f))
                .thematicBreakColor(colors.outlineVariant.toArgb())
                .thematicBreakHeight((1 * density).toInt().coerceAtLeast(1))
        }
    }
    val tableTheme = TableTheme.buildWithDefaults(context)
        .tableCellPadding((6 * density).toInt())
        .tableBorderColor(colors.outlineVariant.copy(alpha = .75f).toArgb())
        .tableBorderWidth((1 * density).toInt().coerceAtLeast(1))
        .tableHeaderRowBackgroundColor(colors.surfaceContainer.toArgb())
        .tableOddRowBackgroundColor(AndroidColor.TRANSPARENT)
        .tableEvenRowBackgroundColor(AndroidColor.TRANSPARENT)
        .build()
    return Markwon.builder(context)
        .usePlugin(theme)
        .usePlugin(TablePlugin.create(tableTheme))
        .build()
}

@Composable
fun MarkdownText(text: String, onLink: (String) -> Unit, modifier: Modifier = Modifier) {
    val colors = MochiTheme.colorScheme
    val styles = MochiTheme.textStyles
    val context = LocalContext.current
    val markwon = remember(context, colors) { buildMarkwon(context, colors) }
    val currentOnLink by rememberUpdatedState(onLink)
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            TextView(ctx).apply {
                setBackgroundColor(AndroidColor.TRANSPARENT)
                includeFontPadding = false
                movementMethod = TableAwareMovementMethod.create()
            }
        },
        update = { view ->
            val body = styles.body
            val metrics = view.resources.displayMetrics
            val fontSize = body.fontSize.value
            val lineHeight = body.lineHeight.value.takeIf { it.isFinite() } ?: (fontSize * 1.4f)
            val extraSp = (lineHeight - fontSize * 1.16f).coerceAtLeast(0f)
            view.setTextSize(TypedValue.COMPLEX_UNIT_SP, fontSize)
            view.setTextColor(colors.onSurface.toArgb())
            view.setLineSpacing(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, extraSp, metrics), 1f)
            markwon.setMarkdown(view, text)
            (view.text as? Spannable)?.let { spanned ->
                spanned.getSpans(0, spanned.length, URLSpan::class.java).forEach { span ->
                    val start = spanned.getSpanStart(span)
                    val end = spanned.getSpanEnd(span)
                    val flags = spanned.getSpanFlags(span)
                    spanned.removeSpan(span)
                    if (start >= 0 && end > start) {
                        spanned.setSpan(BeaconLinkSpan(span.url, colors.primary.toArgb(), currentOnLink), start, end, flags)
                    }
                }
            }
            view.movementMethod = TableAwareMovementMethod.create()
        },
    )
}

private class BeaconLinkSpan(
    private val url: String,
    private val color: Int,
    private val onLink: (String) -> Unit,
) : ClickableSpan() {
    override fun onClick(widget: View) {
        onLink(url)
    }

    override fun updateDrawState(ds: TextPaint) {
        ds.color = color
        ds.isUnderlineText = true
        ds.bgColor = AndroidColor.TRANSPARENT
    }
}

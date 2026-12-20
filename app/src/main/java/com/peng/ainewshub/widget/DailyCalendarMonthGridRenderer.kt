package com.peng.ainewshub.widget

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import androidx.core.content.ContextCompat
import com.peng.ainewshub.R

/**
 * 4×4 单向历迷你当月月历 Canvas 渲染器。
 *
 * 采用单张透明底 ARGB_8888 Bitmap 供 `<ImageView>` 承载，替代 49 个 RemoteViews 网格子控件：
 *  - 零 Binder IPC 膨胀（密度封顶 2.5f，单张 ≤ 250KB）；
 *  - 周末红字与今日红圆点抗锯齿对齐，明暗自动跟随系统 `values` / `values-night` 色槽。
 */
internal object DailyCalendarMonthGridRenderer {

    private const val WIDTH_DP = 300f
    private const val HEADER_HEIGHT_DP = 18f
    private const val ROW_HEIGHT_DP = 21f
    private const val MAX_RENDER_DENSITY = 2.5f

    fun renderForNightMode(localizedContext: Context, grid: MonthGridData, nightMode: Boolean): Bitmap {
        val baseConfig = Configuration(localizedContext.resources.configuration)
        val nightFlag = if (nightMode) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
        baseConfig.uiMode = (baseConfig.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or nightFlag
        val themedContext = localizedContext.createConfigurationContext(baseConfig)
        return render(themedContext, grid)
    }

    fun render(localizedContext: Context, grid: MonthGridData): Bitmap {
        val density = localizedContext.resources.displayMetrics.density
            .coerceIn(1f, MAX_RENDER_DENSITY)
        val rows = grid.weeks.size.coerceAtLeast(4)
        val widthPx = (WIDTH_DP * density).toInt().coerceAtLeast(1)
        val heightPx = ((HEADER_HEIGHT_DP + rows * ROW_HEIGHT_DP) * density).toInt().coerceAtLeast(1)

        val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        val primaryColor = ContextCompat.getColor(localizedContext, R.color.widget_primary)
        val onPrimaryColor = ContextCompat.getColor(localizedContext, R.color.widget_on_primary)
        val mutedColor = ContextCompat.getColor(localizedContext, R.color.widget_ink_muted)
        val bodyColor = ContextCompat.getColor(localizedContext, R.color.widget_ink_variant)
        val weekendHeaderColor = withAlpha(primaryColor, 204)
        val weekendDayColor = withAlpha(primaryColor, 218)

        val headers = localizedContext.resources.getStringArray(R.array.widget_weekdays_mini)
        val colWidth = widthPx / 7f

        val headerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            textSize = 9.5f * density
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val dayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            textSize = 11f * density
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
        val todayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            textSize = 11f * density
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            color = onPrimaryColor
        }
        val circlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = primaryColor
        }

        // 1. 星期表头行（一..日 / M..S）
        val headerCenterY = (HEADER_HEIGHT_DP * density) / 2f
        val headerBaseline = baselineForCenter(headerPaint, headerCenterY)
        for (col in 0 until 7) {
            headerPaint.color = if (col >= 5) weekendHeaderColor else mutedColor
            val label = headers.getOrElse(col) { "" }
            canvas.drawText(label, colWidth * (col + 0.5f), headerBaseline, headerPaint)
        }

        // 2. 日期行
        val rowHeightPx = ROW_HEIGHT_DP * density
        val circleRadius = 8.8f * density
        for (rowIdx in 0 until rows) {
            val week = grid.weeks[rowIdx]
            val centerY = HEADER_HEIGHT_DP * density + rowHeightPx * (rowIdx + 0.5f)
            for (col in 0 until 7) {
                val day = week.getOrNull(col) ?: continue
                val centerX = colWidth * (col + 0.5f)
                if (day == grid.todayDay) {
                    canvas.drawCircle(centerX, centerY, circleRadius, circlePaint)
                    canvas.drawText(
                        day.toString(),
                        centerX,
                        baselineForCenter(todayPaint, centerY),
                        todayPaint
                    )
                } else {
                    dayPaint.color = if (col >= 5) weekendDayColor else bodyColor
                    canvas.drawText(
                        day.toString(),
                        centerX,
                        baselineForCenter(dayPaint, centerY),
                        dayPaint
                    )
                }
            }
        }
        return bitmap
    }

    private fun baselineForCenter(paint: Paint, centerY: Float): Float {
        val fm = paint.fontMetrics
        return centerY - (fm.ascent + fm.descent) / 2f
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color))
}

package com.host39.morpheus.wear.tile

import android.content.Context
import androidx.concurrent.futures.CallbackToFutureAdapter
import androidx.wear.protolayout.ActionBuilders.AndroidActivity
import androidx.wear.protolayout.ActionBuilders.AndroidBooleanExtra
import androidx.wear.protolayout.ActionBuilders.LaunchAction
import androidx.wear.protolayout.ColorBuilders.argb
import androidx.wear.protolayout.DimensionBuilders.dp
import androidx.wear.protolayout.DimensionBuilders.expand
import androidx.wear.protolayout.DimensionBuilders.sp
import androidx.wear.protolayout.LayoutElementBuilders.Box
import androidx.wear.protolayout.LayoutElementBuilders.Column
import androidx.wear.protolayout.LayoutElementBuilders.FONT_WEIGHT_BOLD
import androidx.wear.protolayout.LayoutElementBuilders.FONT_WEIGHT_NORMAL
import androidx.wear.protolayout.LayoutElementBuilders.FontStyle
import androidx.wear.protolayout.LayoutElementBuilders.Image
import androidx.wear.protolayout.LayoutElementBuilders.Layout
import androidx.wear.protolayout.LayoutElementBuilders.LayoutElement
import androidx.wear.protolayout.LayoutElementBuilders.Row
import androidx.wear.protolayout.LayoutElementBuilders.Spacer
import androidx.wear.protolayout.LayoutElementBuilders.Text
import androidx.wear.protolayout.ModifiersBuilders.Background
import androidx.wear.protolayout.ModifiersBuilders.Clickable
import androidx.wear.protolayout.ModifiersBuilders.Corner
import androidx.wear.protolayout.ModifiersBuilders.Modifiers
import androidx.wear.protolayout.ModifiersBuilders.Padding
import androidx.wear.protolayout.ResourceBuilders.AndroidImageResourceByResId
import androidx.wear.protolayout.ResourceBuilders.ImageResource
import androidx.wear.protolayout.ResourceBuilders.Resources
import androidx.wear.protolayout.TimelineBuilders.Timeline
import androidx.wear.tiles.RequestBuilders.ResourcesRequest
import androidx.wear.tiles.RequestBuilders.TileRequest
import androidx.wear.tiles.TileBuilders.Tile
import androidx.wear.tiles.TileService
import com.google.common.util.concurrent.ListenableFuture
import com.host39.morpheus.wear.MainActivity
import com.host39.morpheus.wear.R
import com.host39.morpheus.wear.WatchService
import com.host39.morpheus.wear.WatchState
import com.host39.morpheus.wear.ui.formatPlan
import com.host39.morpheus.wear.ui.takeIfSoon
import java.util.concurrent.TimeUnit.MINUTES

/** The next alarm and a button that starts the night, one swipe away from the watch face. */
class SleepTile : TileService() {
    override fun onTileRequest(request: TileRequest): ListenableFuture<Tile> = answer {
        val layout = Layout.Builder().setRoot(buildLayout(this, WatchService.state.value)).build()
        Tile.Builder()
            .setResourcesVersion(VERSION)
            // An alarm that has passed goes away even if nothing else happens.
            .setFreshnessIntervalMillis(MINUTES.toMillis(30))
            .setTileTimeline(Timeline.fromLayoutElement(checkNotNull(layout.root)))
            .build()
    }

    override fun onTileResourcesRequest(request: ResourcesRequest): ListenableFuture<Resources> =
        answer {
            val logo =
                AndroidImageResourceByResId.Builder().setResourceId(R.drawable.ic_logo).build()
            Resources.Builder()
                .setVersion(VERSION)
                .addIdToImageMapping(
                    LOGO,
                    ImageResource.Builder().setAndroidResourceByResId(logo).build(),
                )
                .build()
        }

    private fun <Result> answer(build: () -> Result): ListenableFuture<Result> =
        CallbackToFutureAdapter.getFuture { completer ->
            completer.set(build())
            "tile"
        }

    companion object {
        private const val VERSION = "1"
        private const val LOGO = "logo"

        fun refresh(context: Context) = getUpdater(context).requestUpdate(SleepTile::class.java)

        internal fun buildLayout(context: Context, state: WatchState): LayoutElement {
            val plan = state.alarm.plan?.takeIfSoon(System.currentTimeMillis())
            val column =
                Column.Builder()
                    .addContent(
                        Row.Builder()
                            .addContent(
                                Image.Builder()
                                    .setResourceId(LOGO)
                                    .setWidth(dp(16f))
                                    .setHeight(dp(16f))
                                    .build(),
                            )
                            .addContent(Spacer.Builder().setWidth(dp(6f)).build())
                            .addContent(text("Morpheus", 12f, DETAIL))
                            .build(),
                    )
                    .addContent(gap(6f))
                    .addContent(
                        text(if (plan == null) "No Alarm Tonight" else "Alarm", 12f, DETAIL),
                    )
            if (plan != null) {
                column
                    .addContent(gap(2f))
                    .addContent(text(formatPlan(context, plan), 22f, TEXT, true))
            }
            val isTracking = state.tracking != null
            column
                .addContent(gap(7f))
                .addContent(button(context, if (isTracking) "Open" else "Start Sleep", !isTracking))
                .addContent(gap(7f))
                .addContent(
                    if (state.connected) text("\u2022 Phone Connected", 12f, CONNECTED)
                    else text("Phone Not Connected", 12f, DETAIL),
                )
            return Box.Builder()
                .setWidth(expand())
                .setHeight(expand())
                .addContent(column.build())
                .build()
        }

        private fun gap(height: Float) = Spacer.Builder().setHeight(dp(height)).build()

        private fun text(text: String, size: Float, color: Int, bold: Boolean = false): Text =
            Text.Builder()
                .setText(text)
                .setFontStyle(
                    FontStyle.Builder()
                        .setSize(sp(size))
                        .setColor(argb(color))
                        .setWeight(if (bold) FONT_WEIGHT_BOLD else FONT_WEIGHT_NORMAL)
                        .build(),
                )
                .build()

        /** Opens the app, because Android gives the sensors only to what the wearer opened. */
        private fun button(context: Context, label: String, starts: Boolean): LayoutElement {
            val activity =
                AndroidActivity.Builder()
                    .setPackageName(context.packageName)
                    .setClassName(MainActivity::class.java.name)
                    .addKeyToExtraMapping(
                        MainActivity.START,
                        AndroidBooleanExtra.Builder().setValue(starts).build(),
                    )
                    .build()
            val modifiers =
                Modifiers.Builder()
                    .setClickable(
                        Clickable.Builder()
                            .setId("open")
                            .setOnClick(LaunchAction.Builder().setAndroidActivity(activity).build())
                            .build(),
                    )
                    .setBackground(
                        Background.Builder()
                            .setColor(argb(BUTTON))
                            .setCorner(Corner.Builder().setRadius(dp(20f)).build())
                            .build(),
                    )
                    .setPadding(
                        Padding.Builder().setStart(dp(20f)).setEnd(dp(20f)).build(),
                    )
                    .build()
            return Box.Builder()
                .setHeight(dp(40f))
                .setModifiers(modifiers)
                .addContent(text(label, 14f, ON_BUTTON, bold = true))
                .build()
        }

        private const val TEXT = 0xFFF1EFF7.toInt()
        private const val DETAIL = 0xFFA9AEC9.toInt()
        private const val BUTTON = 0xFFF29E8E.toInt()
        private const val ON_BUTTON = 0xFF1B1530.toInt()
        private const val CONNECTED = 0xFF8CC9A1.toInt()
    }
}

package com.example.fordfocusdpfscan.car

import android.graphics.Bitmap
import androidx.car.app.CarContext
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.GridItem
import androidx.car.app.model.GridTemplate
import androidx.car.app.model.ItemList
import androidx.car.app.model.Template

// ═══════════════════════════════════════════════════════════════════════════════
// ValuesScreen.kt — "Valori", pushed from the "Auto" screen (design v7).
//
// GridTemplate with 8 dials on two rows (filter on top, temperatures below), back
// arrow on the left and "Ricollega" top right. Same tick and refresh rules as
// DashboardScreen (see DashboardBaseScreen).
// ═══════════════════════════════════════════════════════════════════════════════

class ValuesScreen(carContext: CarContext) : DashboardBaseScreen(carContext) {

    /** Bitmap cache: a dial is redrawn only when its model changes. */
    private var tileBitmaps: Map<GridTileModel, Bitmap> = emptyMap()

    override fun key(s: DashSnapshot): String = DashboardModel.valuesKey(s.tiles, s.linkTone)

    @Suppress("DEPRECATION")   // title / header action / action strip: work on every Car API level
    override fun template(s: DashSnapshot): Template {
        val cache = HashMap<GridTileModel, Bitmap>()
        val list = ItemList.Builder()
        for (t in s.tiles) {
            val bmp = tileBitmaps[t] ?: when (t) {
                is GridTileModel.Ring      -> DashboardBitmaps.ring(t)
                is GridTileModel.RegenIcon -> DashboardBitmaps.regenIcon(t.tone)
            }
            cache[t] = bmp
            list.addItem(
                GridItem.Builder()
                    .setTitle(t.title)
                    .setImage(bitmapIcon(bmp), GridItem.IMAGE_TYPE_LARGE)
                    .build())
        }
        tileBitmaps = cache
        return GridTemplate.Builder()
            .setTitle(DashboardModel.TITLE_VALUES)
            .setHeaderAction(Action.BACK)
            .setActionStrip(ActionStrip.Builder().addAction(reconnectAction(s.linkTone)).build())
            .setSingleList(list.build())
            .build()
    }
}

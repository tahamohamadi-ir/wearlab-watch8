package com.wearlab.watch.daily

import android.content.ComponentName
import android.content.Context
import androidx.wear.tiles.TileService
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceUpdateRequester
import com.wearlab.watch.tile.DayTile
import com.wearlab.watch.tile.HeartComplication

object TileUpdate {
    fun request(c: Context) {
        runCatching { TileService.getUpdater(c).requestUpdate(DayTile::class.java) }
        for (k in listOf(HeartComplication::class.java, com.wearlab.watch.tile.StepsComplication::class.java)) runCatching { ComplicationDataSourceUpdateRequester.create(c, ComponentName(c, k)).requestUpdateAll() }
    }
}

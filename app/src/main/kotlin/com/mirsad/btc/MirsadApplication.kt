package com.mirsad.btc

import android.app.Application
import androidx.room.Room
import com.mirsad.btc.data.local.MirsadDatabase
import com.mirsad.btc.data.repository.MirsadRepository
import com.mirsad.btc.data.market.BinancePublicMarketDataSource
import com.mirsad.btc.data.market.BinanceE1MarketIntelligenceSource

class MirsadApplication : Application() {
    val database: MirsadDatabase by lazy {
        Room.databaseBuilder(
            applicationContext,
            MirsadDatabase::class.java,
            "mirsad_btc.db"
        ).addMigrations(MirsadDatabase.MIGRATION_1_2, MirsadDatabase.MIGRATION_2_3, MirsadDatabase.MIGRATION_3_4, MirsadDatabase.MIGRATION_4_5, MirsadDatabase.MIGRATION_5_6).build()
    }

    val repository: MirsadRepository by lazy {
        MirsadRepository(database.mirsadDao())
    }

    val marketDataSource by lazy { BinancePublicMarketDataSource() }
    val e1MarketIntelligenceSource by lazy { BinanceE1MarketIntelligenceSource() }

    override fun onCreate() {
        super.onCreate()
        // Build the local database/repository boundary without forcing disk I/O on the UI thread.
        repository
    }
}

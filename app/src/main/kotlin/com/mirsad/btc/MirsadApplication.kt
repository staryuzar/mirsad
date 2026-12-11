package com.mirsad.btc

import android.app.Application
import androidx.room.Room
import com.mirsad.btc.data.local.MirsadDatabase
import com.mirsad.btc.data.repository.MirsadRepository

class MirsadApplication : Application() {
    val database: MirsadDatabase by lazy {
        Room.databaseBuilder(
            applicationContext,
            MirsadDatabase::class.java,
            "mirsad_btc.db"
        ).addMigrations(MirsadDatabase.MIGRATION_1_2).build()
    }

    val repository: MirsadRepository by lazy {
        MirsadRepository(database.mirsadDao())
    }

    override fun onCreate() {
        super.onCreate()
        // Build the local database/repository boundary without forcing disk I/O on the UI thread.
        repository
    }
}

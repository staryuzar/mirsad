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
        ).build()
    }

    val repository: MirsadRepository by lazy {
        MirsadRepository(database.mirsadDao())
    }

    override fun onCreate() {
        super.onCreate()
        // Create/open the on-device database when the application process starts.
        database.openHelper.writableDatabase
    }
}

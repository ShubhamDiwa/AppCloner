package com.diws.appcloner.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import com.diws.appcloner.data.model.CloneRecord

@Database(
    entities = [CloneRecord::class],
    version = 1,
    exportSchema = false
)
abstract class AppClonerDatabase : RoomDatabase() {

    abstract fun cloneRecordDao(): CloneRecordDao

    companion object {
        @Volatile
        private var INSTANCE: AppClonerDatabase? = null

        fun getInstance(context: Context): AppClonerDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppClonerDatabase::class.java,
                    "app_cloner.db"
                ).build().also { INSTANCE = it }
            }
    }
}

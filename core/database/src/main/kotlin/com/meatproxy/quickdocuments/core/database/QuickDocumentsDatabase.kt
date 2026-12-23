package com.meatproxy.quickdocuments.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        DocumentEntity::class,
        TagEntity::class,
        DocumentTagCrossRef::class
    ],
    version = 1,
    exportSchema = false
)
abstract class QuickDocumentsDatabase : RoomDatabase() {
    abstract fun documentDao(): DocumentDao

    companion object {
        fun create(context: Context): QuickDocumentsDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                QuickDocumentsDatabase::class.java,
                "quickdocuments.db"
            ).fallbackToDestructiveMigration().build()
    }
}

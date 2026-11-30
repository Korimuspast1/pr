package com.scanner.app.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters

class Converters {
    @TypeConverter
    fun toStatus(value: String): ScanStatus = ScanStatus.valueOf(value)

    @TypeConverter
    fun fromStatus(value: ScanStatus): String = value.name
}

@Database(
    entities = [ScanEntity::class, ArtifactEntity::class],
    version = 1,
    exportSchema = true,
)
@TypeConverters(Converters::class)
abstract class ScannerDatabase : RoomDatabase() {
    abstract fun scanDao(): ScanDao
    abstract fun artifactDao(): ArtifactDao

    companion object {
        @Volatile
        private var instance: ScannerDatabase? = null

        fun get(context: Context): ScannerDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    ScannerDatabase::class.java,
                    "scanner.db",
                )
                    .fallbackToDestructiveMigration()
                    .build()
                    .also { instance = it }
            }
    }
}

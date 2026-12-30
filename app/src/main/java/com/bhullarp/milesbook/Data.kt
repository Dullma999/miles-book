package com.bhullarp.milesbook

import android.content.Context
import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * A saved trip = extracted details only.
 * Preplan photos are temporary: they are deleted after extraction/save
 * (or on cancel) and are never stored with the trip.
 */
@Entity(tableName = "trips")
data class Trip(
    @PrimaryKey val id: String,
    val createdAt: Long,
    val manifest: String, val loadAtCompany: String, val loadAtCity: String, val loadAtProv: String,
    val delToCompany: String, val delToCity: String, val delToProv: String,
    val pickupDate: String, val pickupTime: String, val deliveryDate: String, val deliveryTime: String,
    val extraStops: String, val commodity: String,
    val loadedMiles: Int, val emptyMiles: Int, val bobtailMiles: Int,
    val trailerNumber: String, val specialInstructions: String,
    val rawText: String
) {
    val totalMiles get() = loadedMiles + emptyMiles + bobtailMiles
    val route get() = listOf(loadAtCity, delToCity).filter { it.isNotBlank() }.joinToString(" → ")
        .ifBlank { listOf(loadAtCompany, delToCompany).filter { it.isNotBlank() }.joinToString(" → ") }
}

@Dao
interface TripDao {
    @Query("SELECT * FROM trips ORDER BY createdAt DESC")
    fun all(): kotlinx.coroutines.flow.Flow<List<Trip>>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insert(t: Trip)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertAll(trips: List<Trip>)
    @Query("DELETE FROM trips WHERE id = :id") suspend fun delete(id: String)
}

/** v1 -> v2: drop photoPaths + cloudSynced (photos deleted, no Firebase), keep every trip. */
val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE trips_new (
                id TEXT NOT NULL PRIMARY KEY, createdAt INTEGER NOT NULL,
                manifest TEXT NOT NULL, loadAtCompany TEXT NOT NULL, loadAtCity TEXT NOT NULL, loadAtProv TEXT NOT NULL,
                delToCompany TEXT NOT NULL, delToCity TEXT NOT NULL, delToProv TEXT NOT NULL,
                pickupDate TEXT NOT NULL, pickupTime TEXT NOT NULL, deliveryDate TEXT NOT NULL, deliveryTime TEXT NOT NULL,
                extraStops TEXT NOT NULL, commodity TEXT NOT NULL,
                loadedMiles INTEGER NOT NULL, emptyMiles INTEGER NOT NULL, bobtailMiles INTEGER NOT NULL,
                trailerNumber TEXT NOT NULL, specialInstructions TEXT NOT NULL, rawText TEXT NOT NULL)"""
        )
        db.execSQL(
            """INSERT INTO trips_new SELECT id, createdAt, manifest, loadAtCompany, loadAtCity, loadAtProv,
                delToCompany, delToCity, delToProv, pickupDate, pickupTime, deliveryDate, deliveryTime,
                extraStops, commodity, loadedMiles, emptyMiles, bobtailMiles,
                trailerNumber, specialInstructions, rawText FROM trips"""
        )
        db.execSQL("DROP TABLE trips")
        db.execSQL("ALTER TABLE trips_new RENAME TO trips")
    }
}

@Database(entities = [Trip::class], version = 2, exportSchema = false)
abstract class AppDb : RoomDatabase() {
    abstract fun trips(): TripDao
    companion object {
        @Volatile private var inst: AppDb? = null
        fun get(ctx: Context): AppDb = inst ?: synchronized(this) {
            inst ?: Room.databaseBuilder(ctx.applicationContext, AppDb::class.java, "milesbook.db")
                .addMigrations(MIGRATION_1_2)
                .fallbackToDestructiveMigration().build().also { inst = it }
        }
    }
}

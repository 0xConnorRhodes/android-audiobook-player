package voice.core.data.repo.internals.migrations

import androidx.sqlite.db.SupportSQLiteDatabase
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.binding
import androidx.room.migration.Migration

/**
 * Relabel stored gains for the true-millibel Decibel.milliBel
 * (core/playback/misc/Decibel.kt): old values were 10x shallower than their
 * dB label, so divide by 10 (clamped to the slider range) to keep every
 * book's loudness exactly as it is while the numbers now read true dB.
 */
@ContributesIntoSet(
  scope = AppScope::class,
  binding = binding<Migration>(),
)
public class Migration61 : IncrementalMigration(60) {

  override fun migrate(db: SupportSQLiteDatabase) {
    db.execSQL("UPDATE content2 SET gain = MAX(-25.0, MIN(25.0, gain / 10.0))")
  }
}

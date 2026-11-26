package com.diws.appcloner.data.model

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Persisted record of a successful cloning operation.
 *
 * Stored in a local Room database so the user can see their clone history
 * even if they restart the app. This is the Phase 1 schema — additional
 * columns (signing key alias, apk path, etc.) will be added in later phases.
 */
@Entity(tableName = "clone_records")
data class CloneRecord(
    @PrimaryKey(autoGenerate = true)
    val id: Int = 0,

    /** Original application package name, e.g. "com.naukri.android" */
    val originalPackage: String,

    /** Human-readable name of the original app */
    val originalAppName: String,

    /** New package name assigned to the clone, e.g. "com.diws.clone.naukri" */
    val clonedPackage: String,

    /** Epoch millis when the cloning was performed */
    val clonedAt: Long = System.currentTimeMillis(),

    /**
     * Current state of this clone operation.
     * Uses a String so we can extend it without a migration.
     */
    val status: String = CloneStatus.PENDING.name
)

enum class CloneStatus {
    PENDING,
    EXTRACTING,
    MODIFYING,
    SIGNING,
    INSTALLING,
    INSTALLED,
    FAILED
}

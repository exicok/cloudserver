package com.example.cloudserver.data.local

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.cloudserver.domain.model.ProtocolType
import com.example.cloudserver.domain.model.ServerConfig
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "server_configs")
data class ServerConfigEntity(
    @PrimaryKey val protocol: String,
    val enabled: Boolean,
    val port: Int,
    val displayName: String,
    val rootUri: String,
    val useRootAccess: Boolean,
    val username: String,
    val password: String,
    val readOnly: Boolean,
    val allowAnonymous: Boolean,
    val startOnBoot: Boolean,
    val tlsEnabled: Boolean,
    val ftpIsolationMode: String,
    val prootExecutable: String,
    val ftpDaemonExecutable: String
) {
    fun toDomain() = ServerConfig(
        protocol = ProtocolType.valueOf(protocol), enabled = enabled, port = port,
        displayName = displayName, rootUri = rootUri,
        useRootAccess = useRootAccess,
        username = username,
        password = password, readOnly = readOnly, allowAnonymous = allowAnonymous,
        startOnBoot = startOnBoot, tlsEnabled = tlsEnabled
    )

    companion object {
        fun from(config: ServerConfig) = ServerConfigEntity(
            protocol = config.protocol.name, enabled = config.enabled, port = config.port,
            displayName = config.displayName, rootUri = config.rootUri, useRootAccess = config.useRootAccess,
            username = config.username, password = config.password,
            readOnly = config.readOnly, allowAnonymous = config.allowAnonymous,
            startOnBoot = config.startOnBoot, tlsEnabled = config.tlsEnabled,
            ftpIsolationMode = "BUILTIN",
            prootExecutable = "/data/local/tmp/proot",
            ftpDaemonExecutable = "/bin/busybox"
        )
    }
}

@Dao
interface ServerConfigDao {
    @Query("SELECT * FROM server_configs ORDER BY protocol")
    fun observeAll(): Flow<List<ServerConfigEntity>>

    @Query("SELECT * FROM server_configs")
    suspend fun getAll(): List<ServerConfigEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(config: ServerConfigEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertDefaults(configs: List<ServerConfigEntity>)
}

@Database(entities = [ServerConfigEntity::class], version = 6, exportSchema = false)
abstract class ServerDatabase : RoomDatabase() {
    abstract fun serverConfigDao(): ServerConfigDao

    companion object {
        @Volatile private var instance: ServerDatabase? = null

        fun get(context: Context): ServerDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(
                context.applicationContext,
                ServerDatabase::class.java,
                "cloud_dock.db"
            ).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6).build().also { instance = it }
        }

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE server_configs ADD COLUMN useRootAccess INTEGER NOT NULL DEFAULT 0")
                db.execSQL("UPDATE server_configs SET port = 21 WHERE protocol = 'FTP' AND port = 2121")
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE server_configs ADD COLUMN ftpIsolationMode TEXT NOT NULL DEFAULT 'BUILTIN'")
                db.execSQL("ALTER TABLE server_configs ADD COLUMN prootExecutable TEXT NOT NULL DEFAULT '/data/local/tmp/proot'")
                db.execSQL("ALTER TABLE server_configs ADD COLUMN ftpDaemonExecutable TEXT NOT NULL DEFAULT '/bin/busybox'")
            }
        }

        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DELETE FROM server_configs WHERE protocol = 'SMB'")
            }
        }

        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DELETE FROM server_configs WHERE protocol = 'SMB'")
            }
        }

        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("UPDATE server_configs SET port = 5656 WHERE protocol = 'FTP' AND port = 21")
                db.execSQL("DELETE FROM server_configs WHERE protocol = 'SMB'")
            }
        }
    }
}

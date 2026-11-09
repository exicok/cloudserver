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
import com.example.cloudserver.domain.model.RemoteConnection
import com.example.cloudserver.domain.model.RemoteProtocolType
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

@Entity(tableName = "remote_connections")
data class RemoteConnectionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val protocol: String,
    val displayName: String,
    val host: String,
    val port: Int,
    val username: String,
    val password: String,
    val path: String,
    val tlsEnabled: Boolean,
    val domain: String
) {
    fun toDomain() = RemoteConnection(
        id = id,
        protocol = RemoteProtocolType.valueOf(protocol),
        displayName = displayName,
        host = host,
        port = port,
        username = username,
        password = password,
        path = path,
        tlsEnabled = tlsEnabled,
        domain = domain
    )

    companion object {
        fun from(connection: RemoteConnection) = RemoteConnectionEntity(
            id = connection.id,
            protocol = connection.protocol.name,
            displayName = connection.displayName,
            host = connection.host,
            port = connection.port,
            username = connection.username,
            password = connection.password,
            path = connection.path,
            tlsEnabled = connection.tlsEnabled,
            domain = connection.domain
        )
    }
}

@Dao
interface RemoteConnectionDao {
    @Query("SELECT * FROM remote_connections ORDER BY id")
    fun observeAll(): Flow<List<RemoteConnectionEntity>>

    @Query("SELECT * FROM remote_connections WHERE id = :id")
    suspend fun getById(id: Long): RemoteConnectionEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(connection: RemoteConnectionEntity): Long

    @Query("DELETE FROM remote_connections WHERE id = :id")
    suspend fun delete(id: Long)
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

@Database(entities = [ServerConfigEntity::class, RemoteConnectionEntity::class], version = 8, exportSchema = false)
abstract class ServerDatabase : RoomDatabase() {
    abstract fun serverConfigDao(): ServerConfigDao
    abstract fun remoteConnectionDao(): RemoteConnectionDao

    companion object {
        @Volatile private var instance: ServerDatabase? = null

        fun get(context: Context): ServerDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(
                context.applicationContext,
                ServerDatabase::class.java,
                "cloud_dock.db"
            ).addMigrations(
                MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5,
                MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8
            ).build().also { instance = it }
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

        private val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE server_configs ADD COLUMN webAdminEnabled INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE server_configs ADD COLUMN webAdminPort INTEGER NOT NULL DEFAULT 8090")
            }
        }

        /**
         * Drops the MySQL console options and the stored MySQL row, then creates the
         * outgoing-connection table. The table is recreated because DROP COLUMN is not
         * available on every supported Android SQLite version.
         */
        private val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DELETE FROM server_configs WHERE protocol = 'MYSQL'")
                db.execSQL(
                    """
                    CREATE TABLE server_configs_new (
                        protocol TEXT NOT NULL PRIMARY KEY,
                        enabled INTEGER NOT NULL,
                        port INTEGER NOT NULL,
                        displayName TEXT NOT NULL,
                        rootUri TEXT NOT NULL,
                        useRootAccess INTEGER NOT NULL,
                        username TEXT NOT NULL,
                        password TEXT NOT NULL,
                        readOnly INTEGER NOT NULL,
                        allowAnonymous INTEGER NOT NULL,
                        startOnBoot INTEGER NOT NULL,
                        tlsEnabled INTEGER NOT NULL,
                        ftpIsolationMode TEXT NOT NULL,
                        prootExecutable TEXT NOT NULL,
                        ftpDaemonExecutable TEXT NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT INTO server_configs_new (
                        protocol, enabled, port, displayName, rootUri, useRootAccess, username,
                        password, readOnly, allowAnonymous, startOnBoot, tlsEnabled,
                        ftpIsolationMode, prootExecutable, ftpDaemonExecutable
                    )
                    SELECT
                        protocol, enabled, port, displayName, rootUri, useRootAccess, username,
                        password, readOnly, allowAnonymous, startOnBoot, tlsEnabled,
                        ftpIsolationMode, prootExecutable, ftpDaemonExecutable
                    FROM server_configs
                    """.trimIndent()
                )
                db.execSQL("DROP TABLE server_configs")
                db.execSQL("ALTER TABLE server_configs_new RENAME TO server_configs")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS remote_connections (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        protocol TEXT NOT NULL,
                        displayName TEXT NOT NULL,
                        host TEXT NOT NULL,
                        port INTEGER NOT NULL,
                        username TEXT NOT NULL,
                        password TEXT NOT NULL,
                        path TEXT NOT NULL,
                        tlsEnabled INTEGER NOT NULL,
                        domain TEXT NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }
    }
}

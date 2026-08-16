package com.example.cloudserver.data

import android.content.Context
import com.example.cloudserver.data.local.ServerConfigEntity
import com.example.cloudserver.data.local.ServerDatabase
import com.example.cloudserver.domain.model.ProtocolType
import com.example.cloudserver.domain.model.ServerConfig
import com.example.cloudserver.domain.repository.ServerConfigRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class ServerRepository private constructor(context: Context) : ServerConfigRepository {
    private val dao = ServerDatabase.get(context).serverConfigDao()

    override val configs: Flow<List<ServerConfig>> = dao.observeAll().map { rows ->
        val supported = ProtocolType.entries.mapTo(mutableSetOf()) { it.name }
        val stored = rows.filter { it.protocol in supported }.associate { it.protocol to it.toDomain() }
        ProtocolType.entries.map { stored[it.name] ?: ServerConfig(it) }
    }

    override suspend fun ensureDefaults() {
        dao.insertDefaults(ProtocolType.entries.map { ServerConfigEntity.from(ServerConfig(it)) })
    }

    override suspend fun save(config: ServerConfig) =
        dao.upsert(ServerConfigEntity.from(config))

    override suspend fun getAll(): List<ServerConfig> {
        val supported = ProtocolType.entries.mapTo(mutableSetOf()) { it.name }
        return dao.getAll().filter { it.protocol in supported }.map { it.toDomain() }
    }

    companion object {
        @Volatile private var instance: ServerRepository? = null
        fun get(context: Context) = instance ?: synchronized(this) {
            instance ?: ServerRepository(context.applicationContext).also { instance = it }
        }
    }
}

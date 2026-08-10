package com.example.cloudserver.domain.repository

import com.example.cloudserver.domain.model.ServerConfig
import kotlinx.coroutines.flow.Flow

interface ServerConfigRepository {
    val configs: Flow<List<ServerConfig>>
    suspend fun ensureDefaults()
    suspend fun save(config: ServerConfig)
    suspend fun getAll(): List<ServerConfig>
}

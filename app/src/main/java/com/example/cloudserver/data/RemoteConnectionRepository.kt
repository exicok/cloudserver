package com.example.cloudserver.data

import android.content.Context
import com.example.cloudserver.data.local.RemoteConnectionEntity
import com.example.cloudserver.data.local.ServerDatabase
import com.example.cloudserver.domain.model.RemoteConnection
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class RemoteConnectionRepository private constructor(context: Context) {
    private val dao = ServerDatabase.get(context).remoteConnectionDao()

    val connections: Flow<List<RemoteConnection>> = dao.observeAll().map { rows ->
        rows.map { it.toDomain() }
    }

    suspend fun get(id: Long): RemoteConnection? = dao.getById(id)?.toDomain()

    suspend fun save(connection: RemoteConnection): Long =
        dao.upsert(RemoteConnectionEntity.from(connection))

    suspend fun delete(id: Long) = dao.delete(id)

    companion object {
        @Volatile private var instance: RemoteConnectionRepository? = null
        fun get(context: Context) = instance ?: synchronized(this) {
            instance ?: RemoteConnectionRepository(context.applicationContext).also { instance = it }
        }
    }
}

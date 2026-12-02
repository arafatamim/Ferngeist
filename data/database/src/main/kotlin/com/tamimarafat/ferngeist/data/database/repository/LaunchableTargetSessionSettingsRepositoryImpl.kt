package com.tamimarafat.ferngeist.data.database.repository

import com.tamimarafat.ferngeist.core.model.LaunchableTargetSessionSettings
import com.tamimarafat.ferngeist.core.model.repository.LaunchableTargetSessionSettingsRepository
import com.tamimarafat.ferngeist.core.model.store.TargetDataAccess
import com.tamimarafat.ferngeist.data.database.dao.LaunchableTargetSessionSettingsDao
import com.tamimarafat.ferngeist.data.database.entity.LaunchableTargetSessionSettingsEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class LaunchableTargetSessionSettingsRepositoryImpl(
    private val dao: LaunchableTargetSessionSettingsDao,
    private val targetData: TargetDataAccess,
) : LaunchableTargetSessionSettingsRepository {
    override fun getSettings(targetId: String): Flow<LaunchableTargetSessionSettings> =
        dao.getSettingsByTargetId(targetId).map { entity ->
            entity?.toDomain() ?: LaunchableTargetSessionSettings(targetId = targetId)
        }

    override suspend fun updateCwd(
        targetId: String,
        cwd: String,
    ) = targetData.write(targetId) {
        val normalizedCwd = cwd.trim().ifBlank { null }
        dao.upsertSettings(
            LaunchableTargetSessionSettingsEntity(
                targetId = targetId,
                cwd = normalizedCwd,
            ),
        )
    }

    override suspend fun retainTargets(ids: Set<String>) {
        dao.deleteSettingsOutsideTargets(ids)
    }
}

private fun LaunchableTargetSessionSettingsEntity.toDomain(): LaunchableTargetSessionSettings =
    LaunchableTargetSessionSettings(
        targetId = targetId,
        cwd = cwd,
    )

package com.ashcrest.omni.core.database

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.Room
import android.content.Context
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * 应用数据库。
 *
 * ## 迁移策略
 *
 * `exportSchema = false`（不把 schema JSON 提交进仓库），
 * 但**每次改实体都必须写 [MIGRATION_*]** 并升 [DB_VERSION]。
 *
 * 使用 `fallbackToDestructiveMigration` 会让用户升级后丢失全部下载记录 ——
 * 对于「下载进度可恢复」是本项目核心卖点的应用，这是不可接受的。
 * 所以这里刻意**不启用**破坏性迁移。
 */
@Database(
    entities = [
        DownloadTaskEntity::class,
        ParseCacheEntity::class,
        ConvertTaskEntity::class,
    ],
    version = OmniDatabase.DB_VERSION,
    exportSchema = false,
)
abstract class OmniDatabase : RoomDatabase() {

    abstract fun downloadTaskDao(): DownloadTaskDao

    abstract fun parseCacheDao(): ParseCacheDao

    abstract fun convertTaskDao(): ConvertTaskDao

    companion object {
        const val DB_VERSION = 1
        const val DB_NAME = "omni.db"
    }
}

/**
 * 数据库依赖装配。
 *
 * `journalMode = WRITE_AHEAD_LOGGING`：下载进度每几秒写一次，
 * WAL 能让「写进度」与「UI 读列表」并发进行，不互相阻塞。
 */
@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): OmniDatabase =
        Room.databaseBuilder(context, OmniDatabase::class.java, OmniDatabase.DB_NAME)
            .setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
            .build()

    @Provides
    fun provideDownloadTaskDao(db: OmniDatabase): DownloadTaskDao = db.downloadTaskDao()

    @Provides
    fun provideParseCacheDao(db: OmniDatabase): ParseCacheDao = db.parseCacheDao()

    @Provides
    fun provideConvertTaskDao(db: OmniDatabase): ConvertTaskDao = db.convertTaskDao()
}

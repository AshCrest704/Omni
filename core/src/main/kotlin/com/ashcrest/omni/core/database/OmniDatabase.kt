package com.ashcrest.omni.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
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
        /**
         * 数据库版本。
         *
         * ## 改实体时必须同步做三件事
         *
         * 1. 加 1；
         * 2. 写对应的 `MIGRATION_<旧>_<新>`；
         * 3. 把迁移注册进 `DatabaseModule.provideDatabase`。
         *
         * 漏了第 1 步 → Room 启动时抛
         * `IllegalStateException: Room cannot verify the data integrity`
         * （身份哈希不匹配），用户升级后**直接崩溃、打不开应用**。
         * 这不是「记录丢失」级别的退步，是启动崩溃 —— 必须避免。
         *
         * ## 版本历史
         *
         * - **1**：初版（下载任务、解析缓存、转换任务）
         * - **2**：`convert_tasks` 新增 `outputSize`（产物文件大小）
         * - **3**：`convert_tasks` 新增 `outputName`（产物文件名，支持重命名）
         * - **4**：新增 `transfer_history`（文件传输历史；223 后续版本传输功能整体移除）
         * - **5**：删除 `transfer_history` 表（传输功能已从应用移除）
         */
        const val DB_VERSION = 5
        const val DB_NAME = "omni.db"

        /**
         * v1 → v2：`convert_tasks` 增加 `outputSize INTEGER NOT NULL DEFAULT 0`。
         *
         * 老记录没有产物大小，默认 0 —— UI 会回落到源文件大小显示，
         * 不会出现「--」这种残缺文案。
         */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE `convert_tasks` ADD COLUMN `outputSize` INTEGER NOT NULL DEFAULT 0",
                )
            }
        }

        /**
         * v2 → v3：`convert_tasks` 增加 `outputName TEXT NOT NULL DEFAULT ''`。
         *
         * 老记录保持空串，UI 按 `sourceName` + `targetFormat` 推导初始名称。
         */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE `convert_tasks` ADD COLUMN `outputName` TEXT NOT NULL DEFAULT ''",
                )
            }
        }

        /**
         * v3 → v4：新增 `transfer_history`（文件传输历史）。
         *
         * 纯新增表，不动既有数据；索引放在 `finishedAt` 上（列表按完成时间倒序）。
         */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `transfer_history` (" +
                        "`taskKey` TEXT NOT NULL PRIMARY KEY, " +
                        "`direction` TEXT NOT NULL, " +
                        "`peerFingerprint` TEXT NOT NULL, " +
                        "`peerName` TEXT NOT NULL, " +
                        "`fileName` TEXT NOT NULL, " +
                        "`size` INTEGER NOT NULL, " +
                        "`sha256` TEXT NOT NULL, " +
                        "`status` TEXT NOT NULL, " +
                        "`errorMessage` TEXT NOT NULL, " +
                        "`createdAt` INTEGER NOT NULL, " +
                        "`finishedAt` INTEGER NOT NULL)",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_transfer_history_finishedAt` " +
                        "ON `transfer_history` (`finishedAt`)",
                )
            }
        }

        /**
         * v4 → v5：删除 `transfer_history` 表。
         *
         * 文件传输功能已从应用彻底移除；老版本装过传输页的用户库里可能还有这张表，
         * 这里显式 DROP 掉，而不是用破坏性迁移（会丢下载/转换记录）。
         * 索引随表一起删除，无需单独 DROP INDEX。
         */
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DROP TABLE IF EXISTS `transfer_history`")
            }
        }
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
            // 迁移必须逐个注册：Room 会自己串起 v1→v2→v3 的路径。
            .addMigrations(
            OmniDatabase.MIGRATION_1_2,
            OmniDatabase.MIGRATION_2_3,
            OmniDatabase.MIGRATION_3_4,
            OmniDatabase.MIGRATION_4_5,
        )
            .build()

    @Provides
    fun provideDownloadTaskDao(db: OmniDatabase): DownloadTaskDao = db.downloadTaskDao()

    @Provides
    fun provideParseCacheDao(db: OmniDatabase): ParseCacheDao = db.parseCacheDao()

    @Provides
    fun provideConvertTaskDao(db: OmniDatabase): ConvertTaskDao = db.convertTaskDao()

}

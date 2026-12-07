package com.mt.pronto.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.mt.pronto.data.local.LegacyJsonImporter
import kotlinx.coroutines.runBlocking

/**
 * 应用数据库（Room）。
 *
 * 版本策略：version 2 起新增记忆助手字段（分类 / 分组 / 提醒 / 实时动态 / 归档）
 * 与 memory_groups 表；1→2 迁移走 [MIGRATION_1_2]，列默认值与
 * `@ColumnInfo(defaultValue)` 严格对齐，保证 schema 校验通过。
 */
@Database(
    entities = [
        MemoryEntity::class,
        SessionEntity::class,
        MessageEntity::class,
        SnapEntity::class,
        GroupEntity::class
    ],
    version = 7,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {

    abstract fun memoryDao(): MemoryDao
    abstract fun sessionDao(): SessionDao
    abstract fun messageDao(): MessageDao
    abstract fun snapDao(): SnapDao
    abstract fun groupDao(): GroupDao

    companion object {
        private const val DB_NAME = "shiguang.db"

        /** 1→2：memories 增列（默认值与 @ColumnInfo 一致）+ 新建 memory_groups。 */
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE memories ADD COLUMN category TEXT NOT NULL DEFAULT 'note'")
                db.execSQL("ALTER TABLE memories ADD COLUMN groupId INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE memories ADD COLUMN reminderAt INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE memories ADD COLUMN realtime INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE memories ADD COLUMN archived INTEGER NOT NULL DEFAULT 0")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `memory_groups` (" +
                        "`id` INTEGER NOT NULL, " +
                        "`name` TEXT NOT NULL, " +
                        "`createdAt` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`id`))"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_memory_groups_createdAt` ON `memory_groups` (`createdAt`)")
            }
        }

        /** 2→3：memories 增加提醒「提前量」与「重复规则」两列。 */
        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE memories ADD COLUMN reminderLeadMin INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE memories ADD COLUMN reminderRepeat INTEGER NOT NULL DEFAULT 0")
            }
        }

        /** 3→4：memories 增加「隐私记忆」标记列。 */
        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE memories ADD COLUMN privacy INTEGER NOT NULL DEFAULT 0")
            }
        }

        /** 4→5：memories 增加软删除时间（回收站）；null = 正常记忆。 */
        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE memories ADD COLUMN deletedAt INTEGER")
            }
        }

        /** 5→6：标签 / 人物 / 地点 + 图片内容索引（均为 JSON 数组文本）。 */
        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE memories ADD COLUMN tags TEXT NOT NULL DEFAULT '[]'")
                db.execSQL("ALTER TABLE memories ADD COLUMN imageLabels TEXT NOT NULL DEFAULT '[]'")
            }
        }

        /** 6→7：生日（BirthdayUtils 编码串，空 = 无）。 */
        private val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE memories ADD COLUMN birthday TEXT NOT NULL DEFAULT ''")
            }
        }

        @Volatile
        private var INSTANCE: AppDatabase? = null

        /**
         * 旧 JSON 迁移是否已在**本进程内**检查成功。
         * `runOnce()` 内部虽有 `.room_imported` 一次性标记，但每次 `get()` 仍要
         * `runBlocking` + 文件 `exists()` 检查；在可能的主线程调用路径上属于重复开销。
         * 这里加一层进程级内存标记，成功后不再重复检查。
         */
        @Volatile
        private var legacyImportChecked = false

        fun get(context: Context): AppDatabase {
            val appContext = context.applicationContext
            val instance = INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    appContext,
                    AppDatabase::class.java,
                    DB_NAME
                )
                    .addMigrations(
                        MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6,
                        MIGRATION_6_7
                    )
                    .build()
                    .also { INSTANCE = it }
            }
            // 首次建库：把历史 JSON 数据导入 Room。
            // 本进程检查成功一次后跳过；失败时不置标记，后续调用仍按原逻辑重试。
            if (!legacyImportChecked) {
                synchronized(this) {
                    if (!legacyImportChecked) {
                        val result = runCatching {
                            runBlocking { LegacyJsonImporter.runOnce(appContext, instance) }
                        }
                        if (result.isSuccess) legacyImportChecked = true
                    }
                }
            }
            return instance
        }
    }
}

package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        PortfolioPositionEntity::class,
        PortfolioOperationEntity::class,
        ImportHistoryEntity::class,
        StrategyCriteriaEntity::class,
        StrategyChangeLogEntity::class,
        CryptoVirtualPositionEntity::class,
        SavedAiRecommendationEntity::class,
        ChatMessageEntity::class,
        PriceTargetAlertEntity::class,
        CachedMarketQuoteEntity::class,
        Ativo::class,
        Transacao::class,
        AssetSwingAlertEntity::class,
        InvestmentGoalEntity::class,
        AlertNotificationHistoryEntity::class,
        DividendEventEntity::class,
        FinancialAuditLogEntity::class
    ],
    version = 11,
    exportSchema = false
)
abstract class InvestDatabase : RoomDatabase() {
    abstract fun portfolioDao(): PortfolioDao
    abstract fun carteiraLocalDao(): CarteiraLocalDao
    abstract fun strategyDao(): StrategyDao
    abstract fun cryptoVirtualDao(): CryptoVirtualDao
    abstract fun aiRecommendationDao(): AiRecommendationDao
    abstract fun chatMessageDao(): ChatMessageDao
    abstract fun priceTargetAlertDao(): PriceTargetAlertDao
    abstract fun cachedMarketQuoteDao(): CachedMarketQuoteDao
    abstract fun smartAlertDao(): SmartAlertDao
    abstract fun dividendEventDao(): DividendEventDao

    companion object {
        @Volatile
        private var INSTANCE: InvestDatabase? = null

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE saved_ai_recommendations ADD COLUMN sourceLabel TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE saved_ai_recommendations ADD COLUMN dataBase TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE saved_ai_recommendations ADD COLUMN indicatorsSummary TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE saved_ai_recommendations ADD COLUMN risksSummary TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE saved_ai_recommendations ADD COLUMN scenariosSummary TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE saved_ai_recommendations ADD COLUMN isDemoPlaceholder INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS ai_chat_messages (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        senderRole TEXT NOT NULL,
                        agentRole TEXT NOT NULL,
                        modelName TEXT NOT NULL,
                        content TEXT NOT NULL,
                        usedPersonalData INTEGER NOT NULL DEFAULT 0,
                        createdAt INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE portfolio_operations ADD COLUMN externalRefId TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE portfolio_operations ADD COLUMN brokerAccount TEXT NOT NULL DEFAULT ''")
            }
        }

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS price_target_alerts (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        ticker TEXT NOT NULL,
                        targetPriceBrl REAL NOT NULL,
                        condition TEXT NOT NULL DEFAULT 'AT_OR_BELOW',
                        isEnabled INTEGER NOT NULL DEFAULT 1,
                        hasTriggered INTEGER NOT NULL DEFAULT 0,
                        triggeredAt INTEGER,
                        lastEvaluatedPriceBrl REAL,
                        lastEvaluatedAt INTEGER,
                        notes TEXT NOT NULL DEFAULT '',
                        createdAt INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE price_target_alerts ADD COLUMN pendingNotification INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE price_target_alerts ADD COLUMN notificationDelivered INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE price_target_alerts ADD COLUMN offlineQueuedCheck INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE price_target_alerts ADD COLUMN lastCheckStatus TEXT NOT NULL DEFAULT 'Monitorando'")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS cached_market_quotes (
                        ticker TEXT NOT NULL PRIMARY KEY,
                        companyName TEXT NOT NULL,
                        price REAL NOT NULL,
                        changePercent1d REAL NOT NULL,
                        dy12m REAL,
                        pvp REAL,
                        pl REAL,
                        roe REAL,
                        dailyVolumeBrlMillions REAL,
                        lastDividendBrl REAL,
                        dataComDay INTEGER,
                        paymentDay INTEGER,
                        primarySourceLabel TEXT NOT NULL,
                        marketTimestampLabel TEXT NOT NULL,
                        fetchedAtMillis INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `ativos` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `ticker` TEXT NOT NULL,
                        `nome` TEXT NOT NULL,
                        `classe` TEXT NOT NULL,
                        `setor` TEXT NOT NULL,
                        `quantidade` REAL NOT NULL,
                        `precoMedio` REAL NOT NULL,
                        `precoAtual` REAL NOT NULL,
                        `possuiCotacaoMercado` INTEGER NOT NULL,
                        `dataComDia` INTEGER,
                        `dataExDia` INTEGER,
                        `origemDados` TEXT NOT NULL,
                        `atualizadoEm` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_ativos_ticker` ON `ativos` (`ticker`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `transacoes` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `ativoTicker` TEXT NOT NULL,
                        `tipo` TEXT NOT NULL,
                        `quantidade` REAL NOT NULL,
                        `precoUnitario` REAL NOT NULL,
                        `valorTotal` REAL NOT NULL,
                        `taxas` REAL NOT NULL,
                        `dataIso` TEXT NOT NULL,
                        `observacoes` TEXT NOT NULL,
                        `referenciaExterna` TEXT NOT NULL,
                        `criadoEm` INTEGER NOT NULL,
                        FOREIGN KEY(`ativoTicker`) REFERENCES `ativos`(`ticker`) ON UPDATE CASCADE ON DELETE CASCADE
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_transacoes_ativoTicker` ON `transacoes` (`ativoTicker`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_transacoes_dataIso` ON `transacoes` (`dataIso`)")

                // Migra posições e operações existentes da Carteira Real para ativos e transacoes
                db.execSQL(
                    """
                    INSERT OR IGNORE INTO `ativos` (
                        `ticker`, `nome`, `classe`, `setor`, `quantidade`, `precoMedio`,
                        `precoAtual`, `possuiCotacaoMercado`, `dataComDia`, `dataExDia`, `origemDados`, `atualizadoEm`
                    )
                    SELECT
                        UPPER(TRIM(ticker)),
                        name,
                        assetClass,
                        sector,
                        quantity,
                        averagePrice,
                        currentPrice,
                        hasMarketPrice,
                        dataComDay,
                        NULL,
                        dataSourceLabel,
                        updatedAt
                    FROM portfolio_positions
                    WHERE portfolioType = 'REAL' AND TRIM(ticker) != ''
                    """.trimIndent()
                )

                db.execSQL(
                    """
                    INSERT INTO `transacoes` (
                        `ativoTicker`, `tipo`, `quantidade`, `precoUnitario`, `valorTotal`,
                        `taxas`, `dataIso`, `observacoes`, `referenciaExterna`, `criadoEm`
                    )
                    SELECT
                        UPPER(TRIM(op.ticker)),
                        op.operationType,
                        op.quantity,
                        op.unitPrice,
                        op.totalValue,
                        0.0,
                        op.dateIso,
                        op.notes,
                        op.externalRefId,
                        op.createdAt
                    FROM portfolio_operations op
                    INNER JOIN `ativos` a ON a.ticker = UPPER(TRIM(op.ticker))
                    WHERE op.portfolioType = 'REAL'
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE portfolio_positions ADD COLUMN isCyclical INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE ativos ADD COLUMN ehCiclico INTEGER NOT NULL DEFAULT 1")
            }
        }

        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `asset_swing_alerts` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `ticker` TEXT NOT NULL,
                        `thresholdPercent` REAL NOT NULL,
                        `direction` TEXT NOT NULL,
                        `isEnabled` INTEGER NOT NULL,
                        `lastChangePercent` REAL,
                        `lastPriceBrl` REAL,
                        `lastEvaluatedAt` INTEGER,
                        `lastTriggeredAt` INTEGER,
                        `lastTriggeredDayKey` TEXT NOT NULL,
                        `notes` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `investment_goals` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `title` TEXT NOT NULL,
                        `goalType` TEXT NOT NULL,
                        `ticker` TEXT NOT NULL,
                        `targetValue` REAL NOT NULL,
                        `isEnabled` INTEGER NOT NULL,
                        `hasTriggered` INTEGER NOT NULL,
                        `triggeredAt` INTEGER,
                        `lastCurrentValue` REAL NOT NULL,
                        `notes` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `alert_notification_history` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `category` TEXT NOT NULL,
                        `ticker` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `message` TEXT NOT NULL,
                        `deliveredAsPush` INTEGER NOT NULL,
                        `createdAt` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `dividend_events` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `assetTicker` TEXT NOT NULL,
                        `eventType` TEXT NOT NULL,
                        `status` TEXT NOT NULL,
                        `exDate` TEXT NOT NULL,
                        `paymentDate` TEXT NOT NULL,
                        `unitAmount` REAL NOT NULL,
                        `quantityReference` REAL NOT NULL,
                        `totalAmount` REAL NOT NULL,
                        `source` TEXT NOT NULL,
                        `sourceReference` TEXT NOT NULL,
                        `dedupKey` TEXT NOT NULL,
                        `isRecurring` INTEGER NOT NULL,
                        `estimated` INTEGER NOT NULL,
                        `userEdited` INTEGER NOT NULL,
                        `syncDivergenceNote` TEXT NOT NULL,
                        `notes` TEXT NOT NULL,
                        `legacyOperationId` INTEGER,
                        `isDeleted` INTEGER NOT NULL,
                        `deletedAt` INTEGER,
                        `createdAt` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_dividend_events_assetTicker` ON `dividend_events` (`assetTicker`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_dividend_events_status` ON `dividend_events` (`status`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_dividend_events_paymentDate` ON `dividend_events` (`paymentDate`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_dividend_events_dedupKey` ON `dividend_events` (`dedupKey`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `financial_audit_log` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `entityType` TEXT NOT NULL,
                        `entityId` INTEGER NOT NULL,
                        `ticker` TEXT NOT NULL,
                        `actionType` TEXT NOT NULL,
                        `previousStatus` TEXT NOT NULL,
                        `newStatus` TEXT NOT NULL,
                        `previousAmount` REAL,
                        `newAmount` REAL,
                        `previousSummary` TEXT NOT NULL,
                        `newSummary` TEXT NOT NULL,
                        `restorePayloadJson` TEXT NOT NULL,
                        `source` TEXT NOT NULL,
                        `reason` TEXT NOT NULL,
                        `changedAt` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_financial_audit_log_entityType` ON `financial_audit_log` (`entityType`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_financial_audit_log_ticker` ON `financial_audit_log` (`ticker`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_financial_audit_log_changedAt` ON `financial_audit_log` (`changedAt`)")

                // Backfill não-destrutivo de todos os PROVENTO já lançados em portfolio_operations
                db.execSQL(
                    """
                    INSERT INTO `dividend_events` (
                        `assetTicker`, `eventType`, `status`, `exDate`, `paymentDate`,
                        `unitAmount`, `quantityReference`, `totalAmount`, `source`,
                        `sourceReference`, `dedupKey`, `isRecurring`, `estimated`,
                        `userEdited`, `syncDivergenceNote`, `notes`, `legacyOperationId`,
                        `isDeleted`, `deletedAt`, `createdAt`, `updatedAt`
                    )
                    SELECT
                        UPPER(TRIM(op.ticker)),
                        CASE
                            WHEN UPPER(op.notes) LIKE '%JCP%' THEN 'JCP'
                            WHEN UPPER(op.notes) LIKE '%AMORT%' THEN 'AMORTIZACAO'
                            WHEN UPPER(op.notes) LIKE '%FIAGRO%' THEN 'RENDIMENTO_FIAGRO'
                            WHEN UPPER(op.notes) LIKE '%REND%' THEN 'RENDIMENTO_FII'
                            ELSE 'DIVIDENDO'
                        END,
                        'RECEIVED',
                        '',
                        op.dateIso,
                        op.unitPrice,
                        op.quantity,
                        op.totalValue,
                        'Histórico Carteira',
                        'legacy_op_' || op.id,
                        UPPER(TRIM(op.ticker)) || '|LEGACY|' || op.id,
                        0,
                        0,
                        0,
                        '',
                        op.notes,
                        op.id,
                        0,
                        NULL,
                        op.createdAt,
                        op.createdAt
                    FROM portfolio_operations op
                    WHERE op.operationType = 'PROVENTO'
                      AND TRIM(op.ticker) != ''
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE dividend_events ADD COLUMN dataComDateIso TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE dividend_events ADD COLUMN exDateIso TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE dividend_events ADD COLUMN paymentDateIso TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE dividend_events ADD COLUMN grossTotalCents INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE dividend_events ADD COLUMN netTotalCents INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE dividend_events ADD COLUMN irrfRatePercent REAL NOT NULL DEFAULT 0.0")
                db.execSQL("ALTER TABLE dividend_events ADD COLUMN isAutoGeneratedProjection INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE dividend_events ADD COLUMN confidenceLevel TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE dividend_events ADD COLUMN sourceUpdatedAtMillis INTEGER NOT NULL DEFAULT 0")

                // Backfill seguro de centavos bruto/líquido e timestamp de atualização para registros existentes
                db.execSQL(
                    """
                    UPDATE dividend_events
                    SET grossTotalCents = CAST(ROUND(totalAmount * 100.0) AS INTEGER),
                        irrfRatePercent = CASE WHEN UPPER(eventType) = 'JCP' THEN 15.0 ELSE 0.0 END,
                        netTotalCents = CASE
                            WHEN UPPER(eventType) = 'JCP' THEN CAST(ROUND(totalAmount * 85.0) AS INTEGER)
                            ELSE CAST(ROUND(totalAmount * 100.0) AS INTEGER)
                        END,
                        sourceUpdatedAtMillis = updatedAt
                    WHERE grossTotalCents = 0 AND totalAmount > 0
                    """.trimIndent()
                )
            }
        }

        fun getInstance(context: Context): InvestDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    InvestDatabase::class.java,
                    "invest_ai_local.db"
                )
                    .addMigrations(
                        MIGRATION_1_2,
                        MIGRATION_2_3,
                        MIGRATION_3_4,
                        MIGRATION_4_5,
                        MIGRATION_5_6,
                        MIGRATION_6_7,
                        MIGRATION_7_8,
                        MIGRATION_8_9,
                        MIGRATION_9_10,
                        MIGRATION_10_11
                    )
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}

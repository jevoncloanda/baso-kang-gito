package id.basokanggito.app.data

import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

// A versioned root snapshot includes its items/receipts; children reconcile atomically with the root.
@Entity(tableName = "book_records")
data class StoredRecord(@PrimaryKey val id: String, val date: String, val payload: String, val serverPayload: String? = null)
@Entity(tableName = "customers")
data class StoredCustomer(@PrimaryKey val id: String, val payload: String, val serverPayload: String? = null)
@Entity(tableName = "shopping_catalog")
data class StoredCatalogItem(@PrimaryKey val id: String, val payload: String, val serverPayload: String? = null)
@Entity(tableName = "pending_operations", indices = [Index("recordId"), Index(value = ["operationId"], unique = true)])
data class PendingOperation(
    @PrimaryKey(autoGenerate = true) val sequence: Long = 0, val operationId: String, val recordId: String,
    val payload: String, val beforePayload: String?, val state: String = "pending", val error: String = "",
)
@Entity(tableName = "notebook_meta")
data class NotebookMeta(@PrimaryKey val key: String, val value: String)

@Entity(
    tableName = "pos_menu_items",
    indices = [Index(value = ["active", "sortOrder", "name"])],
)
data class PosMenuItemEntity(
    @PrimaryKey val id: String,
    val name: String,
    val price: Long,
    @ColumnInfo(defaultValue = "''") val category: String = "",
    @ColumnInfo(defaultValue = "0") val sortOrder: Int = 0,
    @ColumnInfo(defaultValue = "1") val isAvailable: Boolean = true,
    @ColumnInfo(defaultValue = "1") val active: Boolean = true,
    val updatedAt: String,
    @ColumnInfo(defaultValue = "''") val createdAt: String = updatedAt,
    @ColumnInfo(defaultValue = "0") val version: Int = 0,
    val serverPayload: String? = null,
)

@Entity(
    tableName = "pos_orders",
    indices = [
        Index(value = ["status", "updatedAt"]),
        Index(value = ["businessDate", "orderNumber"]),
        Index(value = ["linkedSaleId"], unique = true),
    ],
)
data class PosOrderEntity(
    @PrimaryKey val id: String,
    val businessDate: String,
    val orderNumber: Int,
    val label: String = "",
    val serviceType: String = PosServiceType.DINE_IN.name,
    @ColumnInfo(defaultValue = "'COUNTER'") val source: String = PosSourceCounter,
    val status: String = PosOrderStatus.OPEN.name,
    val note: String = "",
    val linkedSaleId: String? = null,
    val createdAt: String,
    val updatedAt: String,
    val closedAt: String? = null,
    val externalOrderId: String? = null,
)

@Entity(
    tableName = "pos_order_lines",
    foreignKeys = [
        ForeignKey(
            entity = PosOrderEntity::class,
            parentColumns = ["id"],
            childColumns = ["orderId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["orderId", "sortOrder"])],
)
data class PosOrderLineEntity(
    @PrimaryKey val id: String,
    val orderId: String,
    val menuItemId: String? = null,
    val nameSnapshot: String,
    val unitPriceSnapshot: Long,
    val quantity: Int,
    val lineNote: String = "",
    @ColumnInfo(defaultValue = "0") val sortOrder: Int = 0,
)

@Dao
interface NotebookDao {
    @Query("SELECT * FROM shopping_catalog ORDER BY id") fun observeCatalog(): Flow<List<StoredCatalogItem>>
    @Query("SELECT * FROM shopping_catalog ORDER BY id") suspend fun catalog(): List<StoredCatalogItem>
    @Query("SELECT * FROM shopping_catalog WHERE id=:id") suspend fun catalogItem(id: String): StoredCatalogItem?
    @Upsert suspend fun putCatalogItem(item: StoredCatalogItem)
    @Query("DELETE FROM shopping_catalog WHERE id=:id") suspend fun removeCatalogItem(id: String)
    @Query("SELECT * FROM customers ORDER BY id") fun observeCustomers(): Flow<List<StoredCustomer>>
    @Query("SELECT * FROM customers ORDER BY id") suspend fun customers(): List<StoredCustomer>
    @Query("SELECT * FROM customers WHERE id=:id") suspend fun customer(id: String): StoredCustomer?
    @Upsert suspend fun putCustomer(customer: StoredCustomer)
    @Query("DELETE FROM customers WHERE id=:id") suspend fun removeCustomer(id: String)
    @Query("SELECT * FROM book_records ORDER BY date DESC,id") fun observeRecords(): Flow<List<StoredRecord>>
    @Query("SELECT * FROM pending_operations WHERE state IN ('pending','failed') ORDER BY sequence") fun observeQueue(): Flow<List<PendingOperation>>
    @Query("SELECT * FROM notebook_meta") fun observeMeta(): Flow<List<NotebookMeta>>
    @Query("SELECT * FROM pending_operations WHERE state IN ('pending','failed') ORDER BY sequence") suspend fun activeOperations(): List<PendingOperation>
    @Query("SELECT * FROM notebook_meta") suspend fun metadata(): List<NotebookMeta>
    @Query("SELECT * FROM book_records ORDER BY date DESC,id") suspend fun records(): List<StoredRecord>
    @Query("SELECT * FROM book_records WHERE id=:id") suspend fun record(id: String): StoredRecord?
    @Upsert suspend fun putRecord(record: StoredRecord)
    @Query("DELETE FROM book_records WHERE id=:id") suspend fun removeRecord(id: String)
    @Insert suspend fun queue(operation: PendingOperation)
    @Update suspend fun updateOperation(operation: PendingOperation)
    @Query("SELECT * FROM pending_operations WHERE recordId=:id AND state IN ('pending','failed') ORDER BY sequence") suspend fun activeFor(id: String): List<PendingOperation>
    @Query("SELECT * FROM pending_operations WHERE state='pending' AND recordId NOT IN (SELECT recordId FROM pending_operations WHERE state='failed') ORDER BY sequence LIMIT 1") suspend fun nextOperation(): PendingOperation?
    @Query("SELECT * FROM pending_operations ORDER BY sequence") suspend fun allOperations(): List<PendingOperation>
    @Query("SELECT value FROM notebook_meta WHERE `key`=:key") suspend fun meta(key: String): String?
    @Upsert suspend fun putMeta(meta: NotebookMeta)
}

@Dao
interface PosDao {
    @Query("SELECT * FROM pos_menu_items ORDER BY active DESC, sortOrder ASC, name ASC, id ASC")
    fun observeMenuItems(): Flow<List<PosMenuItemEntity>>

    @Query("SELECT * FROM pos_menu_items ORDER BY active DESC, sortOrder ASC, name ASC, id ASC")
    suspend fun menuItems(): List<PosMenuItemEntity>

    @Query("SELECT * FROM pos_menu_items WHERE id=:id")
    suspend fun menuItem(id: String): PosMenuItemEntity?

    @Query("SELECT MAX(sortOrder) FROM pos_menu_items")
    suspend fun maxMenuSortOrder(): Int?

    @Upsert
    suspend fun putMenuItem(item: PosMenuItemEntity)

    @Query("SELECT * FROM pos_orders WHERE status='OPEN' ORDER BY createdAt ASC, orderNumber ASC, id ASC")
    fun observeOpenOrders(): Flow<List<PosOrderEntity>>

    @Query("SELECT * FROM pos_order_lines WHERE orderId IN (SELECT id FROM pos_orders WHERE status='OPEN') ORDER BY sortOrder ASC, id ASC")
    fun observeOpenOrderLines(): Flow<List<PosOrderLineEntity>>

    @Query("SELECT * FROM pos_orders WHERE status='OPEN' ORDER BY createdAt ASC, orderNumber ASC, id ASC")
    suspend fun openOrders(): List<PosOrderEntity>

    @Query("SELECT * FROM pos_orders ORDER BY id")
    suspend fun orders(): List<PosOrderEntity>

    @Query("SELECT * FROM pos_order_lines ORDER BY orderId,sortOrder,id")
    suspend fun allOrderLines(): List<PosOrderLineEntity>

    @Query("SELECT * FROM pos_orders WHERE linkedSaleId=:saleId")
    fun observeOrderForSale(saleId: String): Flow<PosOrderEntity?>

    @Query("SELECT * FROM pos_order_lines WHERE orderId IN (SELECT id FROM pos_orders WHERE linkedSaleId=:saleId) ORDER BY sortOrder,id")
    fun observeLinesForSale(saleId: String): Flow<List<PosOrderLineEntity>>

    @Query("SELECT * FROM pos_orders WHERE linkedSaleId=:saleId")
    suspend fun orderForSale(saleId: String): PosOrderEntity?

    @Query("SELECT * FROM pos_orders WHERE id=:id")
    suspend fun order(id: String): PosOrderEntity?

    @Query("SELECT * FROM pos_order_lines WHERE orderId=:orderId ORDER BY sortOrder ASC, id ASC")
    suspend fun orderLines(orderId: String): List<PosOrderLineEntity>

    @Query("SELECT MAX(orderNumber) FROM pos_orders WHERE businessDate=:businessDate")
    suspend fun maxOrderNumberForDate(businessDate: String): Int?

    @Upsert
    suspend fun putOrder(order: PosOrderEntity)

    @Upsert
    suspend fun putOrderLine(line: PosOrderLineEntity)

    @Upsert
    suspend fun putOrderLines(lines: List<PosOrderLineEntity>)

    @Query("DELETE FROM pos_order_lines WHERE id=:lineId")
    suspend fun deleteOrderLine(lineId: String)

    @Query("DELETE FROM pos_order_lines WHERE orderId=:orderId")
    suspend fun deleteOrderLinesForOrder(orderId: String)
}

val CustomerMigration = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS `customers` (`id` TEXT NOT NULL, `payload` TEXT NOT NULL, `serverPayload` TEXT, PRIMARY KEY(`id`))")
    }
}

val ShoppingCatalogMigration = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS `shopping_catalog` (`id` TEXT NOT NULL, `payload` TEXT NOT NULL, `serverPayload` TEXT, PRIMARY KEY(`id`))")
    }
}

val PosMigration = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `pos_menu_items` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `price` INTEGER NOT NULL, `category` TEXT NOT NULL DEFAULT '', `sortOrder` INTEGER NOT NULL DEFAULT 0, `isAvailable` INTEGER NOT NULL DEFAULT 1, `active` INTEGER NOT NULL DEFAULT 1, `updatedAt` TEXT NOT NULL, PRIMARY KEY(`id`))",
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_pos_menu_items_active_sortOrder_name` ON `pos_menu_items` (`active`, `sortOrder`, `name`)",
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `pos_orders` (`id` TEXT NOT NULL, `businessDate` TEXT NOT NULL, `orderNumber` INTEGER NOT NULL, `label` TEXT NOT NULL, `serviceType` TEXT NOT NULL, `source` TEXT NOT NULL DEFAULT 'COUNTER', `status` TEXT NOT NULL, `note` TEXT NOT NULL, `linkedSaleId` TEXT, `createdAt` TEXT NOT NULL, `updatedAt` TEXT NOT NULL, `closedAt` TEXT, PRIMARY KEY(`id`))",
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_pos_orders_status_updatedAt` ON `pos_orders` (`status`, `updatedAt`)",
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_pos_orders_businessDate_orderNumber` ON `pos_orders` (`businessDate`, `orderNumber`)",
        )
        db.execSQL(
            "CREATE UNIQUE INDEX IF NOT EXISTS `index_pos_orders_linkedSaleId` ON `pos_orders` (`linkedSaleId`)",
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `pos_order_lines` (`id` TEXT NOT NULL, `orderId` TEXT NOT NULL, `menuItemId` TEXT, `nameSnapshot` TEXT NOT NULL, `unitPriceSnapshot` INTEGER NOT NULL, `quantity` INTEGER NOT NULL, `lineNote` TEXT NOT NULL, `sortOrder` INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(`id`), FOREIGN KEY(`orderId`) REFERENCES `pos_orders`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_pos_order_lines_orderId_sortOrder` ON `pos_order_lines` (`orderId`, `sortOrder`)",
        )
    }
}

val PosSyncMigration = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE pos_menu_items ADD COLUMN createdAt TEXT NOT NULL DEFAULT ''")
        db.execSQL("UPDATE pos_menu_items SET createdAt=updatedAt")
        db.execSQL("ALTER TABLE pos_menu_items ADD COLUMN version INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE pos_menu_items ADD COLUMN serverPayload TEXT")
        db.execSQL("ALTER TABLE pos_orders ADD COLUMN externalOrderId TEXT")
        db.execSQL("UPDATE pos_orders SET source='direct' WHERE source='COUNTER'")
    }
}

@Database(
    entities = [
        StoredRecord::class,
        StoredCustomer::class,
        StoredCatalogItem::class,
        PendingOperation::class,
        NotebookMeta::class,
        PosMenuItemEntity::class,
        PosOrderEntity::class,
        PosOrderLineEntity::class,
    ],
    version = 5,
    exportSchema = true,
)
abstract class NotebookDatabase : RoomDatabase() {
    abstract fun notebook(): NotebookDao
    abstract fun pos(): PosDao
}

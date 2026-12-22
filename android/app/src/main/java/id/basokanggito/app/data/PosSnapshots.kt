package id.basokanggito.app.data

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant

internal fun PosMenuItemEntity.snapshot() = JSONObject()
    .put("kind", "pos_menu_item").put("id", id).put("name", name).put("category", category)
    .put("price", price.toString()).put("sortOrder", sortOrder).put("isAvailable", isAvailable)
    .put("active", active).put("version", version).put("createdAt", createdAt).put("updatedAt", updatedAt)

internal fun parsePosMenu(json: JSONObject): PosMenuItemEntity {
    require(json.getString("kind") == "pos_menu_item")
    return PosMenuItemEntity(
        id = validId(json.getString("id")),
        name = json.getString("name").also { require(it.isNotBlank() && it.length <= 100) },
        price = amount(json.getString("price")),
        category = json.getString("category").also { require(it.length <= 50) },
        sortOrder = json.getInt("sortOrder").also { require(it >= 0) },
        isAvailable = json.getBoolean("isAvailable"),
        active = json.getBoolean("active"),
        updatedAt = Instant.parse(json.getString("updatedAt")).toString(),
        createdAt = Instant.parse(json.getString("createdAt")).toString(),
        version = json.getInt("version").also { require(it >= 0) },
    )
}

internal fun PosOrderEntity.snapshot(lines: List<PosOrderLineEntity>) = JSONObject()
    .put("id", id).put("source", source).put("orderNumber", orderNumber)
    .put("label", label).put("serviceType", serviceType).put("note", note)
    .put("externalOrderId", externalOrderId ?: JSONObject.NULL).put("createdAt", createdAt)
    .put("lines", JSONArray(lines.map { line ->
        JSONObject().put("id", line.id).put("menuItemId", line.menuItemId ?: JSONObject.NULL)
            .put("name", line.nameSnapshot).put("price", line.unitPriceSnapshot.toString())
            .put("quantity", line.quantity).put("note", line.lineNote)
    }))

internal fun parsePosOrder(json: JSONObject, date: String, status: PosOrderStatus, saleId: String?, closedAt: String?): PosOrderEntity {
    val created = Instant.parse(json.getString("createdAt")).toString()
    return PosOrderEntity(
        id = validId(json.getString("id")),
        businessDate = validDate(date),
        orderNumber = json.getInt("orderNumber").also { require(it > 0) },
        label = json.getString("label").also { require(it.length <= 100) },
        serviceType = PosServiceType.valueOf(json.getString("serviceType")).name,
        source = json.getString("source").also { require(it in listOf(PosSourceCounter, "gofood_mamat", "gofood_gito")) },
        status = status.name,
        note = json.getString("note").also { require(it.length <= PosMaxNoteLength) },
        linkedSaleId = saleId,
        createdAt = created,
        updatedAt = created,
        closedAt = closedAt,
        externalOrderId = if (json.isNull("externalOrderId")) null else json.getString("externalOrderId"),
    )
}

internal fun parsePosLines(orderId: String, lines: JSONArray): List<PosOrderLine> {
    require(lines.length() <= PosMaxLines)
    return lines.objects().mapIndexed { index, line ->
        PosOrderLine(
            id = validId(line.getString("id")),
            orderId = orderId,
            menuItemId = if (line.isNull("menuItemId")) null else validId(line.getString("menuItemId")),
            nameSnapshot = line.getString("name").also { require(it.isNotBlank() && it.length <= 100) },
            unitPriceSnapshot = amount(line.getString("price")),
            quantity = line.getInt("quantity").also { require(it in 1..PosMaxQuantity) },
            lineNote = line.getString("note").also { require(it.length <= 200) },
            sortOrder = index,
        )
    }.also { parsed -> require(parsed.map { it.id }.distinct().size == parsed.size) }
}

internal fun PosOrderLine.toEntity() = PosOrderLineEntity(
    id, orderId, menuItemId, nameSnapshot, unitPriceSnapshot, quantity, lineNote, sortOrder,
)

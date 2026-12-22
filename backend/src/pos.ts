import { sql, type Transaction } from 'kysely';
import type { Database } from './database.js';
import { FinancialError, money, object, text, uuid, type Db, type RecordData } from './bookkeeping.js';

export type MenuSnapshot = {
  kind: 'pos_menu_item'; id: string; name: string; category: string; price: string;
  sortOrder: number; isAvailable: boolean; active: boolean; version: number;
  createdAt: string; updatedAt: string;
};
type OrderLine = { id: string; menuItemId: string; name: string; price: string; quantity: number; note: string };
type Checkout = {
  id: string; orderNumber: number; label: string; serviceType: string; note: string;
  source: 'direct'; lines: OrderLine[]; amount: string;
};
export type OrderSnapshot = Omit<Checkout, 'amount'> & { externalOrderId: string | null; createdAt: string };

const invalid = () => new FinancialError(400, 'invalid_operation');
function integer(value: unknown, min: number, max = 2147483647): number {
  if (typeof value !== 'number' || !Number.isInteger(value) || value < min || value > max) throw invalid();
  return value;
}

export async function menuItem(db: Db, id: string): Promise<MenuSnapshot | undefined> {
  return (await sql<MenuSnapshot>`SELECT 'pos_menu_item' AS kind,id,name,category,price_rupiah::text AS price,
    sort_order AS "sortOrder",is_available AS "isAvailable",is_active AS active,version,
    created_at AS "createdAt",updated_at AS "updatedAt" FROM pos_menu_items WHERE id=${id}::uuid`.execute(db)).rows[0];
}

export async function saveMenuItem(tx: Db, id: string, data: Record<string, unknown>, before?: MenuSnapshot) {
  const name = text(data.name, 100, true);
  const category = text(data.category, 50);
  const price = money(data.price);
  const sortOrder = integer(data.sortOrder, 0);
  if (typeof data.active !== 'boolean' || typeof data.isAvailable !== 'boolean') throw invalid();
  if (before) await sql`UPDATE pos_menu_items SET name=${name},category=${category},price_rupiah=${price}::bigint,
    sort_order=${sortOrder},is_available=${data.isAvailable},is_active=${data.active},version=version+1,updated_at=now()
    WHERE id=${id}::uuid`.execute(tx);
  else await sql`INSERT INTO pos_menu_items(id,name,category,price_rupiah,sort_order,is_available,is_active)
    VALUES(${id}::uuid,${name},${category},${price}::bigint,${sortOrder},${data.isAvailable},${data.active})`.execute(tx);
  return (await menuItem(tx,id))!;
}

export function checkout(value: unknown): Checkout {
  const order = object(value);
  if (order.source !== 'direct' || !['DINE_IN','TAKEAWAY'].includes(String(order.serviceType)) ||
      order.externalOrderId != null || !Array.isArray(order.lines) || order.lines.length < 1 || order.lines.length > 100) throw invalid();
  const lines = order.lines.map(raw => {
    const line = object(raw);
    return { id: uuid(line.id), menuItemId: uuid(line.menuItemId), name: text(line.name, 100, true),
      price: money(line.price), quantity: integer(line.quantity, 1, 999), note: text(line.note, 200) };
  });
  if (new Set(lines.map(line => line.id)).size !== lines.length) throw invalid();
  const amount = money(lines.reduce((sum,line) => sum + BigInt(line.price) * BigInt(line.quantity), 0n).toString());
  return { id: uuid(order.id), orderNumber: integer(order.orderNumber, 1), label: text(order.label, 100),
    serviceType: String(order.serviceType), source: 'direct', note: text(order.note, 1000), lines, amount };
}

export async function insertPosOrder(tx: Transaction<Database>, saleId: string, order: Checkout) {
  const existing = await sql`SELECT 1 FROM pos_orders WHERE id=${order.id}::uuid`.execute(tx);
  if (existing.rows.length) throw new FinancialError(409, 'pos_order_exists');
  const lineIds = order.lines.map(line => line.id);
  const usedLines = await sql`SELECT 1 FROM pos_order_items WHERE id=ANY(${lineIds}::uuid[])`.execute(tx);
  if (usedLines.rows.length) throw new FinancialError(409, 'pos_line_exists');
  const ids = [...new Set(order.lines.map(line => line.menuItemId))];
  const menu = await sql`SELECT id FROM pos_menu_items WHERE id=ANY(${ids}::uuid[])`.execute(tx);
  // An offline sale retains the name/price offered at the register, even after menu edits or archive.
  if (menu.rows.length !== ids.length) throw new FinancialError(422, 'menu_item_unavailable');
  await sql`INSERT INTO pos_orders(id,sale_id,order_number,label,service_type,order_source,note,net_rupiah)
    VALUES(${order.id}::uuid,${saleId}::uuid,${order.orderNumber},${order.label},${order.serviceType},${order.source},${order.note},${order.amount}::bigint)`.execute(tx);
  for (const [position,line] of order.lines.entries()) await sql`INSERT INTO pos_order_items
    (id,order_id,menu_item_id,name_snapshot,unit_price_rupiah,quantity,note,position)
    VALUES(${line.id}::uuid,${order.id}::uuid,${line.menuItemId}::uuid,${line.name},${line.price}::bigint,${line.quantity},${line.note},${position})`.execute(tx);
}

export async function orderSnapshot(db: Db, sale: RecordData): Promise<OrderSnapshot | undefined> {
  if (sale.origin !== 'pos') return undefined;
  const order = (await sql<Omit<OrderSnapshot,'lines'>>`SELECT id,order_number AS "orderNumber",label,
    service_type AS "serviceType",order_source AS source,external_order_id AS "externalOrderId",note,
    created_at AS "createdAt" FROM pos_orders WHERE sale_id=${sale.id}::uuid`.execute(db)).rows[0];
  if (!order) return undefined;
  const lines = (await sql<OrderLine>`SELECT id,menu_item_id AS "menuItemId",name_snapshot AS name,
    unit_price_rupiah::text AS price,quantity,note FROM pos_order_items WHERE order_id=${order.id}::uuid ORDER BY position`.execute(db)).rows;
  return { ...order, lines };
}

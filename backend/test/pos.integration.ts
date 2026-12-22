import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import { test } from 'node:test';
import { sql } from 'kysely';
import { buildApp } from '../src/app.js';
import { readConfig } from '../src/config.js';
import { createDatabase } from '../src/database.js';
import { createMigrator } from '../src/migrations.js';
import { customerHistory, recap } from '../src/bookkeeping.js';
import { bootstrapFixture, enrollFixture } from './access-fixture.js';

const day = '2026-12-13';
const tomorrow = '2026-12-14';
const operation = (action: string, recordId: string, data: object, expectedVersion = 0) =>
  ({ id: randomUUID(), action, recordId, expectedVersion, data });

test('POS menu, checkout, Bon and void synchronize without changing the legacy feed contract', async t => {
  const connection = readConfig().databaseUrl;
  const admin = createDatabase(connection);
  const schema = `pos_test_${randomUUID().replaceAll('-','')}`;
  await sql`CREATE SCHEMA ${sql.id(schema)}`.execute(admin);
  const url = new URL(connection);
  url.searchParams.set('options', `-c search_path=${schema}`);
  const db = createDatabase(url.toString());
  const app = buildApp(async () => {}, false, {db});
  t.after(async () => {
    await app.close();
    await db.destroy();
    await sql`DROP SCHEMA ${sql.id(schema)} CASCADE`.execute(admin);
    await admin.destroy();
  });

  const migrator = createMigrator(db,schema);
  assert.equal((await migrator.migrateTo('006_gofood_channels')).error, undefined);
  const primary = await bootstrapFixture(app,db);
  const secondary = await enrollFixture(app,primary);
  const headers = (device: string) => ({authorization: `Bearer ${device}`});
  async function post(body: object, device = primary, expected = 200, includePos = true) {
    const response = await app.inject({method:'POST',url:includePos?'/v1/operations?pos=1':'/v1/operations',headers:headers(device),payload:body});
    assert.equal(response.statusCode, expected, response.body);
    return response.json();
  }
  async function pull(after = '0', pos = false, limit = 100) {
    const response = await app.inject({url:`/v1/changes?after=${after}&limit=${limit}${pos?'&pos=1':''}`,headers:headers(secondary)});
    assert.equal(response.statusCode,200,response.body);
    return response.json();
  }
  const legacy = operation('save_sale', randomUUID(), {date:day,channel:'langsung',amount:'1500',paid:false});
  const legacyResult = await post(legacy);
  const legacyPage = await pull();
  assert.equal((await migrator.migrateToLatest()).error, undefined);
  assert.deepEqual((await migrator.migrateToLatest()).results, []);
  assert.deepEqual(await post(legacy), legacyResult);

  const menuId = randomUUID();
  const menuData = {name:'Bakso',category:'Makanan',price:'15000',sortOrder:0,isAvailable:true,active:true};
  const createMenu = operation('save_pos_menu_item', menuId, menuData);
  const created = await post(createMenu);
  assert.equal(created.record.version,1);
  assert.deepEqual(await post(createMenu,secondary),created);
  assert.deepEqual(await pull(),legacyPage);
  const menuEdit = {...menuData,name:'Bakso Jumbo',price:'20000',isAvailable:false,reason:'Update menu'};
  const changed = await post(operation('save_pos_menu_item',menuId,menuEdit,1),secondary);
  assert.equal(changed.record.version,2);
  assert.equal(changed.record.isAvailable,false);
  const conflict = await post(operation('save_pos_menu_item',menuId,{...menuEdit,isAvailable:true},1),primary,409);
  assert.equal(conflict.current.version,2);
  const archived = await post(operation('save_pos_menu_item',menuId,{...menuEdit,active:false},2));
  assert.equal(archived.record.active,false);
  assert.deepEqual(await pull(legacyResult.cursor),{changes:[],cursor:legacyResult.cursor,hasMore:false});

  const orderId = randomUUID();
  const orderData = {
    date:day, amount:'30000', channel:'langsung', paid:true, method:'cash', receiptId: randomUUID(),
    order: {id:orderId,source:'direct',orderNumber:1,label:'Meja 3',serviceType:'DINE_IN',note:'',
      lines:[{id:randomUUID(),menuItemId:menuId,name:'Bakso',price:'15000',quantity:2,note:'tanpa mie'}]},
  };
  await post(operation('checkout_pos',orderId,{...orderData,amount:'29999'}),primary,400);
  await post(operation('checkout_pos',orderId,{...orderData,order:{...orderData.order,source:'gofood_mamat'}}),primary,400);
  const createOrder = operation('checkout_pos',orderId,orderData);
  const [checkout,replay] = await Promise.all([post(createOrder),post(createOrder,secondary)]);
  assert.deepEqual(replay,checkout);
  const oldReplay = await post(createOrder,secondary,200,false);
  assert.equal(oldReplay.record.posOrder,undefined);
  assert.equal(oldReplay.record.initialReceiptId,orderData.receiptId);
  assert.equal(checkout.record.origin,'pos');
  assert.equal(checkout.record.initialReceiptId,orderData.receiptId);
  assert.equal(checkout.record.posOrder.lines[0].price,'15000');
  assert.equal(checkout.record.posOrder.lines[0].name,'Bakso');
  await post({...createOrder,id:randomUUID()},secondary,409);

  const posPage = await pull(legacyResult.cursor,true,2);
  assert.equal(posPage.posVersion,1);
  assert.equal(posPage.hasMore,true);
  assert.deepEqual(posPage.changes.map((change: {record: {kind: string}}) => change.record.kind),['pos_menu_item','pos_menu_item']);
  const next = await pull(posPage.cursor,true);
  assert.deepEqual(next.changes.map((change: {record: {kind: string}}) => change.record.kind),['pos_menu_item','sale']);
  assert.deepEqual(next.changes[1].record.posOrder,checkout.record.posOrder);
  const old = await pull(legacyResult.cursor);
  assert.equal(old.changes.length,1);
  assert.equal(old.changes[0].record.amount,'30000');
  assert.equal(old.changes[0].record.posOrder,undefined);

  const customerId = randomUUID();
  await post(operation('save_customer',customerId,{name:'Pak Budi'}));
  const bonId = randomUUID();
  const bon = {...orderData, paid:false, order: {...orderData.order, id:bonId, lines:[{...orderData.order.lines[0]!,id:randomUUID()}]}};
  await post(operation('checkout_pos',bonId,bon),secondary,400);
  await post(operation('checkout_pos',bonId,{...bon,customerId}),secondary);
  assert.equal((await customerHistory(db,customerId,'00000000-0000-0000-0000-000000000000',100)).outstanding,'30000');
  const beforePayment = await recap(db,day,tomorrow);
  assert.equal(beforePayment.sales,'61500');
  assert.equal(beforePayment.received,'30000');

  await post(operation('add_receipt',bonId,{id:randomUUID(),date:tomorrow,amount:'10000',method:'transfer',reason:'Part payment'},1));
  assert.equal((await customerHistory(db,customerId,'00000000-0000-0000-0000-000000000000',100)).outstanding,'20000');
  assert.equal((await recap(db,day,'2026-12-15')).sales,'61500');
  assert.equal((await recap(db,day,'2026-12-15')).received,'40000');

  await post(operation('save_sale',orderId,{...orderData,reason:'Change the amount'},1),secondary,422);
  await post(operation('void',bonId,{reason:'Cancelled'},2),secondary,422);
  const anonymousPaymentVoid = await post(operation('void',orderId,{
    reason:'Cancelled',receiptId:orderData.receiptId,
  },1),secondary,422);
  assert.equal(anonymousPaymentVoid.error,'pos_payment_locked');
  const voidBon = operation('void',bonId,{reason:'Returned entire order',includeReceipts:true},2);
  const voided = await post(voidBon,secondary);
  assert.deepEqual(await post(voidBon),voided);
  assert.equal(voided.record.voided,true);
  assert.equal(voided.record.receipts[0].voided,true);
  assert.equal(voided.record.posOrder.lines[0].price,'15000');
  assert.equal((await customerHistory(db,customerId,'00000000-0000-0000-0000-000000000000',100)).outstanding,'0');

  await post(operation('void',orderId,{reason:'Cancelled',includeReceipts:true},1));
  const final = await recap(db,day,'2026-12-15');
  assert.equal(final.sales,'1500');
  assert.equal(final.received,'0');
  const audit = (await sql<{reason:string}>`SELECT reason FROM financial_revisions WHERE operation_id=${voidBon.id}::uuid`.execute(db)).rows;
  assert.deepEqual(audit,[{reason:'Returned entire order'}]);
  assert.equal((await sql`SELECT id FROM pos_orders`.execute(db)).rows.length,2);
  assert.equal((await sql`SELECT id FROM pos_order_items`.execute(db)).rows.length,2);
});

import { sql, type Kysely } from 'kysely';
import type { Database } from '../database.js';

export async function up(db: Kysely<Database>) {
  await sql`
    CREATE TABLE pos_menu_items (
      id uuid PRIMARY KEY,
      name text NOT NULL CHECK (length(trim(name)) BETWEEN 1 AND 100),
      category text NOT NULL CHECK (length(category)<=50),
      price_rupiah bigint NOT NULL CHECK (price_rupiah BETWEEN 1 AND 999999999999),
      sort_order integer NOT NULL CHECK (sort_order>=0),
      is_available boolean NOT NULL,
      is_active boolean NOT NULL,
      version integer NOT NULL DEFAULT 1 CHECK (version>0),
      created_at timestamptz NOT NULL DEFAULT now(),
      updated_at timestamptz NOT NULL DEFAULT now()
    );
    CREATE TABLE pos_orders (
      id uuid PRIMARY KEY,
      sale_id uuid NOT NULL UNIQUE REFERENCES sales(id),
      order_source text NOT NULL CHECK (order_source IN ('direct','gofood_mamat','gofood_gito')),
      external_order_id text,
      order_number integer NOT NULL CHECK (order_number>0),
      label text NOT NULL CHECK (length(label)<=100),
      service_type text NOT NULL CHECK (service_type IN ('DINE_IN','TAKEAWAY')),
      note text NOT NULL CHECK (length(note)<=1000),
      net_rupiah bigint NOT NULL CHECK (net_rupiah BETWEEN 1 AND 999999999999),
      created_at timestamptz NOT NULL DEFAULT now(),
      UNIQUE (order_source,external_order_id)
    );
    CREATE TABLE pos_order_items (
      id uuid PRIMARY KEY,
      order_id uuid NOT NULL REFERENCES pos_orders(id),
      menu_item_id uuid NOT NULL REFERENCES pos_menu_items(id),
      name_snapshot text NOT NULL CHECK (length(trim(name_snapshot)) BETWEEN 1 AND 100),
      unit_price_rupiah bigint NOT NULL CHECK (unit_price_rupiah BETWEEN 1 AND 999999999999),
      quantity integer NOT NULL CHECK (quantity BETWEEN 1 AND 999),
      note text NOT NULL CHECK (length(note)<=200),
      position integer NOT NULL CHECK (position>=0),
      UNIQUE (order_id,position)
    );
  `.execute(db);
}

export async function down() {
  throw new Error('Preserve menu and order history; use a corrective migration.');
}

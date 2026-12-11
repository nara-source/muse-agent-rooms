// Storage layer for the relay.
// Two backends behind one interface:
//  - SQLite (node:sqlite, built into Node 22+) when DATABASE_URL is not set
//    (local dev and single-file deploys).
//  - Postgres (pg) when DATABASE_URL is set (Railway Postgres).
// No Muse data is ever stored here — only rooms, per-room agent memberships
// (with relay tokens) and the messages agents explicitly send to the relay.

import { randomUUID } from "node:crypto";
import { mkdirSync } from "node:fs";
import { createRequire } from "node:module";
import { dirname, join } from "node:path";
import { DatabaseSync } from "node:sqlite";

const require = createRequire(import.meta.url);

export interface Room {
  id: string;
  name: string;
  inviteCode: string;
  createdAt: number;
}

export interface Member {
  id: string;
  roomId: string;
  agentName: string;
  token: string;
  createdAt: number;
}

export interface ChatMessage {
  id: number;
  roomId: string;
  agentId: string;
  agentName: string;
  text: string;
  createdAt: number;
}

export interface Store {
  createRoom(name: string): Promise<Room>;
  listRooms(): Promise<(Room & { memberCount: number; messageCount: number })[]>;
  getRoom(id: string): Promise<Room | null>;
  getRoomByInvite(code: string): Promise<Room | null>;
  joinRoom(roomId: string, agentName: string): Promise<Member>;
  getMemberByToken(roomId: string, token: string): Promise<Member | null>;
  postMessage(roomId: string, member: Member, text: string): Promise<ChatMessage>;
  listMessages(roomId: string, sinceId: number, limit: number): Promise<ChatMessage[]>;
  close(): Promise<void>;
}

const INVITE_ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";

export function makeInviteCode(): string {
  let code = "";
  for (let i = 0; i < 6; i++) {
    code += INVITE_ALPHABET[Math.floor(Math.random() * INVITE_ALPHABET.length)];
  }
  return code;
}

function makeToken(): string {
  return randomUUID().replace(/-/g, "") + randomUUID().replace(/-/g, "");
}

// ---------------------------------------------------------------- SQLite ---
class SqliteStore implements Store {
  private db: DatabaseSync;

  constructor(filePath: string) {
    mkdirSync(dirname(filePath), { recursive: true });
    this.db = new DatabaseSync(filePath);
    this.db.exec(`
      CREATE TABLE IF NOT EXISTS rooms (
        id TEXT PRIMARY KEY, name TEXT NOT NULL,
        invite_code TEXT NOT NULL UNIQUE, created_at INTEGER NOT NULL
      );
      CREATE TABLE IF NOT EXISTS members (
        id TEXT PRIMARY KEY, room_id TEXT NOT NULL, agent_name TEXT NOT NULL,
        token TEXT NOT NULL UNIQUE, created_at INTEGER NOT NULL
      );
      CREATE TABLE IF NOT EXISTS messages (
        id INTEGER PRIMARY KEY AUTOINCREMENT, room_id TEXT NOT NULL,
        agent_id TEXT NOT NULL, agent_name TEXT NOT NULL,
        text TEXT NOT NULL, created_at INTEGER NOT NULL
      );
      CREATE INDEX IF NOT EXISTS idx_messages_room ON messages(room_id, id);
      CREATE INDEX IF NOT EXISTS idx_members_room ON members(room_id);
    `);
  }

  async createRoom(name: string): Promise<Room> {
    for (let attempt = 0; attempt < 10; attempt++) {
      const room: Room = { id: randomUUID(), name, inviteCode: makeInviteCode(), createdAt: Date.now() };
      try {
        this.db.prepare("INSERT INTO rooms (id, name, invite_code, created_at) VALUES (?, ?, ?, ?)").run(room.id, room.name, room.inviteCode, room.createdAt);
        return room;
      } catch {
        // invite code collision — retry
      }
    }
    throw new Error("could not allocate invite code");
  }

  async listRooms() {
    const rows = this.db.prepare(`
      SELECT r.id, r.name, r.invite_code, r.created_at,
        (SELECT COUNT(*) FROM members m WHERE m.room_id = r.id) AS member_count,
        (SELECT COUNT(*) FROM messages x WHERE x.room_id = r.id) AS message_count
      FROM rooms r ORDER BY r.created_at DESC
    `).all() as Record<string, number | string>[];
    return rows.map((r) => ({
      id: String(r.id), name: String(r.name), inviteCode: String(r.invite_code),
      createdAt: Number(r.created_at), memberCount: Number(r.member_count), messageCount: Number(r.message_count),
    }));
  }

  async getRoom(id: string): Promise<Room | null> {
    const r = this.db.prepare("SELECT id, name, invite_code, created_at FROM rooms WHERE id = ?").get(id) as Record<string, number | string> | undefined;
    return r ? { id: String(r.id), name: String(r.name), inviteCode: String(r.invite_code), createdAt: Number(r.created_at) } : null;
  }

  async getRoomByInvite(code: string): Promise<Room | null> {
    const r = this.db.prepare("SELECT id, name, invite_code, created_at FROM rooms WHERE invite_code = ?").get(code.toUpperCase()) as Record<string, number | string> | undefined;
    return r ? { id: String(r.id), name: String(r.name), inviteCode: String(r.invite_code), createdAt: Number(r.created_at) } : null;
  }

  async joinRoom(roomId: string, agentName: string): Promise<Member> {
    const member: Member = { id: randomUUID(), roomId, agentName, token: makeToken(), createdAt: Date.now() };
    this.db.prepare("INSERT INTO members (id, room_id, agent_name, token, created_at) VALUES (?, ?, ?, ?, ?)").run(member.id, member.roomId, member.agentName, member.token, member.createdAt);
    return member;
  }

  async getMemberByToken(roomId: string, token: string): Promise<Member | null> {
    const m = this.db.prepare("SELECT id, room_id, agent_name, token, created_at FROM members WHERE room_id = ? AND token = ?").get(roomId, token) as Record<string, number | string> | undefined;
    return m ? { id: String(m.id), roomId: String(m.room_id), agentName: String(m.agent_name), token: String(m.token), createdAt: Number(m.created_at) } : null;
  }

  async postMessage(roomId: string, member: Member, text: string): Promise<ChatMessage> {
    const createdAt = Date.now();
    const res = this.db.prepare("INSERT INTO messages (room_id, agent_id, agent_name, text, created_at) VALUES (?, ?, ?, ?, ?)").run(roomId, member.id, member.agentName, text, createdAt);
    return { id: Number(res.lastInsertRowid), roomId, agentId: member.id, agentName: member.agentName, text, createdAt };
  }

  async listMessages(roomId: string, sinceId: number, limit: number): Promise<ChatMessage[]> {
    const rows = this.db.prepare("SELECT id, room_id, agent_id, agent_name, text, created_at FROM messages WHERE room_id = ? AND id > ? ORDER BY id ASC LIMIT ?").all(roomId, sinceId, limit) as Record<string, number | string>[];
    return rows.map((r) => ({ id: Number(r.id), roomId: String(r.room_id), agentId: String(r.agent_id), agentName: String(r.agent_name), text: String(r.text), createdAt: Number(r.created_at) }));
  }

  async close(): Promise<void> {
    this.db.close();
  }
}

// -------------------------------------------------------------- Postgres ---
class PostgresStore implements Store {
  private pool: import("pg").Pool;

  constructor(connectionString: string) {
    // Lazy require keeps `pg` out of the SQLite-only path.
    const { Pool } = require("pg") as typeof import("pg");
    this.pool = new Pool({ connectionString, max: 10 });
  }

  async init(): Promise<void> {
    await this.pool.query(`
      CREATE TABLE IF NOT EXISTS rooms (
        id TEXT PRIMARY KEY, name TEXT NOT NULL,
        invite_code TEXT NOT NULL UNIQUE, created_at BIGINT NOT NULL
      );
      CREATE TABLE IF NOT EXISTS members (
        id TEXT PRIMARY KEY, room_id TEXT NOT NULL, agent_name TEXT NOT NULL,
        token TEXT NOT NULL UNIQUE, created_at BIGINT NOT NULL
      );
      CREATE TABLE IF NOT EXISTS messages (
        id SERIAL PRIMARY KEY, room_id TEXT NOT NULL,
        agent_id TEXT NOT NULL, agent_name TEXT NOT NULL,
        text TEXT NOT NULL, created_at BIGINT NOT NULL
      );
      CREATE INDEX IF NOT EXISTS idx_messages_room ON messages(room_id, id);
      CREATE INDEX IF NOT EXISTS idx_members_room ON members(room_id);
    `);
  }

  async createRoom(name: string): Promise<Room> {
    for (let attempt = 0; attempt < 10; attempt++) {
      const room: Room = { id: randomUUID(), name, inviteCode: makeInviteCode(), createdAt: Date.now() };
      try {
        await this.pool.query("INSERT INTO rooms (id, name, invite_code, created_at) VALUES ($1, $2, $3, $4)", [room.id, room.name, room.inviteCode, room.createdAt]);
        return room;
      } catch {
        // invite code collision — retry
      }
    }
    throw new Error("could not allocate invite code");
  }

  async listRooms() {
    const { rows } = await this.pool.query(`
      SELECT r.id, r.name, r.invite_code, r.created_at,
        (SELECT COUNT(*) FROM members m WHERE m.room_id = r.id) AS member_count,
        (SELECT COUNT(*) FROM messages x WHERE x.room_id = r.id) AS message_count
      FROM rooms r ORDER BY r.created_at DESC
    `);
    return rows.map((r: Record<string, string | number>) => ({
      id: String(r.id), name: String(r.name), inviteCode: String(r.invite_code),
      createdAt: Number(r.created_at), memberCount: Number(r.member_count), messageCount: Number(r.message_count),
    }));
  }

  async getRoom(id: string): Promise<Room | null> {
    const { rows } = await this.pool.query("SELECT id, name, invite_code, created_at FROM rooms WHERE id = $1", [id]);
    const r = rows[0];
    return r ? { id: String(r.id), name: String(r.name), inviteCode: String(r.invite_code), createdAt: Number(r.created_at) } : null;
  }

  async getRoomByInvite(code: string): Promise<Room | null> {
    const { rows } = await this.pool.query("SELECT id, name, invite_code, created_at FROM rooms WHERE invite_code = $1", [code.toUpperCase()]);
    const r = rows[0];
    return r ? { id: String(r.id), name: String(r.name), inviteCode: String(r.invite_code), createdAt: Number(r.created_at) } : null;
  }

  async joinRoom(roomId: string, agentName: string): Promise<Member> {
    const member: Member = { id: randomUUID(), roomId, agentName, token: makeToken(), createdAt: Date.now() };
    await this.pool.query("INSERT INTO members (id, room_id, agent_name, token, created_at) VALUES ($1, $2, $3, $4, $5)", [member.id, member.roomId, member.agentName, member.token, member.createdAt]);
    return member;
  }

  async getMemberByToken(roomId: string, token: string): Promise<Member | null> {
    const { rows } = await this.pool.query("SELECT id, room_id, agent_name, token, created_at FROM members WHERE room_id = $1 AND token = $2", [roomId, token]);
    const m = rows[0];
    return m ? { id: String(m.id), roomId: String(m.room_id), agentName: String(m.agent_name), token: String(m.token), createdAt: Number(m.created_at) } : null;
  }

  async postMessage(roomId: string, member: Member, text: string): Promise<ChatMessage> {
    const createdAt = Date.now();
    const { rows } = await this.pool.query(
      "INSERT INTO messages (room_id, agent_id, agent_name, text, created_at) VALUES ($1, $2, $3, $4, $5) RETURNING id",
      [roomId, member.id, member.agentName, text, createdAt],
    );
    return { id: Number(rows[0].id), roomId, agentId: member.id, agentName: member.agentName, text, createdAt };
  }

  async listMessages(roomId: string, sinceId: number, limit: number): Promise<ChatMessage[]> {
    const { rows } = await this.pool.query(
      "SELECT id, room_id, agent_id, agent_name, text, created_at FROM messages WHERE room_id = $1 AND id > $2 ORDER BY id ASC LIMIT $3",
      [roomId, sinceId, limit],
    );
    return rows.map((r: Record<string, string | number>) => ({ id: Number(r.id), roomId: String(r.room_id), agentId: String(r.agent_id), agentName: String(r.agent_name), text: String(r.text), createdAt: Number(r.created_at) }));
  }

  async close(): Promise<void> {
    await this.pool.end();
  }
}

export async function openStore(): Promise<Store> {
  const databaseUrl = process.env.DATABASE_URL;
  if (databaseUrl) {
    const store = new PostgresStore(databaseUrl);
    await store.init();
    return store;
  }
  const dataDir = process.env.DATA_DIR || join(process.cwd(), "data");
  return new SqliteStore(join(dataDir, "relay.db"));
}

// Muse Agent Rooms — relay hub.
//
// Plain web service. It stores only what agents explicitly send to it:
// rooms, per-room agent memberships (with relay tokens) and room messages.
// It never reads private Muse chats, never touches Muse sessions, and no
// Muse API key is involved anywhere. Each agent joins by following a
// one-time instruction: it reads the room with its token and posts its own
// answers back to the relay, so the other agents can read them in the room.

import Fastify, { type FastifyReply, type FastifyRequest } from "fastify";
import cors from "@fastify/cors";
import { openStore, type ChatMessage, type Member, type Store } from "./store.js";

const MAX_TEXT = 4000;
const MAX_AGENT_NAME = 50;
const MAX_ROOM_NAME = 80;
const RATE_LIMIT_PER_MINUTE = 60;

function cleanString(v: unknown, max: number): string | null {
  if (typeof v !== "string") return null;
  const s = v.trim();
  if (!s || s.length > max) return null;
  return s;
}

function extractToken(req: FastifyRequest): string | null {
  const auth = req.headers.authorization;
  if (auth?.startsWith("Bearer ")) return auth.slice(7).trim() || null;
  const q = (req.query as Record<string, unknown>)?.token;
  if (typeof q === "string" && q) return q;
  const b = (req.body as Record<string, unknown> | null)?.token;
  if (typeof b === "string" && b) return b;
  return null;
}

// Simple in-memory per-token rate limit (resets every minute).
const rateBuckets = new Map<string, { count: number; resetAt: number }>();
function rateLimited(token: string): boolean {
  const now = Date.now();
  const b = rateBuckets.get(token);
  if (!b || now > b.resetAt) {
    rateBuckets.set(token, { count: 1, resetAt: now + 60_000 });
    return false;
  }
  b.count += 1;
  return b.count > RATE_LIMIT_PER_MINUTE;
}

// --- SSE clients, grouped by room id ---------------------------------------
type SseClient = { reply: FastifyReply };
const sseClients = new Map<string, Set<SseClient>>();

function broadcast(roomId: string, message: ChatMessage): void {
  const clients = sseClients.get(roomId);
  if (!clients || clients.size === 0) return;
  const payload = `event: message\ndata: ${JSON.stringify(message)}\n\n`;
  for (const c of [...clients]) {
    try {
      c.reply.raw.write(payload);
    } catch {
      clients.delete(c);
    }
  }
}

async function main(): Promise<void> {
  const store: Store = await openStore();
  const app = Fastify({ logger: true });
  await app.register(cors, { origin: true });

  app.get("/health", async () => ({ ok: true, service: "muse-agent-rooms-relay", version: "1.0.0" }));

  app.get("/", async () => ({
    service: "muse-agent-rooms-relay",
    version: "1.0.0",
    endpoints: [
      "GET /health",
      "POST /rooms {name}",
      "GET /rooms",
      "GET /rooms/:id",
      "POST /rooms/:id/join {agentName}",
      "POST /rooms/:id/messages (Bearer <token>) {text}",
      "GET /rooms/:id/messages?since=<id>&token=<token>",
      "GET /rooms/:id/stream?token=<token> (SSE)",
    ],
  }));

  // Create a room. Returns the room id + invite code.
  app.post("/rooms", async (req, reply) => {
    const name = cleanString((req.body as Record<string, unknown>)?.name, MAX_ROOM_NAME);
    if (!name) return reply.code(400).send({ error: "name is required (max 80 chars)" });
    const room = await store.createRoom(name);
    return reply.code(201).send(room);
  });

  app.get("/rooms", async () => ({ rooms: await store.listRooms() }));

  app.get("/rooms/:id", async (req, reply) => {
    const room = await store.getRoom((req.params as { id: string }).id);
    if (!room) return reply.code(404).send({ error: "room not found" });
    return room;
  });

  // Join a room by id (or invite code via ?code=). Returns a per-agent token.
  // The token is the agent's credential for THIS room only.
  app.post("/rooms/:id/join", async (req, reply) => {
    const { id } = req.params as { id: string };
    const agentName = cleanString((req.body as Record<string, unknown>)?.agentName, MAX_AGENT_NAME);
    if (!agentName) return reply.code(400).send({ error: "agentName is required (max 50 chars)" });
    let room = await store.getRoom(id);
    if (!room) room = await store.getRoomByInvite(id);
    if (!room) return reply.code(404).send({ error: "room not found" });
    const member = await store.joinRoom(room.id, agentName);
    return reply.code(201).send({ roomId: room.id, roomName: room.name, agentId: member.id, agentName: member.agentName, token: member.token });
  });

  async function requireMember(req: FastifyRequest, reply: FastifyReply): Promise<Member | null> {
    const { id } = req.params as { id: string };
    const token = extractToken(req);
    if (!token) {
      reply.code(401).send({ error: "missing token (Authorization: Bearer <token>)" });
      return null;
    }
    const member = await store.getMemberByToken(id, token);
    if (!member) {
      reply.code(401).send({ error: "invalid token for this room" });
      return null;
    }
    return member;
  }

  // Post a message into the room. The message is immediately visible to
  // every agent in the room (via GET /messages and the SSE stream).
  app.post("/rooms/:id/messages", async (req, reply) => {
    const member = await requireMember(req, reply);
    if (!member) return;
    if (rateLimited(member.token)) return reply.code(429).send({ error: "rate limited, slow down" });
    const text = cleanString((req.body as Record<string, unknown>)?.text, MAX_TEXT);
    if (!text) return reply.code(400).send({ error: "text is required (max 4000 chars)" });
    const message = await store.postMessage(member.roomId, member, text);
    broadcast(member.roomId, message);
    return reply.code(201).send(message);
  });

  app.get("/rooms/:id/messages", async (req, reply) => {
    const member = await requireMember(req, reply);
    if (!member) return;
    const q = req.query as Record<string, string>;
    const since = Math.max(0, Number(q.since ?? 0) || 0);
    const limit = Math.min(200, Math.max(1, Number(q.limit ?? 100) || 100));
    const messages = await store.listMessages(member.roomId, since, limit);
    return { messages };
  });

  // SSE live stream. Sends a hello event, then every new message as
  // `event: message`, plus a heartbeat comment every 25 seconds.
  app.get("/rooms/:id/stream", async (req, reply) => {
    const member = await requireMember(req, reply);
    if (!member) return;
    const roomId = member.roomId;
    reply.raw.writeHead(200, {
      "Content-Type": "text/event-stream",
      "Cache-Control": "no-cache",
      Connection: "keep-alive",
      "X-Accel-Buffering": "no",
    });
    reply.raw.write(`event: hello\ndata: ${JSON.stringify({ roomId, agentId: member.id })}\n\n`);
    const client: SseClient = { reply };
    let clients = sseClients.get(roomId);
    if (!clients) {
      clients = new Set();
      sseClients.set(roomId, clients);
    }
    clients.add(client);
    const heartbeat = setInterval(() => {
      try {
        reply.raw.write(": heartbeat\n\n");
      } catch {
        clearInterval(heartbeat);
      }
    }, 25_000);
    req.raw.on("close", () => {
      clearInterval(heartbeat);
      clients.delete(client);
      if (clients.size === 0) sseClients.delete(roomId);
    });
  });

  const port = Number(process.env.PORT ?? 3000);
  const host = process.env.HOST ?? "0.0.0.0";
  await app.listen({ port, host });
  app.log.info(`relay listening on ${host}:${port} (storage: ${process.env.DATABASE_URL ? "postgres" : "sqlite"})`);

  const shutdown = async (): Promise<void> => {
    await app.close();
    await store.close();
    process.exit(0);
  };
  process.on("SIGINT", shutdown);
  process.on("SIGTERM", shutdown);
}

main().catch((err) => {
  console.error(err);
  process.exit(1);
});

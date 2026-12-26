/**
 * Fills a new account with a month of made-up nights, for the browser tests and for a look at the
 * app during development: `pnpm demo` with a server from `make server`.
 */

import { readFile } from "node:fs/promises";
import * as opaque from "@serenity-kit/opaque";
import {
  createVault,
  DeviceKey,
  generateIdentity,
  generateKeys,
  type Header,
  type Keys,
  loadVault,
  sealValue,
} from "#wasm/rsauth/ts/index.ts";
import type { NightDetails } from "#web/generated/NightDetails.ts";

const HOUR_MS = 3_600_000;
const DAY_MS = 24 * HOUR_MS;
const EPOCH_MS = 30_000;
const RECORD_FORMAT = "morpheus/record/v1";

export const PASSWORD = "correct horse battery";
const SETUP_TOKEN = process.env.AUTH_SETUP_TOKEN ?? "local-setup-token-change-me";

async function post(server: string, path: string, body: unknown, token?: string) {
  const response = await fetch(`${server}/api${path}`, {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
      ...(token && { Authorization: `Bearer ${token}` }),
    },
    body: JSON.stringify(body),
  });
  if (!response.ok) throw new Error(`${path}: ${response.status} ${await response.text()}`);
  return response.json();
}

/** Creates an account the way a phone does, and returns the token of that phone. */
export async function signUp(server: string, username: string): Promise<string> {
  await opaque.ready;
  const { clientRegistrationState, registrationRequest } = opaque.client.startRegistration({
    password: PASSWORD,
  });
  const started = await post(server, "/auth/opaque/register/start", {
    username,
    registrationRequest,
  });
  const { registrationRecord } = opaque.client.finishRegistration({
    clientRegistrationState,
    registrationResponse: started.data.registrationResponse,
    password: PASSWORD,
  });
  const finished = await post(server, "/auth/opaque/register/finish", {
    registration: started.data.registration,
    displayName: "Ada Lovelace",
    setupToken: SETUP_TOKEN,
    registrationRecord,
  });
  return finished.data.token;
}

async function vaultForFixture(server: string, token: string): Promise<Keys> {
  const wasm = await readFile(
    new URL("../wasm/rsauth/pkg/rsauth_vault_wasm_bg.wasm", import.meta.url),
  );
  await loadVault(new Uint8Array(wasm));
  const read = async <T>(path: string): Promise<T> => {
    const response = await fetch(`${server}/api${path}`, {
      headers: { Authorization: `Bearer ${token}` },
    });
    if (!response.ok) throw new Error(`${path}: ${response.status}`);
    const answer: { data: T } = await response.json();
    return answer.data;
  };
  const { id } = await read<{ id: string }>("/auth/me");
  const existing = await fetch(`${server}/api/auth/vault`, {
    headers: { Authorization: `Bearer ${token}` },
  });
  if (existing.status === 404) {
    const [{ epoch }, { publicKey }] = await Promise.all([
      read<{ epoch: number }>("/auth/vault/next"),
      read<{ publicKey: string }>("/auth/vault/server"),
    ]);
    const keys = generateKeys();
    await post(
      server,
      "/auth/vault",
      createVault(keys, generateIdentity(id), [], publicKey, epoch),
      token,
    );
    return keys;
  }
  if (!existing.ok) throw new Error(`Fixture vault returned ${existing.status}.`);
  const { data: header }: { data: Header } = await existing.json();
  const device = new DeviceKey();
  try {
    const { data } = await post(
      server,
      "/auth/vault/open",
      { deviceKey: device.publicKey() },
      token,
    );
    return device.open(null, header, id, data.sealed);
  } finally {
    device.free();
  }
}

/** Reads expected test details with the same report engine over the sealed fixture API. */
export async function fixtureNight(server: string, token: string, id: string) {
  const keys = await vaultForFixture(server, token);
  const bytes = await readFile(new URL("../wasm/viewer_bg.wasm", import.meta.url));
  const { default: init, Viewer } = await import("#wasm/viewer.js");
  await init({ module_or_path: new Uint8Array(bytes) });
  const reader = Viewer.fromKey(keys, "[]");
  const read = async (path: string) => {
    const response = await fetch(`${server}/api${path}`, {
      headers: { Authorization: `Bearer ${token}` },
    });
    if (!response.ok) throw new Error(`${path}: ${response.status}`);
    return response.text();
  };
  try {
    let cursor = "";
    for (;;) {
      const query = cursor ? `?cursor=${encodeURIComponent(cursor)}` : "";
      const body = await read(`/v1/records${query}`);
      reader.addPage(body);
      const page: { cursor: string; more: boolean } = JSON.parse(body);
      if (!page.more) break;
      cursor = page.cursor;
    }
    const result = () =>
      JSON.parse(reader.describeNight(id)) as
        | { ready: { data: NightDetails } }
        | { missing: string[] };
    let answer = result();
    while ("missing" in answer) {
      for (const id of answer.missing) {
        const response = await fetch(`${server}/api/v1/recordings/${id}`, {
          headers: { Authorization: `Bearer ${token}` },
        });
        if (!response.ok && response.status !== 404)
          throw new Error(`Fixture recording returned ${response.status}.`);
        reader.addRecording(id, response.ok ? await response.text() : undefined);
      }
      answer = result();
    }
    return answer.ready.data;
  } finally {
    reader.free();
  }
}

/** Numbers between 0 and 1 that are the same on every run. */
function createRandom(seed: number): () => number {
  // Neighboring seeds would start almost alike.
  let state = ((seed + 1) * 1_103_515_245) % 2_147_483_647;
  return () => {
    state = (state * 48_271) % 2_147_483_647;
    return state / 2_147_483_647;
  };
}

function createReadings(random: () => number, epochs: number) {
  const fallAsleep = 16 + Math.floor(random() * 40);
  const wakings = [0.3, 0.55, 0.8].map((share) => Math.floor((share + random() * 0.1) * epochs));
  const gap = random() < 0.25 ? Math.floor(epochs * 0.62) : null;
  // A watch that was put on late, on three nights of four.
  const wornFrom = random() < 0.75 ? 40 : epochs;
  const snoring = Math.floor(epochs * 0.2);
  const sounds = [
    { atMs: 2 * EPOCH_MS, kind: "coughing", confidence: 83 },
    { atMs: 3 * EPOCH_MS, kind: "noise", confidence: 0 },
  ];
  for (let second = 0; second < 900; second += 3) {
    sounds.push({ atMs: snoring * EPOCH_MS + second * 1000, kind: "snoring", confidence: 71 });
  }
  const readings = Array.from({ length: epochs }, (_, epoch) => {
    const awake =
      epoch < fallAsleep ||
      epoch > epochs - 12 ||
      wakings.some((start) => epoch >= start && epoch < start + 9);
    // Sleep of about ninety minutes gets lighter towards the end of each round.
    const light = Math.sin((epoch / 180) * Math.PI * 2) > 0.35;
    const moves = awake ? random() < 0.7 : light && random() < 0.06;
    const mean = moves ? 0.1 + random() * 0.4 : 0.003 + random() * 0.002;
    const covered = gap !== null && epoch >= gap && epoch < gap + 24;
    const snores = epoch >= snoring && epoch < snoring + 30;
    return {
      movement: covered ? null : { mean, peak: mean * 4 },
      wrist: epoch < wornFrom || covered ? null : { mean: mean * 1.4, peak: mean * 6 },
      heartRate:
        epoch < wornFrom || covered
          ? null
          : 52 + 9 * (1 - epoch / epochs) + (moves ? 7 : 0) + random() * 2,
      lux: covered
        ? null
        : epoch < 10
          ? 40 - epoch * 4
          : epoch > epochs - 60
            ? epoch + 60 - epochs
            : 0.1,
      noise: covered
        ? null
        : { mean: (snores ? -48 : -62) + random() * 3, peak: (snores ? -35 : -52) + random() * 5 },
    };
  });
  return {
    movementVersion: 1,
    soundVersion: 1,
    readings: {
      source: "recorded",
      epochs: readings,
      events: [
        { atMs: 2 * EPOCH_MS, kind: "charger_connected" },
        { atMs: (epochs - 6) * EPOCH_MS, kind: "picked_up" },
        { atMs: (epochs - 5) * EPOCH_MS, kind: "unlocked" },
      ],
      sounds,
    },
  };
}

interface Demo {
  /** The night with a correction, a rating, tags, a note and an alarm. */
  newest: string;
  manualNap: string;
  days: number;
}

/** Uploads one night for each of the last days, some of them incomplete. */
export async function uploadNights(server: string, token: string, days = 45): Promise<Demo> {
  const zone = "Asia/Kolkata";
  const offsetMinutes = 330;
  const alarmId = crypto.randomUUID();
  const now = new Date();
  const lastDay = Date.UTC(now.getFullYear(), now.getMonth(), now.getDate()) - DAY_MS;
  const noCorrection = {
    intoBedMs: null as number | null,
    fellAsleepMs: null as number | null,
    wokeUpMs: null as number | null,
    outOfBedMs: null as number | null,
    awakeEdits: [] as unknown[],
  };
  const keys = await vaultForFixture(server, token);
  const change = (kind: string, id: string, body: unknown) => ({
    kind,
    id,
    base: null,
    body: sealValue(keys, RECORD_FORMAT, kind, id, body),
  });
  const night = (startedAtMs: number, lengthMs: number, values = {}) => ({
    nap: false,
    source: "recorded",
    startedAtMs,
    endedAtMs: startedAtMs + lengthMs,
    zone,
    offsetMinutes,
    correction: noCorrection,
    rating: null,
    tags: [] as string[],
    note: "",
    ...values,
  });

  const changes = [
    change("settings", "00000000-0000-0000-0000-000000000000", {
      goalMinutes: 450,
      graphs: ["hypnogram", "phases", "actigraph", "heart_rate", "light", "noise"],
      hiddenGraphs: [],
      lullaby: {
        sound: "night_sea",
        volumePercent: 40,
        minutes: 30,
        fadeMinutes: 3,
        stopsOnSleep: true,
        playsTonight: false,
      },
      suggestsNights: false,
      listens: true,
    }),
    change("alarm", alarmId, {
      minuteOfDay: 420,
      days: ["monday", "tuesday", "wednesday", "thursday", "friday"],
      label: "Work",
      smartMinutes: 30,
      snoozeMinutes: 9,
      snoozeLimit: 2,
      challengeUse: "dismiss",
      challenge: "arithmetic",
      barcode: null,
      difficulty: "medium",
      checkAfterMinutes: 5,
      checkAnswerMinutes: 2,
      riseSeconds: 60,
      vibrate: true,
    }),
  ];
  const tags = ["caffeine", "late_screen", "workout", "travel"];
  let newest = "";
  for (let back = 0; back < days; back++) {
    // A forgotten night leaves its day empty.
    if (back === 9) continue;
    const random = createRandom(back * 97);
    const id = crypto.randomUUID();
    const bedtime = lastDay - back * DAY_MS + (22.4 + random() * 2.2) * HOUR_MS;
    const startedAtMs = Math.round(bedtime) - offsetMinutes * 60_000;
    const epochs = Math.floor((6.6 + random() * 1.9) * 120);
    const lengthMs = epochs * EPOCH_MS;
    if (back === 5) {
      // Entered by hand, so nothing is known but the times.
      const correction = { ...noCorrection, intoBedMs: 0, outOfBedMs: lengthMs };
      changes.push(
        change("night", id, night(startedAtMs, lengthMs, { source: "manual", correction })),
      );
      continue;
    }
    const values =
      back === 0
        ? {
            rating: 4,
            tags: ["workout", "late_screen"],
            note: "Window open, slept through the storm.",
            correction: { ...noCorrection, wokeUpMs: lengthMs - 20 * EPOCH_MS },
          }
        : { tags: random() < 0.4 ? [tags[back % tags.length]] : [] };
    if (back === 0) newest = id;
    changes.push(change("night", id, night(startedAtMs, lengthMs, values)));
    // The recording of one night is still on its way.
    if (back !== 3) changes.push(change("recording", id, createReadings(random, epochs)));
    if (back % 7 < 5) {
      const rangAtMs = startedAtMs + lengthMs - 14 * EPOCH_MS;
      changes.push(
        change("ring", crypto.randomUUID(), {
          alarmId,
          scheduledAtMs: rangAtMs + 12 * 60_000,
          startedAtMs: rangAtMs,
          endedAtMs: rangAtMs + 10 * 60_000,
          snoozes: 1,
          checks: 1,
          outcome: "dismissed",
        }),
      );
    }
  }
  const manualNap = crypto.randomUUID();
  changes.push(
    change(
      "night",
      manualNap,
      night(lastDay - 4 * DAY_MS + 9 * HOUR_MS, 42 * 60_000, {
        nap: true,
        source: "manual",
        correction: { ...noCorrection, intoBedMs: 0, outOfBedMs: 42 * 60_000 },
      }),
    ),
  );
  for (let start = 0; start < changes.length; start += 40) {
    await post(
      server,
      "/v1/sync",
      { cursor: null, changes: changes.slice(start, start + 40) },
      token,
    );
  }
  return { newest, manualNap, days };
}

if (import.meta.main) {
  const server = process.env.SERVER_URL ?? "http://localhost:3000";
  await uploadNights(server, await signUp(server, "demo"));
  process.stdout.write(`Sign in as "demo" with the password "${PASSWORD}".\n`);
}

/** The browser opens sealed records in both access modes and keeps its key only for its session. */

import assert from "node:assert/strict";
import { execFile } from "node:child_process";
import { readFile } from "node:fs/promises";
import { after, before, test } from "node:test";
import { promisify } from "node:util";
import type { Browser, Page } from "playwright-core";
import { assertNoKeptKey, keptKeyCount, launch, SERVER, signIn } from "#tests/app.ts";
import { PASSWORD, signUp, uploadNights } from "#tests/demo.ts";

const PASSPHRASE = "seven sheep jumped over it";
const username = `vault_${Date.now()}`;

let browser: Browser;
let page: Page;
let token: string;
let newest: string;
let recoveryKey: string;
let expected: string[];
let reportDate: Date;
const problems: string[] = [];
const reportRequests: string[] = [];

async function changeEncryption(action: "devices" | "replace" | "server"): Promise<string> {
  const { stdout } = await promisify(execFile)(
    "cargo",
    [
      "run",
      "--quiet",
      "--locked",
      "--package",
      "morpheus-client",
      "--example",
      "encrypt",
      "--",
      action,
      new URL(SERVER).host,
      username,
      PASSWORD,
      PASSPHRASE,
    ],
    { cwd: new URL("../../..", import.meta.url) },
  );
  return stdout.trim();
}

async function readPages(): Promise<string[]> {
  // Use one calendar date for report defaults. Network and browser timers still run.
  await page.clock.setFixedTime(reportDate);
  const selectors: [string, string][] = [
    ["/nights", ".averages"],
    [`/nights/${newest}`, ".night-charts svg"],
    ["/trends", ".card"],
    ["/search?text=STORM", ".results li"],
  ];
  const texts = [];
  for (const [path, ready] of selectors) {
    await page.goto(path);
    await page.locator(ready).first().waitFor();
    await page.locator('[data-loading="true"]').waitFor({ state: "detached" });
    texts.push(await page.locator("main").innerText());
  }
  return texts;
}

async function openSettings() {
  await page.getByRole("button", { name: "Menu" }).click();
  await page.getByRole("button", { name: "Settings" }).click();
}

async function unlock(way: string, secret?: string) {
  await page.getByRole("heading", { name: "Unlock Your Nights" }).waitFor();
  await page.getByLabel("Unlock With").selectOption(way);
  if (secret) await page.getByLabel(way, { exact: true }).fill(secret);
  await page.getByRole("button", { name: "Unlock", exact: true }).click();
}

async function discardKeptKey(tab: Page) {
  // A browser with no retained key still has to support every configured way to unlock.
  await tab.evaluate(async () => {
    const db = await new Promise<IDBDatabase>((resolve, reject) => {
      const open = indexedDB.open("rsauth");
      open.onsuccess = () => resolve(open.result);
      open.onerror = () => reject(open.error);
    });
    try {
      await new Promise<void>((resolve, reject) => {
        const transaction = db.transaction("kept", "readwrite");
        transaction.objectStore("kept").clear();
        transaction.oncomplete = () => resolve();
        transaction.onabort = () => reject(transaction.error);
      });
    } finally {
      db.close();
    }
  });
  await tab.reload();
}

before(async () => {
  token = await signUp(SERVER, username);
  browser = await launch();
  const context = await browser.newContext({
    baseURL: SERVER,
    viewport: { width: 1440, height: 900 },
    locale: "en-US",
    timezoneId: "America/New_York",
  });
  page = await context.newPage();
  page.setDefaultTimeout(15_000);
  page.on("pageerror", (error) => problems.push(error.message));
  page.on("request", (request) => {
    const path = new URL(request.url()).pathname;
    if (/^\/api\/v1\/(?:account|nights(?:\/.*)?|trends)$/.test(path)) reportRequests.push(path);
  });
  // This fresh account has no vault. Browser sign-in creates it without prompting.
  await signIn(page, username);
  ({ newest } = await uploadNights(SERVER, token, 20));
  reportDate = new Date();
  expected = await readPages();
});

after(() => browser?.close());

test("a fresh account uses the browser report reader and stores sealed records", async () => {
  const auth = { headers: { Authorization: `Bearer ${token}` } };
  const records = await fetch(`${SERVER}/api/v1/export`, auth);
  assert.equal(records.status, 200);
  const exportText = await records.text();
  assert.ok(exportText.includes('"sealed"'));
  assert.ok(!exportText.includes("storm") && !exportText.includes("epochs"));
  const oldReport = await fetch(`${SERVER}/api/v1/nights/${newest}`, auth);
  assert.equal(oldReport.status, 404);
  assert.deepEqual(reportRequests, []);
  assert.equal(await keptKeyCount(page), 1);
});

test("only my devices locks a browser with the old key and keeps its new key on reload", async () => {
  recoveryKey = await changeEncryption("devices");
  await page.goto("/nights");
  await page.getByRole("heading", { name: "Unlock Your Nights" }).waitFor();
  assert.equal(await page.locator("nav, .timeline-row").count(), 0);
  await unlock("Passphrase", "not the passphrase");
  await page.getByRole("alert").waitFor();
  await unlock("Passphrase", PASSPHRASE);
  await page.locator("nav").waitFor();
  await page.reload();
  await page.locator("nav").waitFor();
  assert.equal(await keptKeyCount(page), 1);
  assert.deepEqual(await readPages(), expected);
  await openSettings();
  await page.getByText("Only my devices can open it.").waitFor();
  await page.getByRole("button", { name: "Close", exact: true }).click();
});

test("the password and recovery key still unlock without a saved key", async () => {
  for (const [label, secret] of [
    ["Sign-In Password", PASSWORD],
    ["Recovery Key", recoveryKey],
  ] as const) {
    await discardKeptKey(page);
    await unlock(label, secret);
    await page.locator("nav").waitFor();
  }
});

test("a security key can unlock until it is removed", async () => {
  const devtools = await page.context().newCDPSession(page);
  await devtools.send("WebAuthn.enable");
  await devtools.send("WebAuthn.addVirtualAuthenticator", {
    options: {
      protocol: "ctap2",
      transport: "usb",
      hasResidentKey: true,
      hasUserVerification: true,
      hasPrf: true,
      isUserVerified: true,
      automaticPresenceSimulation: true,
    },
  });
  await openSettings();
  await page.getByRole("button", { name: "Add A Security Key" }).click();
  await page.getByLabel("Name Of The Security Key").fill("Test Key");
  await page.getByRole("button", { name: "Add", exact: true }).click();
  await page.getByText("Security Key · Test Key").waitFor();
  await discardKeptKey(page);
  await unlock("Security Key");
  await page.locator("nav").waitFor();
  await openSettings();
  await page.getByRole("button", { name: "Remove Test Key" }).click();
  await page.getByText("Security Key · Test Key").waitFor({ state: "detached" });
  await discardKeptKey(page);
  await page.getByRole("heading", { name: "Unlock Your Nights" }).waitFor();
  assert.equal(await page.getByRole("option", { name: "Security Key" }).count(), 0);
  await unlock("Recovery Key", recoveryKey);
  await page.locator("nav").waitFor();
  assert.deepEqual(await readPages(), expected);
});

test("an earlier vault response stops the reader before it fetches records", async () => {
  const stale = await fetch(`${SERVER}/api/auth/vault`, {
    headers: { Authorization: `Bearer ${token}` },
  });
  assert.equal(stale.status, 200);
  const earlier = await stale.json();
  recoveryKey = await changeEncryption("replace");
  await page.goto("/trends");
  await unlock("Recovery Key", recoveryKey);
  await page.locator("nav").waitFor();
  // Finish the legitimate report before installing the stale response.
  await page.locator(".card").first().waitFor();
  await page.waitForLoadState("networkidle");
  const vaultPath = (url: URL) => url.pathname === "/api/auth/vault";
  let staleServed = false;
  let recordReads = 0;
  const count = (request: { url(): string }) => {
    if (staleServed && new URL(request.url()).pathname === "/api/v1/records") recordReads++;
  };
  page.on("request", count);
  await page.route(vaultPath, (route) => {
    staleServed = true;
    return route.fulfill({ json: earlier });
  });
  try {
    await page.reload();
    await page.getByRole("button", { name: "Try Again" }).waitFor();
    await page.getByRole("button", { name: "Sign Out" }).waitFor();
    assert.equal(await page.locator("nav").count(), 0);
    assert.ok(staleServed);
    assert.equal(recordReads, 0);
  } finally {
    page.off("request", count);
    await page.unroute(vaultPath);
  }
  await page.getByRole("button", { name: "Try Again" }).click();
  await page.locator("nav").waitFor();
});

test("export opens sealed records in the browser", async () => {
  await openSettings();
  const downloads = page.waitForEvent("download");
  await page.getByRole("tab", { name: "Data" }).click();
  await page.getByRole("button", { name: "Download Everything" }).click();
  const file = await readFile(await (await downloads).path(), "utf8");
  assert.ok(file.includes("slept through the storm"));
  assert.ok(!file.includes('"sealed"'));
  await page.getByRole("button", { name: "Close", exact: true }).click();
});

test("allowing the server again preserves local reports", async () => {
  await changeEncryption("server");
  assert.deepEqual(await readPages(), expected);
  await openSettings();
  await page.getByText("The server can open my data.").waitFor();
  await page.getByRole("button", { name: "Close", exact: true }).click();
  assert.deepEqual(reportRequests, []);
  assert.deepEqual(problems, []);
});

test("a session-ending 401 clears the browser's saved key", async () => {
  const auth = await page.evaluate(
    () => JSON.parse(localStorage.getItem("morpheus.session") ?? "null")?.token,
  );
  assert.equal(typeof auth, "string");
  const logout = await fetch(`${SERVER}/api/auth/logout`, {
    method: "POST",
    headers: { Authorization: `Bearer ${auth}` },
  });
  assert.equal(logout.status, 204);
  await page.reload();
  await page.getByLabel("Username").waitFor();
  await assertNoKeptKey(page);
});

test("explicit sign-out also clears the browser's saved key", async () => {
  await signIn(page, username);
  assert.equal(await keptKeyCount(page), 1);
  await page.getByRole("button", { name: "Menu" }).click();
  await page.getByRole("button", { name: "Sign Out" }).click();
  await page.getByLabel("Username").waitFor();
  await assertNoKeptKey(page);
});

test("startup clears a saved key if the browser has no session", async () => {
  await signIn(page, username);
  assert.equal(await keptKeyCount(page), 1);
  await page.evaluate(() => localStorage.removeItem("morpheus.session"));
  await page.reload();
  await page.getByLabel("Username").waitFor();
  await assertNoKeptKey(page);
});
